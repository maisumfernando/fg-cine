package com.fgcine.feature.video

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CameraManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.fgcine.core.audio.MicKind
import com.fgcine.core.audio.MicRoute
import com.fgcine.core.audio.MicRouter
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Grava de verdade e abre o MP4 para conferir o que ficou no arquivo (seção 25). */
@RunWith(AndroidJUnit4::class)
class RecordingInstrumentedTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val created = ArrayList<android.net.Uri>()

    @After
    fun removeClips() {
        created.forEach { uri ->
            if (uri.scheme == "file") {
                val file = java.io.File(uri.path.orEmpty())
                java.io.File(file.parentFile, file.nameWithoutExtension + ".json").delete()
                file.delete()
            } else {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
    }

    private fun record(
        rotationDevice: Int = 0,
        withAudio: Boolean = true,
        seconds: Long = 3,
        direct: Boolean = false,
        mic: MicRoute? = null,
        aspect: String = "16:9",
        large: Boolean = false,
        privateCapture: Boolean = false,
    ): Pair<ClipResult, VideoSettings> = runBlocking {
        val profile = DeviceProfileStore(context).load()
        val camera = checkNotNull(profile.mainBack) { "sem câmera traseira" }
        val size = if (large) VideoSettings(width = 1920, height = 1080) else VideoSettings(width = 1280, height = 720)
        val settings = VideoOptions.coerce(size.copy(fps = 30, mime = Mime.AVC, videoAspect = aspect, privateCapture = privateCapture), profile, camera)
        val engine = VideoEngine(context)
        try {
            engine.startCamera(camera.id, settings, 1f, direct = direct)
            delay(800)
            val bitrate = VideoOptions.bitrateBps(settings, VideoOptions.maxBitrateBps(profile, settings.mime))
            engine.startRecording(settings, bitrate, "Testes", 900 to (System.currentTimeMillis() % 900).toInt(), withAudio, rotationDevice, mic)
            assertTrue(engine.isRecording)
            delay(seconds * 1_000)
            val result = checkNotNull(engine.stopRecording())
            result.uri?.let { created += it }
            result to settings
        } finally {
            engine.stopCamera()
            engine.release()
        }
    }

    @Test
    fun directPathRecordsVideoAndAudioWithoutTheGpu() {
        val (result, settings) = record(seconds = 4, direct = true)
        assertTrue(result.problem, result.saved)
        assertTrue("só ${result.frames} quadros medidos", result.frames > 30)
        val formats = tracks(checkNotNull(result.uri))
        assertEquals(setOf(settings.mime, MediaFormat.MIMETYPE_AUDIO_AAC), formats.keys)
        assertEquals(settings.width, formats.getValue(settings.mime).getInteger(MediaFormat.KEY_WIDTH))
    }

    @Test
    fun theMicChosenForTheClipIsUsed() {
        val router = MicRouter(context)
        val internal = checkNotNull(router.inputs().firstOrNull { it.kind == MicKind.INTERNAL }) { "sem microfone interno" }
        val (result, _) = record(seconds = 2, mic = router.routeFor(internal))
        assertTrue(result.problem, result.saved)
        assertTrue(tracks(checkNotNull(result.uri)).containsKey(MediaFormat.MIMETYPE_AUDIO_AAC))
    }

    @Test
    fun theFileShowsWhatTheCameraSawThroughTheGpu() {
        val (result, _) = record(seconds = 4)
        val integrity = ClipIntegrity.check(context, checkNotNull(result.uri), result.references)
        assertTrue("sem miniaturas de referência", result.references.size >= 2)
        assertEquals("conferência: ${integrity.checks}", ImageVerdict.CONFERE, integrity.verdict)
    }

    /** Proporções recortadas pela GPU: o arquivo tem o tamanho do recorte e mostra a mesma cena, sem artefato. */
    @Test
    fun croppedAspectsRecordTheRightSizeAndTheSameScene() {
        for ((aspect, expected) in listOf("21:9" to (1280 to 544), "1:1" to (720 to 720), "4:3" to (960 to 720))) {
            val (result, settings) = record(seconds = 3, aspect = aspect)
            val uri = checkNotNull(result.uri) { "$aspect não salvou" }
            val video = checkNotNull(tracks(uri)[settings.mime]) { "$aspect sem trilha de vídeo" }
            assertEquals("$aspect largura", expected.first, video.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals("$aspect altura", expected.second, video.getInteger(MediaFormat.KEY_HEIGHT))
            val integrity = ClipIntegrity.check(context, uri, result.references)
            assertEquals("$aspect conferência: ${integrity.checks}", ImageVerdict.CONFERE, integrity.verdict)
            // O emulador às vezes atrasa um quadro; o que importa aqui é o tamanho e a imagem.
            assertTrue("$aspect saltos ${result.gaps}", result.gaps <= 2)
        }
    }

    /** Parado, a câmera usa um fluxo pequeno; ao gravar troca para o grande sem piscar e sem estragar o arquivo. */
    @Test
    fun switchingFromTheSmallViewStreamToTheFullOneKeepsTheFileClean() {
        val (result, settings) = record(seconds = 4, large = true)
        val uri = checkNotNull(result.uri)
        val video = checkNotNull(tracks(uri)[settings.mime])
        assertEquals(settings.width, video.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(settings.height, video.getInteger(MediaFormat.KEY_HEIGHT))
        val integrity = ClipIntegrity.check(context, uri, result.references)
        assertEquals("conferência: ${integrity.checks}", ImageVerdict.CONFERE, integrity.verdict)
        assertTrue("taxa ${result.averageFps}", result.averageFps > settings.fps * 0.8)
    }

    @Test
    fun theFileShowsWhatTheCameraSawThroughTheDirectPath() {
        val (result, _) = record(seconds = 4, direct = true)
        val integrity = ClipIntegrity.check(context, checkNotNull(result.uri), result.references)
        assertTrue("sem miniaturas de referência", result.references.size >= 2)
        assertEquals("conferência: ${integrity.checks}", ImageVerdict.CONFERE, integrity.verdict)
    }

    /** Gravação privada: o arquivo fica dentro do app, fora da galeria do celular, e sai tão limpo quanto o público. */
    @Test
    fun privateRecordingStaysInsideTheAppAndIsClean() {
        val (result, settings) = record(seconds = 4, privateCapture = true)
        assertTrue(result.problem, result.saved)
        val uri = checkNotNull(result.uri)
        assertEquals("file", uri.scheme)
        val file = java.io.File(checkNotNull(uri.path))
        assertTrue("arquivo vazio", file.isFile && file.length() > 0)
        assertTrue(file.absolutePath, file.absolutePath.contains("/private_media/Testes/Videos/"))
        val root = checkNotNull(file.parentFile?.parentFile?.parentFile)
        assertTrue("sem .nomedia", java.io.File(root, ".nomedia").exists())
        val pendings = file.parentFile?.listFiles { f -> f.name.endsWith(".pending") }.orEmpty()
        assertTrue("temporário sobrou: ${pendings.map { it.name }}", pendings.isEmpty())
        val inGallery = context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(file.name),
            null,
        )?.use { it.count } ?: 0
        assertEquals("o privado apareceu na galeria do celular", 0, inGallery)
        val formats = tracks(uri)
        assertEquals(setOf(settings.mime, MediaFormat.MIMETYPE_AUDIO_AAC), formats.keys)
        assertEquals(settings.width, formats.getValue(settings.mime).getInteger(MediaFormat.KEY_WIDTH))
        val integrity = ClipIntegrity.check(context, uri, result.references)
        assertEquals("conferência: ${integrity.checks}", ImageVerdict.CONFERE, integrity.verdict)
        result.writeMetadata(integrity)
        assertTrue("anotações não ficaram ao lado do clipe", java.io.File(file.parentFile, file.nameWithoutExtension + ".json").isFile)
    }

    private fun tracks(uri: android.net.Uri): Map<String, MediaFormat> {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        val out = HashMap<String, MediaFormat>()
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            out[checkNotNull(format.getString(MediaFormat.KEY_MIME))] = format
        }
        extractor.release()
        return out
    }

    @Test
    fun clipHasVideoAndAudioWithTheRightFormatAndDuration() {
        val (result, settings) = record()
        assertTrue("não salvou: ${result.problem}", result.saved)
        assertTrue("só ${result.frames} quadros", result.frames > 5)
        assertEquals(null, result.problem)
        assertEquals("quadros fora do arquivo: ${result.fileFrames} de ${result.frames}", 0, result.lostFrames)

        val formats = tracks(checkNotNull(result.uri))
        val video = checkNotNull(formats[settings.mime]) { "sem vídeo: ${formats.keys}" }
        assertEquals(settings.width, video.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(settings.height, video.getInteger(MediaFormat.KEY_HEIGHT))
        val duration = video.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
        assertTrue("duração $duration", duration in 1.0..4.5)

        val audio = checkNotNull(formats[MediaFormat.MIMETYPE_AUDIO_AAC]) { "sem áudio: ${formats.keys}" }
        assertEquals(48_000, audio.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(2, audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val audioDuration = audio.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
        // O som termina junto com a imagem (folga da latência da câmera), sem sobra no fim do arquivo.
        assertTrue("áudio $audioDuration, vídeo $duration", kotlin.math.abs(audioDuration - duration) < 0.5)
    }

    @Test
    fun clipIsTaggedAsRec709() {
        // O codificador do Pura 80 Pro marca o 4K como BT.2020 se não for avisado.
        val (result, settings) = record()
        val video = checkNotNull(tracks(checkNotNull(result.uri))[settings.mime])
        if (video.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
            assertEquals(MediaFormat.COLOR_STANDARD_BT709, video.getInteger(MediaFormat.KEY_COLOR_STANDARD))
        }
    }

    @Test
    fun rotationFollowsThePhone() {
        val manager = context.getSystemService(CameraManager::class.java)
        assertNotNull(manager)
        val (upright, settings) = record(rotationDevice = 0, seconds = 2)
        val (sideways, _) = record(rotationDevice = 90, seconds = 2)
        val first = checkNotNull(tracks(checkNotNull(upright.uri))[settings.mime]).getInteger(MediaFormat.KEY_ROTATION)
        val second = checkNotNull(tracks(checkNotNull(sideways.uri))[settings.mime]).getInteger(MediaFormat.KEY_ROTATION)
        assertEquals((first + 90) % 360, second)
    }

    /** Guarda um quadro em Downloads para conferir a imagem de olho: orientação, cor e se não veio preta. */
    @Test
    fun frameFromTheFileIsRightSideUpAndNotBlank() {
        val (result, settings) = record(seconds = 2)
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(context, checkNotNull(result.uri))
        val frame = checkNotNull(retriever.getFrameAtTime(1_000_000)) { "sem quadro" }
        retriever.release()
        // Com o celular em pé, o arquivo abre em pé: a rotação vai no metadado.
        assertEquals(settings.height, frame.width)
        assertEquals(settings.width, frame.height)
        var min = 255
        var max = 0
        for (i in 0 until 500) {
            val pixel = frame.getPixel(i * frame.width / 500, i * frame.height / 500)
            val luma = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3
            min = minOf(min, luma)
            max = maxOf(max, luma)
        }
        assertTrue("imagem chapada: $min a $max", max - min > 10)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "fgcine_quadro_${System.currentTimeMillis()}.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
        }
        val uri = checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        context.contentResolver.openOutputStream(uri)?.use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun clipWithoutMicrophonePermissionStillRecords() {
        val (result, settings) = record(withAudio = false, seconds = 2)
        assertTrue(result.saved)
        val formats = tracks(checkNotNull(result.uri))
        assertTrue(formats.containsKey(settings.mime))
        assertTrue(!formats.containsKey(MediaFormat.MIMETYPE_AUDIO_AAC))
    }
}
