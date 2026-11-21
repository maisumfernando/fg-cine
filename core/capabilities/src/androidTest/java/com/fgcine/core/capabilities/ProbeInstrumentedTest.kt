package com.fgcine.core.capabilities

import android.Manifest
import android.hardware.camera2.CameraManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.fgcine.core.capabilities.model.FpsRange
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.probe.CameraRig
import com.fgcine.core.capabilities.probe.CameraVideoTests
import com.fgcine.core.capabilities.probe.CodecStressProbe
import com.fgcine.core.capabilities.probe.DisplaySnapshot
import com.fgcine.core.capabilities.probe.GlProbe
import com.fgcine.core.capabilities.probe.HuaweiEngineProbe
import com.fgcine.core.capabilities.probe.ProbeRunner
import com.fgcine.core.capabilities.probe.SessionMode
import com.fgcine.core.capabilities.probe.VideoCombo
import com.fgcine.core.capabilities.probe.VideoRoute
import com.fgcine.core.capabilities.report.ReportText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Roda a sonda de verdade em um aparelho ou emulador: abre câmeras, codifica e grava áudio. */
@RunWith(AndroidJUnit4::class)
class ProbeInstrumentedTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun fullProbeFinishesUnderThreeMinutesAndReportsEverything() = runBlocking {
        val report = ProbeRunner(context, DisplaySnapshot()).run { }

        assertTrue("levou ${report.profile.durationMs} ms", report.profile.durationMs < 180_000)
        assertTrue("sistema: ${report.raw["sistema"]}", report.profile.system.model.isNotBlank())
        assertTrue(report.profile.encoders.isNotEmpty())
        for (section in listOf("sistema", "cameras", "codecs", "audio", "teste_de_codificacao")) {
            assertTrue("sem a seção $section", report.raw.containsKey(section))
        }
        assertTrue(ReportText.build(report.profile, report.verdicts).contains("== RECURSOS NESTE APARELHO =="))
        assertEquals(report.verdicts.size, report.verdicts.distinctBy { it.id }.size)
    }

    /**
     * O emulador não tem codificador de hardware, então o teste de 4K da sonda para antes de gerar
     * quadros. Aqui o mesmo caminho (EGL, shader, pacing e MediaCodec) roda em um codificador de software.
     */
    @Test
    fun encodingPathDeliversFramesThroughTheGpu() {
        val probe = CodecStressProbe(context, hardwareOnly = false)
        val request = CodecStressProbe.Request(Mime.AVC, 640, 480, 15, 2_000_000, tenBit = false)
        val result = probe.drive("teste", listOf(request), durationMs = 2_000)

        val encoder = result.encoders.single()
        assertTrue("erro: ${encoder.error}", encoder.error == null)
        assertTrue("só ${encoder.encodedFrames} quadros: ${result.detail}", encoder.encodedFrames >= 10)
        assertTrue(encoder.measuredBitrateMbps > 0)
        assertTrue(result.status != TestStatus.NAO_EXECUTADO)
    }

    @Test
    fun encodingPathFeedsTwoEncodersFromOneGpuContext() {
        val probe = CodecStressProbe(context, hardwareOnly = false)
        val result = probe.drive(
            "duplo",
            listOf(
                CodecStressProbe.Request(Mime.AVC, 640, 480, 15, 2_000_000, tenBit = false),
                CodecStressProbe.Request(Mime.AVC, 320, 240, 15, 1_000_000, tenBit = false),
            ),
            durationMs = 2_000,
        )
        assertEquals(2, result.encoders.size)
        assertTrue(result.detail, result.encoders.all { it.encodedFrames >= 10 && it.error == null })
    }

    /** O caminho real do app, câmera → textura → GPU → codificador, na câmera do emulador. */
    @Test
    fun cameraThroughGpuReachesTheEncoder() = runBlocking {
        val manager = context.getSystemService(CameraManager::class.java)
        val id = manager.cameraIdList.first()
        val rig = CameraRig(manager)
        val combo = VideoCombo("teste", 640, 480, 30, SessionMode.NORMAL, FpsRange(15, 30), VideoRoute.GPU)
        val camera = rig.open(id)
        try {
            val result = CameraVideoTests(rig) { null }.run(camera, combo)
            assertTrue("capturados: ${result.capturedFrames}; ${result.detail}", result.capturedFrames > 0)
            assertTrue("codificados: ${result.encodedFrames}; ${result.detail}", result.encodedFrames > 0)
            assertEquals("GPU", result.route)
            assertTrue(result.gpuDrawP95Ms != null)
        } finally {
            camera.closeAndWait()
            rig.release()
        }
    }

    /** Como é gravada a alta velocidade: prévia e codificador juntos. */
    @Test
    fun previewAndEncoderTogetherDeliverFrames() = runBlocking {
        val manager = context.getSystemService(CameraManager::class.java)
        val rig = CameraRig(manager)
        val combo = VideoCombo("teste", 640, 480, 30, SessionMode.NORMAL, FpsRange(15, 30), VideoRoute.PREVIA_E_CODIFICADOR)
        val camera = rig.open(manager.cameraIdList.first())
        try {
            val result = CameraVideoTests(rig) { null }.run(camera, combo)
            assertTrue("codificados: ${result.encodedFrames}; ${result.detail}", result.encodedFrames > 0)
        } finally {
            camera.closeAndWait()
            rig.release()
        }
    }

    @Test
    fun huaweiEngineProbeIsSafeOutsideHuaweiDevices() {
        val result = HuaweiEngineProbe(context).probe()
        assertTrue(result.modes.isEmpty())
    }

    @Test
    fun gpuProbeReadsVersionAndExtensions() {
        val gl = GlProbe.probe()
        assertTrue(gl.majorVersion >= 3)
        assertTrue(!gl.renderer.isNullOrBlank())
        assertTrue(gl.extensions.isNotEmpty())
    }
}
