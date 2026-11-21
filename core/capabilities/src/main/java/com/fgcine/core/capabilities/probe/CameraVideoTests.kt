package com.fgcine.core.capabilities.probe

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Range
import android.view.Surface
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.model.VideoTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Grava 3 segundos e mede os quadros que chegaram de verdade. Também anota exposição, ISO e
 * duração de quadro: é o que explica uma taxa abaixo da pedida.
 */
internal class CameraVideoTests(private val rig: CameraRig, private val thermalStatus: () -> Int?) {

    private class EncoderRun(val codec: MediaCodec, val surface: Surface, val name: String, val bitrateBps: Int) {
        val encodedFrames = AtomicInteger()
        val finished = CompletableDeferred<Unit>()
        @Volatile var error: String? = null
    }

    suspend fun run(camera: OpenCamera, combo: VideoCombo): VideoTest {
        val encoder = startEncoder(combo)
        val capturedNs = Collections.synchronizedList(ArrayList<Long>())
        val frameDurationsNs = Collections.synchronizedList(ArrayList<Long>())
        val exposuresNs = Collections.synchronizedList(ArrayList<Long>())
        val isos = Collections.synchronizedList(ArrayList<Long>())
        val failures = AtomicInteger()
        var session: CameraCaptureSession? = null
        var pipeline: GlPipeline? = null
        try {
            val targets: List<Surface> = when (combo.route) {
                VideoRoute.DIRETO -> listOf(encoder.surface)
                VideoRoute.GPU -> {
                    val gl = GlPipeline(combo.width, combo.height, encoder.surface)
                    pipeline = gl
                    guarded("gpu-entrada", 5_000) { gl.start() }
                    listOf(gl.cameraSurface)
                }
                VideoRoute.PREVIA_E_CODIFICADOR -> {
                    val gl = GlPipeline(combo.width, combo.height, null)
                    pipeline = gl
                    guarded("gpu-previa", 5_000) { gl.start() }
                    listOf(gl.cameraSurface, encoder.surface)
                }
            }
            val highSpeed = combo.mode == SessionMode.ALTA_VELOCIDADE
            val opened = rig.session(camera.device, targets.map { OutputConfiguration(it) }, highSpeed = highSpeed)
            session = opened

            val callback = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    result.get(CaptureResult.SENSOR_TIMESTAMP)?.let { capturedNs.add(it) }
                    result.get(CaptureResult.SENSOR_FRAME_DURATION)?.let { frameDurationsNs.add(it) }
                    result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { exposuresNs.add(it) }
                    result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { isos.add(it.toLong()) }
                }

                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
                    if (f.reason == CaptureFailure.REASON_ERROR) failures.incrementAndGet()
                }
            }

            val builder = camera.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                targets.forEach { addTarget(it) }
                if (combo.mode == SessionMode.DURACAO_MANUAL) {
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_FRAME_DURATION, 1_000_000_000L / combo.fps)
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, 1_000_000_000L / (combo.fps * 2))
                    set(CaptureRequest.SENSOR_SENSITIVITY, MANUAL_TEST_ISO)
                } else {
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(combo.fpsRange.min, combo.fpsRange.max))
                }
            }

            if (opened is CameraConstrainedHighSpeedCaptureSession) {
                val burst = opened.createHighSpeedRequestList(builder.build())
                opened.setRepeatingBurst(burst, callback, rig.cameraHandler)
            } else {
                opened.setRepeatingRequest(builder.build(), callback, rig.cameraHandler)
            }

            delay(VideoCombos.RECORD_MS)

            // Para sem abortar: os quadros a caminho precisam chegar ao codificador para a conta fechar.
            runCatching { guarded("parar-repeticao", 2_000) { opened.stopRepeating() } }
            delay(IN_FLIGHT_MS)
            rig.closeSession(opened)
            session = null
            runCatching { encoder.codec.signalEndOfInputStream() }
            withTimeoutOrNull(DRAIN_TIMEOUT_MS) { encoder.finished.await() }
        } finally {
            session?.let { rig.closeSession(it) }
            pipeline?.let { gl -> runCatching { guarded("parar-gpu", 4_000) { gl.release() } } }
            stopEncoder(encoder)
        }

        val timestamps = capturedNs.toLongArray()
        val capture = FrameTiming.analyze(timestamps, combo.fps.toDouble())
        val capturedTotal = timestamps.distinct().size
        val encodedTotal = encoder.encodedFrames.get()
        val coverage = FrameTiming.coverage(capturedTotal, encodedTotal)
        val deliveredFps = capture.measuredFps * coverage
        val gpuError = pipeline?.error
        val status = when {
            encoder.error != null || gpuError != null -> TestStatus.FALHOU
            else -> FrameTiming.classify(deliveredFps, combo.fps.toDouble())
        }
        val notes = buildList {
            encoder.error?.let { add("Erro do codificador: $it") }
            gpuError?.let { add("Erro na GPU: $it") }
            if (combo.fpsRange.min != combo.fpsRange.max) add("Faixa variável ${combo.fpsRange}.")
            if (capturedTotal == 0) {
                add("A câmera não entregou nenhum quadro.")
            } else if (coverage < 0.97) {
                add("O codificador só recebeu $encodedTotal de $capturedTotal quadros capturados.")
            }
        }
        return VideoTest(
            label = combo.label,
            width = combo.width,
            height = combo.height,
            targetFps = combo.fps,
            sessionMode = combo.mode.name,
            status = status,
            codec = encoder.name,
            bitrateMbps = encoder.bitrateBps / 1_000_000.0,
            captureFps = capture.measuredFps,
            encodedFps = deliveredFps,
            capturedFrames = capturedTotal,
            encodedFrames = encodedTotal,
            gaps = capture.gaps,
            p95IntervalMs = capture.p95IntervalMs,
            maxIntervalMs = capture.maxIntervalMs,
            failedCaptures = failures.get(),
            detail = notes.joinToString(" "),
            route = combo.route.name,
            medianFrameDurationMs = FrameTiming.median(frameDurationsNs.toList())?.let { it / 1_000_000.0 },
            medianExposureMs = FrameTiming.median(exposuresNs.toList())?.let { it / 1_000_000.0 },
            medianIso = FrameTiming.median(isos.toList())?.toInt(),
            gpuDrawP95Ms = pipeline?.drawTimesMs?.toList()?.takeIf { it.isNotEmpty() }?.let { FrameTiming.percentile95(it) },
            thermalStatus = thermalStatus(),
        )
    }

    private fun startEncoder(combo: VideoCombo): EncoderRun {
        var lastError: Throwable? = null
        for (mime in listOf(Mime.HEVC, Mime.AVC)) {
            var codec: MediaCodec? = null
            try {
                codec = MediaCodec.createEncoderByType(mime)
                // O relatório real mostrou o limite do aparelho (100 Mbps): pedir mais pode ser recusado.
                val wanted = VideoCombos.bitrateBps(combo.width, combo.height, combo.fps)
                val range = codec.codecInfo.getCapabilitiesForType(mime).videoCapabilities?.bitrateRange
                val bitrate = range?.clamp(wanted) ?: wanted
                val format = MediaFormat.createVideoFormat(mime, combo.width, combo.height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, combo.fps)
                    setInteger(MediaFormat.KEY_OPERATING_RATE, combo.fps)
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                val run = arrayOfNulls<EncoderRun>(1)
                codec.setCallback(object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

                    override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                        runCatching {
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                                run[0]?.encodedFrames?.incrementAndGet()
                            }
                            c.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) run[0]?.finished?.complete(Unit)
                        }
                    }

                    override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                        run[0]?.error = e.describe()
                        run[0]?.finished?.complete(Unit)
                    }

                    override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) = Unit
                }, rig.encoderHandler)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = codec.createInputSurface()
                val encoder = EncoderRun(codec, surface, codec.name, bitrate)
                run[0] = encoder
                codec.start()
                return encoder
            } catch (t: Throwable) {
                lastError = t
                runCatching { codec?.release() }
            }
        }
        throw ProbeFailure("nenhum codificador aceitou ${combo.label}: ${lastError?.describe()}")
    }

    private suspend fun stopEncoder(encoder: EncoderRun) {
        runCatching {
            guarded("parar-encoder", 3_000) {
                runCatching { encoder.codec.stop() }
                encoder.codec.release()
                encoder.surface.release()
            }
        }
    }

    private companion object {
        const val MANUAL_TEST_ISO = 200
        const val IN_FLIGHT_MS = 200L
        const val DRAIN_TIMEOUT_MS = 600L
    }
}
