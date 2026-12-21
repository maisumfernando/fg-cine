package com.fgcine.app

import android.app.Application
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.app.diagnostics.CheckStatus
import com.fgcine.app.diagnostics.CrashLog
import com.fgcine.app.diagnostics.DiagnosticRunner
import com.fgcine.core.encoder.mp4.Mp4Recovery
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.camera.VendorRecipe
import com.fgcine.core.storage.PrivateStore
import com.fgcine.feature.video.CameraEngine
import com.fgcine.feature.video.CameraFraming
import com.fgcine.feature.video.CameraJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/** Grava de verdade, no emulador ou no aparelho, e confere os arquivos. */
@RunWith(AndroidJUnit4::class)
class DiagnosticoTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    @Test
    fun theDiagnosticFindsNoFailure() = runBlocking {
        val report = DiagnosticRunner(app, CrashLog(app.filesDir)).run { step, fraction -> Log.i(TAG, "${(fraction * 100).toInt()}% $step") }
        val text = report.items.joinToString("\n") { "[${it.status.label}] ${it.area}: ${it.name}: ${it.detail}" }
        File(app.getExternalFilesDir(null), "diagnostico.txt").writeText(text)
        text.lines().forEach { Log.i(TAG, it) }
        val failures = report.items.filter { it.status == CheckStatus.FALHA }
        assertTrue(failures.joinToString("\n") { "${it.area}: ${it.name}: ${it.detail}" }, failures.isEmpty())
    }

    /** O app some no meio de uma gravação: o que já foi gravado precisa abrir como um vídeo comum. */
    @Test
    fun aRecordingCutInTheMiddleIsRecovered() = runBlocking {
        val engine = CameraEngine(app)
        val folder = "Teste"
        try {
            val job = CameraJob.Video(1280, 720, 30, "video/avc", 6_000_000, FormatRoute(RouteKind.GPU), VendorRecipe.PLAIN, stabilization = false, aspect = 16f / 9f)
            engine.open("0", job, CameraFraming())
            delay(1_000)
            engine.startRecording(CameraEngine.ClipRequest("corte", folder, private = true, withAudio = true, audioKbps = 256, gopSeconds = 1.0, flat = false), 0)
            delay(5_000)
            // Uma cópia do arquivo como ele está no meio da gravação: é o que sobra se a bateria acabar agora.
            val pending = PrivateStore(app).pendingVideos().first().first
            val copy = File(app.cacheDir, "corte.mp4").apply { delete() }
            pending.copyTo(copy)
            engine.stopRecording()
            RandomAccessFile(copy, "rw").use { file ->
                val result = Mp4Recovery.repair(file.channel)
                Log.i(TAG, "recuperação: ${result.outcome}, ${result.durationMs} ms")
                assertEquals(Mp4Recovery.Outcome.RECOVERED, result.outcome)
            }
            val reader = android.media.MediaMetadataRetriever()
            reader.setDataSource(copy.absolutePath)
            val duration = checkNotNull(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            reader.release()
            assertTrue("só $duration ms recuperados", duration >= 2_500)
        } finally {
            runCatching { engine.close() }
            engine.release()
            PrivateStore(app).roots.forEach { File(it, folder).deleteRecursively() }
        }
    }

    private companion object {
        const val TAG = "FGCineTeste"
    }
}
