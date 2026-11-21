package com.fgcine.feature.video

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.view.Surface
import com.fgcine.core.audio.MicRoute
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.media.ImageReader
import android.net.Uri
import android.util.Size
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.camera.CameraController
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.camera.StreamRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.TextureMath
import com.fgcine.core.storage.ClipNaming
import com.fgcine.core.storage.ClipStore
import java.time.LocalDate

/** Câmera, GPU e gravação juntas. Quem chama garante uma operação por vez. */
/** @param audioHub a captura de som dividida com o teleprompter. */
class VideoEngine(private val context: Context, val audioHub: AudioHub = AudioHub()) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val camera = CameraController(manager)
    private val pipeline = GlVideoPipeline()
    private val store = ClipStore(context)
    private val privates = com.fgcine.core.storage.PrivateStore(context)

    /** Câmeras e tamanhos que recusaram abrir com dois fluxos (chave "id|LxA"). */
    private val streamPrefs = context.getSharedPreferences("fluxos_recusados", Context.MODE_PRIVATE)
    private var pipelineStarted = false
    private var recorder: ClipRecorder? = null
    private var directPath = false
    private var previewInput: Surface? = null

    /** Fluxo grande da gravação, em espera na sessão enquanto o visor usa o pequeno. Nulo se há um fluxo só. */
    private var recordStandby: Surface? = null
    private var photoReader: ImageReader? = null
    private val photoThread = android.os.HandlerThread("fg-foto").apply { start() }
    private val photoHandler = android.os.Handler(photoThread.looper)

    /** Proporção do visor no modo Foto (largura sobre altura da foto, já com o recorte escolhido). */
    var photoAspect = 4f / 3f
        private set

    /** Recorte atual (fração da largura e da altura do quadro da câmera), para o toque focar no lugar certo. */
    private var cropS = 1f
    private var cropT = 1f

    private fun applyCrop(sourceRatio: Float, targetRatio: Float) {
        val (s, t) = com.fgcine.core.capabilities.options.Aspects.crop(sourceRatio, targetRatio)
        cropS = s
        cropT = t
        pipeline.setCrop(s, t)
    }

    private var cameraId: String? = null
    private var sensorOrientation = 90
    private var isFront = false
    private var sensorClockIsBootTime = true

    /** Giro aplicado no visor, com a tela sempre em retrato. */
    val previewRotation: Int get() = sensorOrientation
    val previewMirrored: Boolean get() = isFront

    val isRecording: Boolean get() = recorder != null
    val clockIsBootTime: Boolean get() = sensorClockIsBootTime
    val inputFps: Double get() = pipeline.inputMeter.recentFps()
    val recordingFps: Double get() = recorder?.recentFps ?: 0.0
    val recordingElapsedNs: Long get() = recorder?.elapsedNs ?: 0
    val recordingGaps: Int get() = recorder?.gaps ?: 0
    val peakLeft: Float get() = recorder?.peakLeft ?: 0f
    val peakRight: Float get() = recorder?.peakRight ?: 0f
    val recordingProblem: String? get() = recorder?.runtimeProblem
    val pipelineProblem: String? get() = pipeline.lastError

    var onCameraFailure: ((String) -> Unit)?
        get() = camera.onFailure
        set(value) {
            camera.onFailure = value
        }

    fun freeBytes(): Long = store.freeBytes()

    /** A captura mais nova do app (pública ou privada), para a miniatura que leva à galeria. */
    fun latestCapture(): Uri? = store.latestCapture()

    /** A GPU do visor e do arquivo: looks, realce de foco, zebra e histograma. */
    val pipelineControls: GlVideoPipeline get() = pipeline

    /** Menos quadros no visor quando o aparelho esquenta. */
    fun setPreviewDivisor(divisor: Int) {
        pipeline.previewDivisor = divisor
    }

    /** Com a tela apagada, a GPU deixa de desenhar o visor. */
    fun setPreviewEnabled(enabled: Boolean) {
        pipeline.previewEnabled = enabled
    }

    @Synchronized
    private fun ensurePipeline() {
        if (!pipelineStarted) {
            pipeline.start()
            pipelineStarted = true
        }
    }

    fun attachPreview(surface: Surface?) {
        ensurePipeline()
        pipeline.setPreview(surface)
    }

    /**
     * @param vendorFpsTag chave do fabricante que segura a taxa com o calor, quando o aparelho tem uma.
     * @param direct a câmera alimenta o codificador sem passar pela GPU, que aqui só desenha o visor.
     */
    suspend fun startCamera(
        id: String,
        settings: VideoSettings,
        zoomRatio: Float,
        vendorFpsTag: String? = null,
        direct: Boolean = false,
        sessionTags: Map<String, Int> = emptyMap(),
        manual: ManualControls? = null,
        macro: Boolean = false,
        torch: Boolean = false,
    ) {
        ensurePipeline()
        val chars = manager.getCameraCharacteristics(id)
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
        sensorClockIsBootTime = chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        pipeline.setPreviewTransform(previewRotation, previewMirrored)
        // No caminho direto a câmera escreve no codificador sem passar pela GPU: não há como recortar.
        applyCrop(settings.width.toFloat() / settings.height, if (direct) settings.width.toFloat() / settings.height else com.fgcine.core.capabilities.options.Aspects.video(settings.videoAspect).ratio)
        camera.open(id)
        cameraId = id
        directPath = direct
        val divisor = if (direct) DIRECT_PREVIEW_DIVISOR else 1
        val input = pipeline.configureInput(settings.width / divisor, settings.height / divisor, settings.fps)
        val request = StreamRequest(settings.fps, settings.stabilization, zoomRatio, vendorFpsTag, sessionTags, manual, macro = macro, torch = torch)
        // Parado, a câmera só precisa encher o visor: produzir 4K sem gravar é o que mais esquenta.
        // Os dois fluxos (visor pequeno + gravação grande) só valem para as câmeras traseiras. A frontal abre
        // sempre com um fluxo só, que é o caminho conferido pelo autodiagnóstico: no Pura 80 Pro ela travava
        // ou não abria ao tentar os dois. Uma câmera que recusou os dois fluxos uma vez não é tentada de novo.
        val dualKey = "$id|${settings.width}x${settings.height}"
        val dualAllowed = !direct && !isFront && !streamPrefs.getBoolean(dualKey, false)
        val view = if (!dualAllowed) null else viewSize(chars, settings.width, settings.height)?.let { pipeline.configureViewInput(it.width, it.height) }
        if (view != null) {
            previewInput = view
            recordStandby = input
            try {
                camera.startStream(listOf(view), request, listOf(input))
                return
            } catch (t: Throwable) {
                // O aparelho recusou os dois fluxos juntos: fica anotado e volta ao fluxo único.
                streamPrefs.edit().putBoolean(dualKey, true).apply()
                recordStandby = null
                camera.open(id)
            }
        }
        previewInput = input
        recordStandby = null
        camera.startStream(listOf(input), request)
    }

    /** O maior tamanho de mesma proporção que caiba no visor (até 1920 de largura) e seja menor que o do arquivo. */
    private fun viewSize(chars: CameraCharacteristics, width: Int, height: Int): Size? {
        if (width <= MAX_VIEW_WIDTH) return null
        val aspect = width.toFloat() / height
        val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        return sizes
            .filter { it.width <= MAX_VIEW_WIDTH && it.width < width && kotlin.math.abs(it.width.toFloat() / it.height - aspect) < 0.01f }
            .maxByOrNull { it.width * it.height }
    }

    /**
     * Modo Foto: visor pela GPU e uma saída JPEG na mesma sessão, para a foto sair sem reabrir a câmera.
     * O JPEG usa o maior tamanho 4:3 até 13 MP: é o que o sensor entrega sem recortar e sem pesar.
     */
    /** @param aspectRatio a proporção da foto (deitada); o visor e o arquivo recortam pelo centro. */
    suspend fun startPhotoCamera(
        id: String,
        zoomRatio: Float,
        manual: ManualControls? = null,
        macro: Boolean = false,
        aspectRatio: Float = 4f / 3f,
        natural: Boolean = false,
        torch: Boolean = false,
    ) {
        ensurePipeline()
        val chars = manager.getCameraCharacteristics(id)
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
        sensorClockIsBootTime = chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        pipeline.setPreviewTransform(previewRotation, previewMirrored)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty()
        val jpeg = pickPhotoSize(jpegSizes.toList()) ?: Size(1920, 1440)
        val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty().toList()
        val preview = previewSizes
            .filter { kotlin.math.abs(it.width.toFloat() / it.height - jpeg.width.toFloat() / jpeg.height) < 0.02f && it.width <= MAX_PHOTO_PREVIEW }
            .maxByOrNull { it.width * it.height } ?: Size(1440, 1080)
        photoAspect = aspectRatio
        applyCrop(jpeg.width.toFloat() / jpeg.height, aspectRatio)
        camera.open(id)
        cameraId = id
        directPath = false
        photoReader?.close()
        val reader = ImageReader.newInstance(jpeg.width, jpeg.height, ImageFormat.JPEG, 2)
        photoReader = reader
        val input = pipeline.configureInput(preview.width, preview.height, PHOTO_PREVIEW_FPS)
        previewInput = input
        camera.startStream(listOf(input), StreamRequest(PHOTO_PREVIEW_FPS, stabilization = false, zoomRatio = zoomRatio, manual = manual, photo = true, macro = macro, natural = natural, torch = torch), listOf(reader.surface))
    }

    /** A câmera aberta tem flash. */
    val hasFlash: Boolean get() = camera.hasFlash

    /** Luz contínua. */
    fun setTorch(on: Boolean) = camera.setTorch(on)

    /** Clareia ou escurece a imagem automática (toque no visor e arraste). */
    fun setExposureBias(steps: Int) = camera.setExposureBias(steps)

    /** A cena está escura a ponto de pedir flash: o aviso da própria câmera, ou ISO alto com obturador longo. */
    val sceneNeedsFlash: Boolean
        get() {
            val info = camera.lastCapture
            if (info.aeState == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED) return true
            val iso = info.iso ?: return false
            val exposureMs = (info.exposureNs ?: return false) / 1_000_000.0
            return iso * exposureMs >= DARK_SCENE_ISO_MS
        }

    /**
     * Tira a foto e salva. @return o endereço da foto, ou nulo se falhou.
     * @param flash acende a luz para a foto: ela liga um instante antes, para a exposição e o foco se
     * ajustarem com ela, e apaga depois. Com a luz contínua já ligada, nada muda.
     */
    suspend fun takePhoto(
        baseName: String,
        deviceOrientation: Int,
        process: ((ByteArray) -> ByteArray)? = null,
        project: String = "",
        private: Boolean = false,
        flash: Boolean = false,
    ): Uri? {
        if (!flash || !camera.hasFlash) return shoot(baseName, deviceOrientation, process, project, private)
        camera.setTorch(true)
        try {
            kotlinx.coroutines.delay(FLASH_SETTLE_MS)
            return shoot(baseName, deviceOrientation, process, project, private)
        } finally {
            camera.setTorch(false)
        }
    }

    private suspend fun shoot(baseName: String, deviceOrientation: Int, process: ((ByteArray) -> ByteArray)?, project: String, private: Boolean): Uri? {
        val reader = photoReader ?: return null
        val bytes = CompletableDeferred<ByteArray>()
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use { image ->
                val buffer = image.planes[0].buffer
                val data = ByteArray(buffer.remaining())
                buffer.get(data)
                bytes.complete(data)
            }
        }, photoHandler)
        val orientation = TextureMath.recordingRotation(sensorOrientation, deviceOrientation, isFront)
        if (!camera.captureStill(reader.surface, orientation)) return null
        val jpeg = withTimeoutOrNull(PHOTO_TIMEOUT_MS) { bytes.await() } ?: return null
        val finalBytes = process?.let { runCatching { it(jpeg) }.getOrNull() } ?: jpeg
        return runCatching {
            if (private) Uri.fromFile(privates.savePhoto(project, "$baseName.jpg", finalBytes)) else store.savePhoto(baseName, finalBytes, 0, project)
        }.getOrNull()
    }

    fun setManual(manual: ManualControls?) = camera.setManual(manual)

    fun exposureCompensation() = camera.exposureCompensation()

    private fun pickPhotoSize(sizes: List<Size>): Size? {
        val fourThree = sizes.filter { kotlin.math.abs(it.width.toFloat() / it.height - 4f / 3f) < 0.02f }
        return fourThree.filter { it.width.toLong() * it.height <= MAX_PHOTO_PIXELS }.maxByOrNull { it.width.toLong() * it.height }
            ?: fourThree.minByOrNull { it.width.toLong() * it.height }
            ?: sizes.maxByOrNull { it.width.toLong() * it.height }
    }

    suspend fun stopCamera() {
        camera.close()
        cameraId = null
        recordStandby = null
        photoReader?.close()
        photoReader = null
    }

    fun setZoom(ratio: Float) = camera.setZoom(ratio)

    /** O que a câmera mediu no último quadro: lente física em uso, foco. */
    val lastCapture get() = camera.lastCapture

    /** Nitidez e redução de ruído que a câmera diz ter aplicado (EDGE_MODE, NOISE_REDUCTION_MODE do Camera2). */
    val appliedProcessing: Pair<Int?, Int?> get() = camera.lastCapture.let { it.edgeMode to it.noiseMode }

    /** Foca no ponto tocado do visor (0 a 1). */
    fun focusAtView(x: Float, y: Float) {
        val (sx, sy) = TextureMath.viewToSensor(previewRotation, previewMirrored, x, y, cropS, cropT)
        camera.focusAt(sx, sy)
    }

    fun setLock(lock: Boolean) = camera.setLock(lock)

    /**
     * No caminho normal, a gravação não mexe na sessão da câmera: é por isso que ela começa sem
     * interromper a imagem. No direto, a sessão reabre com o codificador, e o visor pisca.
     */
    suspend fun startRecording(
        settings: VideoSettings,
        bitrateBps: Int,
        project: String,
        clipBase: Pair<Int, Int>,
        withAudio: Boolean,
        deviceOrientation: Int,
        mic: MicRoute? = null,
        features: Set<RouteFeature> = emptySet(),
        namePrefix: String = "",
    ) {
        check(recorder == null) { "Já está gravando." }
        val id = checkNotNull(cameraId) { "Câmera fechada." }
        val rotation = TextureMath.recordingRotation(sensorOrientation, deviceOrientation, isFront)
        val base = ClipNaming.withProject(ClipNaming.baseName(clipBase.first, clipBase.second, LocalDate.now()), namePrefix)
        // O arquivo tem o tamanho do recorte da proporção escolhida (no caminho direto, o quadro inteiro).
        val output = if (directPath) settings else com.fgcine.core.capabilities.options.VideoOptions.output(settings)
        val created = ClipRecorder(
            context, store, pipeline, output, bitrateBps, base, project, rotation, withAudio, sensorClockIsBootTime, id, directPath, features, mic, audioHub,
            { camera.recentSensorTimestampsNs() },
        ) { camera.lastCapture }
        created.start()
        recordStandby?.let { big ->
            try {
                camera.retarget(listOf(big))
                pipeline.onStreamSwitched()
            } catch (t: Throwable) {
                created.stop()
                throw t
            }
        }
        if (directPath) {
            try {
                camera.changeOutputs(listOf(checkNotNull(previewInput), created.encoderSurface))
            } catch (t: Throwable) {
                runCatching { camera.changeOutputs(listOf(checkNotNull(previewInput))) }
                created.stop()
                throw t
            }
        }
        recorder = created
    }

    /** Marca um momento no clipe que está sendo gravado. */
    fun addMarker(label: String) {
        recorder?.addMarker(label)
    }

    /** Troca de microfone no meio da gravação. */
    fun switchMic(next: MicRoute) {
        recorder?.switchMic(next)
    }

    suspend fun stopRecording(): ClipResult? {
        val active = recorder ?: return null
        recorder = null
        // A câmera para de alimentar o codificador antes de ele fechar.
        if (directPath) runCatching { camera.changeOutputs(listOf(checkNotNull(previewInput))) }
        val result = active.stop()
        // De volta ao fluxo pequeno: a referência final do arquivo já foi tirada do fluxo grande.
        if (recordStandby != null) {
            runCatching { camera.retarget(listOf(checkNotNull(previewInput))) }
            pipeline.onStreamSwitched()
        }
        return result
    }

    fun release() {
        camera.release()
        if (pipelineStarted) pipeline.release()
        photoReader?.close()
        photoThread.quitSafely()
    }

    private companion object {
        const val DIRECT_PREVIEW_DIVISOR = 2
        const val PHOTO_PREVIEW_FPS = 30
        const val MAX_PHOTO_PREVIEW = 1920
        const val MAX_VIEW_WIDTH = 1920
        const val MAX_PHOTO_PIXELS = 13_000_000L
        const val PHOTO_TIMEOUT_MS = 6_000L
        /** Tempo para a exposição automática se acertar com a luz do flash acesa. */
        const val FLASH_SETTLE_MS = 700L
        /** ISO vezes obturador (em ms) a partir do qual a cena é considerada escura: ISO 800 a 1/30 s. */
        const val DARK_SCENE_ISO_MS = 26_000.0
    }
}
