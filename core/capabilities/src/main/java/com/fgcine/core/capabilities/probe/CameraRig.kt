package com.fgcine.core.capabilities.probe

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

internal class OpenCamera(val device: CameraDevice, private val closed: CompletableDeferred<Unit>) {
    /** Espera o fechamento de verdade: abrir a mesma câmera antes disso dá CAMERA_IN_USE. */
    suspend fun closeAndWait() {
        runCatching { guarded("fechar-camera", 3_000) { device.close() } }
        withTimeoutOrNull(3_000) { closed.await() }
    }
}

/**
 * Threads e operações básicas da Camera2 usadas pelos testes ativos.
 *
 * Os retornos da câmera usam CompletableDeferred porque podem chegar mais de um: uma câmera
 * pode abrir e cair logo em seguida. Completar duas vezes é inofensivo; retomar uma corrotina
 * duas vezes derruba o processo na thread da câmera.
 */
internal class CameraRig(private val manager: CameraManager) {
    private val cameraThread = HandlerThread("fg-sonda-camera").apply { start() }
    private val imageThread = HandlerThread("fg-sonda-imagem").apply { start() }
    private val encoderThread = HandlerThread("fg-sonda-encoder").apply { start() }

    val cameraHandler = Handler(cameraThread.looper)
    val imageHandler = Handler(imageThread.looper)
    val encoderHandler = Handler(encoderThread.looper)
    private val executor = Executor { cameraHandler.post(it) }

    /** Quantas vezes uma câmera aberta caiu. Pega também a queda que volta antes de dar para notar. */
    val deviceLostEvents = AtomicInteger()
    @Volatile var lastLossReason = ""
        private set

    private fun deviceLost(reason: String) {
        lastLossReason = reason
        deviceLostEvents.incrementAndGet()
    }

    @SuppressLint("MissingPermission")
    suspend fun open(id: String, timeoutMs: Long = 4_000): OpenCamera {
        val closed = CompletableDeferred<Unit>()
        val opened = CompletableDeferred<OpenCamera>()
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!opened.complete(OpenCamera(camera, closed))) camera.close()
            }

            override fun onDisconnected(camera: CameraDevice) {
                if (opened.isCompleted) deviceLost("câmera $id desconectada")
                camera.close()
                opened.completeExceptionally(ProbeFailure("câmera $id desconectada ao abrir"))
            }

            override fun onError(camera: CameraDevice, error: Int) {
                if (error == ERROR_CAMERA_DEVICE || error == ERROR_CAMERA_SERVICE) deviceLost("erro $error na câmera $id")
                camera.close()
                opened.completeExceptionally(ProbeFailure("erro $error ao abrir a câmera $id"))
            }

            override fun onClosed(camera: CameraDevice) {
                closed.complete(Unit)
            }
        }
        manager.openCamera(id, callback, cameraHandler)
        val result = withTimeoutOrNull(timeoutMs) { opened.await() }
        if (result == null) {
            // Se a câmera abrir depois do tempo limite, onOpened vê isto e a fecha.
            opened.cancel()
            throw ProbeFailure("tempo esgotado ao abrir a câmera $id")
        }
        return result
    }

    suspend fun session(
        device: CameraDevice,
        outputs: List<OutputConfiguration>,
        highSpeed: Boolean = false,
        timeoutMs: Long = 5_000,
    ): CameraCaptureSession {
        val configured = CompletableDeferred<CameraCaptureSession>()
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!configured.complete(session)) session.close()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                configured.completeExceptionally(ProbeFailure("o aparelho recusou a configuração da sessão"))
            }
        }
        val type = if (highSpeed) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR
        device.createCaptureSession(SessionConfiguration(type, outputs, executor, callback))
        val result = withTimeoutOrNull(timeoutMs) { configured.await() }
        if (result == null) {
            configured.cancel()
            throw ProbeFailure("tempo esgotado ao configurar a sessão")
        }
        return result
    }

    suspend fun closeSession(session: CameraCaptureSession) {
        runCatching {
            guarded("fechar-sessao", 3_000) {
                runCatching { session.stopRepeating() }
                runCatching { session.abortCaptures() }
                session.close()
            }
        }
    }

    fun release() {
        cameraThread.quitSafely()
        imageThread.quitSafely()
        encoderThread.quitSafely()
    }

    private companion object {
        const val ERROR_CAMERA_DEVICE = CameraDevice.StateCallback.ERROR_CAMERA_DEVICE
        const val ERROR_CAMERA_SERVICE = CameraDevice.StateCallback.ERROR_CAMERA_SERVICE
    }
}
