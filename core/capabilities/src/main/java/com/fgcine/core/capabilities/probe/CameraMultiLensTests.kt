package com.fgcine.core.capabilities.probe

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import androidx.annotation.RequiresApi
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.PhysicalStreamTest
import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.model.ZoomStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

/** Testa se dá para chegar em cada lente: abrindo a lente física ou trocando pelo zoom. */
internal class CameraMultiLensTests(private val rig: CameraRig) {

    /** Pede imagem de cada lente física da câmera lógica, uma de cada vez. */
    suspend fun physicalStream(camera: OpenCamera, physicalId: String): PhysicalStreamTest {
        val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 3)
        var session: CameraCaptureSession? = null
        try {
            val output = OutputConfiguration(reader.surface).apply { setPhysicalCameraId(physicalId) }
            val supported = runCatching {
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(output),
                    Executor { rig.cameraHandler.post(it) },
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) = Unit
                        override fun onConfigureFailed(s: CameraCaptureSession) = Unit
                    },
                )
                camera.device.isSessionConfigurationSupported(config)
            }.getOrNull()
            if (supported == false) {
                return PhysicalStreamTest(physicalId, TestStatus.NAO_SUPORTADO, detail = "O aparelho diz que essa saída não é suportada.")
            }
            session = rig.session(camera.device, listOf(output))
            val frame = CompletableDeferred<Unit>()
            reader.setOnImageAvailableListener({ r ->
                runCatching {
                    r.acquireLatestImage()?.use { frame.complete(Unit) }
                }
            }, rig.imageHandler)
            var focal: Float? = null
            val request = camera.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { addTarget(reader.surface) }.build()
            session.setRepeatingRequest(request, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    val physical = runCatching { result.physicalCameraResults[physicalId] }.getOrNull()
                    focal = physical?.get(CaptureResult.LENS_FOCAL_LENGTH) ?: focal
                }
            }, rig.cameraHandler)
            val got = withTimeoutOrNull(2_500) { frame.await() } != null
            return if (got) {
                PhysicalStreamTest(physicalId, TestStatus.OK, focal)
            } else {
                PhysicalStreamTest(physicalId, TestStatus.FALHOU, focal, "Sessão abriu, mas nenhum quadro chegou.")
            }
        } finally {
            session?.let { rig.closeSession(it) }
            runCatching { reader.close() }
        }
    }

    /** Percorre o zoom e anota qual lente o aparelho usa em cada razão. */
    @RequiresApi(30)
    suspend fun zoomSweep(camera: OpenCamera, facts: CameraFacts): List<ZoomStep> {
        val min = facts.zoomRatioMin ?: return emptyList()
        val max = facts.zoomRatioMax ?: return emptyList()
        if (max <= min) return emptyList()
        val ratios = listOf(min, 1f, 2f, 3.5f, 5f, 10f, max).filter { it in min..max }.distinct().sorted()
        val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 3)
        var session: CameraCaptureSession? = null
        try {
            session = rig.session(camera.device, listOf(OutputConfiguration(reader.surface)))
            reader.setOnImageAvailableListener({ r ->
                runCatching { r.acquireLatestImage()?.close() }
            }, rig.imageHandler)
            val steps = ArrayList<ZoomStep>()
            for (ratio in ratios) {
                var physical: String? = null
                var focal: Float? = null
                val request = camera.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                    addTarget(reader.surface)
                    set(CaptureRequest.CONTROL_ZOOM_RATIO, ratio)
                }.build()
                session.setRepeatingRequest(request, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        physical = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) ?: vendorActiveLens(result) ?: physical
                        focal = result.get(CaptureResult.LENS_FOCAL_LENGTH) ?: focal
                    }
                }, rig.cameraHandler)
                delay(ZOOM_SETTLE_MS)
                steps += ZoomStep(ratio, physical, focal)
            }
            return steps
        } finally {
            session?.let { rig.closeSession(it) }
            runCatching { reader.close() }
        }
    }

    /** O Pura 80 Pro informa a lente em uso numa chave própria: `previewCameraPhysicalId`. */
    private fun vendorActiveLens(result: TotalCaptureResult): String? = runCatching {
        val key = result.keys.firstOrNull { it.name.endsWith("previewCameraPhysicalId") } ?: return null
        when (val value = result.get(key)) {
            is IntArray -> value.firstOrNull()?.toString()
            is ByteArray -> value.firstOrNull()?.toString()
            else -> value?.toString()
        }
    }.getOrNull()

    private companion object {
        const val ZOOM_SETTLE_MS = 450L
    }
}
