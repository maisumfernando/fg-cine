package com.fgcine.core.capabilities.probe

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import android.media.Image
import android.media.ImageReader
import androidx.annotation.RequiresApi
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.CameraTests
import com.fgcine.core.capabilities.model.IspTest
import com.fgcine.core.capabilities.model.SizeEntry
import com.fgcine.core.capabilities.model.TestStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/**
 * Testes de ISP: pede uma configuração, mede a imagem e diz se o aparelho obedeceu.
 * Anunciar um recurso não basta: a especificação pede a confirmação pela imagem.
 */
internal class CameraIspTests(private val rig: CameraRig) {

    private class Lastly(val exposureNs: Long?, val iso: Int?, val focus: Float?)

    private inner class Sampler(
        val device: CameraDevice,
        val session: CameraCaptureSession,
        val reader: ImageReader,
    ) {
        private val tagOfTimestamp = ConcurrentHashMap<Long, String>()
        @Volatile private var wantedTag: String? = null
        @Volatile private var skip = 0
        @Volatile private var wanted = 0
        private val frames = ArrayList<CropFrame>()
        @Volatile private var done: CompletableDeferred<FrameSample>? = null
        @Volatile var lastResult: TotalCaptureResult? = null

        private val callback = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) {
                (r.tag as? String)?.let { tagOfTimestamp[timestamp] = it }
            }

            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                lastResult = result
            }
        }

        init {
            reader.setOnImageAvailableListener({ r ->
                runCatching {
                    r.acquireLatestImage()?.use { image -> onImage(image) }
                }
            }, rig.imageHandler)
        }

        private fun onImage(image: Image) {
            val tag = tagOfTimestamp.remove(image.timestamp) ?: return
            val target = done ?: return
            if (tag != wantedTag) return
            if (skip > 0) {
                skip--
                return
            }
            val crop = readCrop(image)
            val ready = synchronized(frames) {
                frames += crop
                if (frames.size >= wanted) frames.toList() else null
            }
            if (ready != null) target.complete(FrameMetrics.aggregate(ready))
        }

        suspend fun sample(tag: String, frameCount: Int = 3, skipFrames: Int = 2, configure: CaptureRequest.Builder.() -> Unit): FrameSample? {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(reader.surface)
                setTag(tag)
                configure()
            }
            synchronized(frames) { frames.clear() }
            skip = skipFrames
            wanted = frameCount
            wantedTag = tag
            val deferred = CompletableDeferred<FrameSample>()
            done = deferred
            session.setRepeatingRequest(builder.build(), callback, rig.cameraHandler)
            return withTimeoutOrNull(SAMPLE_TIMEOUT_MS) { deferred.await() }.also { done = null }
        }

        /** Deixa exposição, balanço de branco e foco assentarem e devolve o que o aparelho escolheu. */
        suspend fun settle(): Lastly {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(reader.surface)
                setTag("assentar")
            }
            session.setRepeatingRequest(builder.build(), callback, rig.cameraHandler)
            delay(SETTLE_MS)
            val r = lastResult
            return Lastly(
                r?.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                r?.get(CaptureResult.SENSOR_SENSITIVITY),
                r?.get(CaptureResult.LENS_FOCUS_DISTANCE),
            )
        }
    }

    /** Dump das chaves de fabricante em um resultado real e nos valores padrão de gravação. */
    private fun vendorDump(sampler: Sampler, chars: CameraCharacteristics): JsonObject = buildJsonObject {
        put("valores_de_resultado", buildJsonObject {
            sampler.lastResult?.let { result ->
                for (key in result.keys) {
                    if (key.name.startsWith("android.")) continue
                    put(key.name, valueToJson { result.get(key) })
                }
            }
        })
        put("padrao_de_gravacao", buildJsonObject {
            val builder = sampler.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            for (key in chars.availableCaptureRequestKeys) {
                if (key.name.startsWith("android.")) continue
                put(key.name, valueToJson { builder.get(key) })
            }
        })
    }

    private inline fun valueToJson(read: () -> Any?): JsonElement =
        runCatching { JsonValues.toJson(read(), CameraStaticProbe::androidValueToJson) }
            .getOrElse { kotlinx.serialization.json.JsonPrimitive("<erro: ${it.describe()}>") }

    suspend fun run(
        camera: OpenCamera,
        facts: CameraFacts,
        chars: CameraCharacteristics,
        rawOut: MutableMap<String, JsonElement>,
    ): CameraTests {
        val size = chooseYuvSize(facts) ?: return CameraTests(
            tonemapCurve = IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não entrega YUV."),
            edgeOff = IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não entrega YUV."),
            noiseReductionOff = IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não entrega YUV."),
            manualWhiteBalance = IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não entrega YUV."),
            manualExposure = IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não entrega YUV."),
        )
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 6)
        var session: CameraCaptureSession? = null
        try {
            session = rig.session(camera.device, listOf(OutputConfiguration(reader.surface)))
            val sampler = Sampler(camera.device, session, reader)
            val settled = sampler.settle()
            runCatching { rawOut["chaves_de_fabricante_valores"] = vendorDump(sampler, chars) }

            val lockBase: CaptureRequest.Builder.() -> Unit = {
                if (facts.aeLockAvailable) set(CaptureRequest.CONTROL_AE_LOCK, true)
                if (facts.awbLockAvailable) set(CaptureRequest.CONTROL_AWB_LOCK, true)
                val focus = settled.focus
                if (focus != null && "OFF" in facts.afModes && (facts.minFocusDistanceDiopters ?: 0f) > 0f) {
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
                }
            }

            val tonemapCurve = isolated { tonemapCurveTest(sampler, facts, lockBase) }
            val tonemapGamma = isolated { tonemapGammaTest(sampler, facts, lockBase) }
            val edge = isolated { edgeTest(sampler, facts, lockBase) }
            val noise = isolated { noiseTest(sampler, facts, lockBase) }
            val wb = isolated { whiteBalanceTest(sampler, facts, lockBase) }
            val exposure = isolated { manualExposureTest(sampler, facts, settled, lockBase) }
            val iso = isolated { manualIsoTest(sampler, facts, settled, lockBase) }
            return CameraTests(
                tonemapCurve = tonemapCurve,
                tonemapGamma = tonemapGamma,
                edgeOff = edge,
                noiseReductionOff = noise,
                manualWhiteBalance = wb,
                manualExposure = exposure,
                manualIso = iso,
            )
        } finally {
            session?.let { rig.closeSession(it) }
            runCatching { reader.close() }
        }
    }

    /** Um controle que dê erro não apaga o resultado dos outros. */
    private suspend fun isolated(test: suspend () -> IspTest): IspTest = try {
        test()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        IspTest(TestStatus.FALHOU, detail = t.describe())
    }

    private fun IspMeasurement.toTest(): IspTest = IspTest(
        status = if (inconclusive) TestStatus.INCONCLUSIVO else TestStatus.OK,
        honored = honored,
        detail = detail,
    )

    private val noFrame = IspTest(TestStatus.FALHOU, detail = "Nenhum quadro chegou dentro do tempo.")

    private suspend fun tonemapCurveTest(s: Sampler, f: CameraFacts, base: CaptureRequest.Builder.() -> Unit): IspTest {
        if ("android.tonemap.mode" !in f.requestKeys && "CONTRAST_CURVE" !in f.tonemapModes) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não anuncia curva de tom própria.")
        }
        val points = (f.tonemapMaxCurvePoints ?: 2).coerceIn(2, 32)
        val neutral = curvePoints(points) { it }
        val darkCurve = curvePoints(points) { it.pow(2.2f) }
        fun CaptureRequest.Builder.withCurve(values: FloatArray) {
            base()
            set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            set(CaptureRequest.TONEMAP_CURVE, TonemapCurve(values, values, values))
        }
        val baseline = s.sample("curva-sem") { base() }?.meanLuma
        val a = s.sample("curva-neutra-1") { withCurve(neutral) } ?: return noFrame
        val dark = s.sample("curva-escura") { withCurve(darkCurve) } ?: return noFrame
        val b = s.sample("curva-neutra-2") { withCurve(neutral) } ?: return noFrame
        return IspVerdicts.tonemapDark(a, dark, b, baseline).toTest()
    }

    private suspend fun tonemapGammaTest(s: Sampler, f: CameraFacts, base: CaptureRequest.Builder.() -> Unit): IspTest {
        if ("GAMMA_VALUE" !in f.tonemapModes) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não anuncia o modo de gama.")
        }
        val a = s.sample("gama-a") {
            base()
            set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_GAMMA_VALUE)
            set(CaptureRequest.TONEMAP_GAMMA, 1.0f)
        } ?: return noFrame
        val b = s.sample("gama-b") {
            base()
            set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_GAMMA_VALUE)
            set(CaptureRequest.TONEMAP_GAMMA, 4.0f)
        } ?: return noFrame
        return IspVerdicts.tonemap(a, b).toTest()
    }

    private suspend fun edgeTest(s: Sampler, f: CameraFacts, base: CaptureRequest.Builder.() -> Unit): IspTest {
        if ("OFF" !in f.edgeModes) return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não anuncia nitidez desligada.")
        val enabledMode = when {
            "HIGH_QUALITY" in f.edgeModes -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
            "FAST" in f.edgeModes -> CameraMetadata.EDGE_MODE_FAST
            else -> return IspTest(TestStatus.NAO_SUPORTADO, detail = "Só existe o modo desligado, sem comparação possível.")
        }
        val on1 = s.sample("nitidez-ligada-1") { base(); set(CaptureRequest.EDGE_MODE, enabledMode) } ?: return noFrame
        val off = s.sample("nitidez-desligada") { base(); set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF) } ?: return noFrame
        val on2 = s.sample("nitidez-ligada-2") { base(); set(CaptureRequest.EDGE_MODE, enabledMode) } ?: return noFrame
        return IspVerdicts.sharpness(on1, off, on2).toTest()
    }

    private suspend fun noiseTest(s: Sampler, f: CameraFacts, base: CaptureRequest.Builder.() -> Unit): IspTest {
        if ("OFF" !in f.noiseReductionModes) return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não anuncia redução de ruído desligada.")
        val enabledMode = when {
            "HIGH_QUALITY" in f.noiseReductionModes -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
            "FAST" in f.noiseReductionModes -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
            else -> return IspTest(TestStatus.NAO_SUPORTADO, detail = "Só existe o modo desligado, sem comparação possível.")
        }
        val on1 = s.sample("ruido-ligado-1", frameCount = 4) { base(); set(CaptureRequest.NOISE_REDUCTION_MODE, enabledMode) } ?: return noFrame
        val off = s.sample("ruido-desligado", frameCount = 4) { base(); set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF) } ?: return noFrame
        val on2 = s.sample("ruido-ligado-2", frameCount = 4) { base(); set(CaptureRequest.NOISE_REDUCTION_MODE, enabledMode) } ?: return noFrame
        return IspVerdicts.noise(on1, off, on2).toTest()
    }

    private suspend fun whiteBalanceTest(s: Sampler, f: CameraFacts, base: CaptureRequest.Builder.() -> Unit): IspTest {
        if ("android.colorCorrection.gains" !in f.requestKeys) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não anuncia ganhos de cor manuais.")
        }
        val identity = ColorSpaceTransform(intArrayOf(1, 1, 0, 1, 0, 1, 0, 1, 1, 1, 0, 1, 0, 1, 0, 1, 1, 1))
        val manual: CaptureRequest.Builder.(RggbChannelVector) -> Unit = { gains ->
            base()
            set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            set(CaptureRequest.COLOR_CORRECTION_GAINS, gains)
            set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, identity)
        }
        val warm = s.sample("wb-quente") { manual(RggbChannelVector(2.6f, 1f, 1f, 1f)) } ?: return noFrame
        val cool = s.sample("wb-frio") { manual(RggbChannelVector(1f, 1f, 1f, 2.6f)) } ?: return noFrame
        return IspVerdicts.whiteBalance(warm, cool).toTest()
    }

    private suspend fun manualExposureTest(
        s: Sampler,
        f: CameraFacts,
        settled: Lastly,
        base: CaptureRequest.Builder.() -> Unit,
    ): IspTest {
        // O relatório real mostrou exposição automática desligável, sem as chaves anunciadas. Vale tentar:
        // anunciar ou não é só o que o aparelho diz, e a imagem é que decide.
        if ("OFF" !in f.aeModes) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não permite desligar a exposição automática.")
        }
        val announced = "android.sensor.exposureTime" in f.requestKeys
        val iso = (settled.iso ?: 400).coerceIn(f.isoMin ?: 1, f.isoMax ?: Int.MAX_VALUE)
        val exposure = (settled.exposureNs ?: 10_000_000L)
        val manual: CaptureRequest.Builder.(Long) -> Unit = { time ->
            base()
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
        }
        val full = s.sample("exposicao-cheia") { manual(exposure) } ?: return noFrame
        val quarterTime = (exposure / 4).coerceAtLeast(f.exposureMinNs ?: 1L)
        val quarter = s.sample("exposicao-quarto") { manual(quarterTime) } ?: return noFrame
        val echo = s.lastResult?.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        val echoOk = echo == null || kotlin.math.abs(echo - quarterTime) <= quarterTime / 4
        val result = IspVerdicts.manualExposure(full, quarter, echoOk)
        val note = if (announced) "" else " (chaves não anunciadas pelo aparelho)"
        return result.copy(detail = "${result.detail}; pedido ${quarterTime / 1000} µs, informado ${echo?.div(1000)} µs$note").toTest()
    }

    /** O obturador foi confirmado no primeiro relatório; o ISO precisa de teste próprio. */
    private suspend fun manualIsoTest(
        s: Sampler,
        f: CameraFacts,
        settled: Lastly,
        base: CaptureRequest.Builder.() -> Unit,
    ): IspTest {
        if ("OFF" !in f.aeModes) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "O aparelho não permite desligar a exposição automática.")
        }
        val isoMin = f.isoMin ?: 50
        val isoMax = f.isoMax ?: 3200
        val reference = (settled.iso ?: 400).coerceIn(isoMin, isoMax)
        val high = (reference * 4).coerceAtMost(isoMax)
        val low = if (high >= reference * 2) reference else (reference / 4).coerceAtLeast(isoMin)
        val time = (settled.exposureNs ?: 10_000_000L) / 4
        val manual: CaptureRequest.Builder.(Int) -> Unit = { iso ->
            base()
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, time)
            set(CaptureRequest.SENSOR_SENSITIVITY, iso)
        }
        val darker = s.sample("iso-menor") { manual(low) } ?: return noFrame
        val brighter = s.sample("iso-maior") { manual(high) } ?: return noFrame
        val echo = s.lastResult?.get(CaptureResult.SENSOR_SENSITIVITY)
        val echoOk = echo == null || kotlin.math.abs(echo - high) <= high / 4
        val result = IspVerdicts.manualIso(darker, brighter, echoOk)
        return result.copy(detail = "${result.detail}; pedido ISO $low e $high, informado $echo").toTest()
    }

    /** Teste de 10 bits: pede HLG10 e conta os níveis que chegam na saída P010. */
    @RequiresApi(33)
    suspend fun tenBitTest(camera: OpenCamera, facts: CameraFacts): IspTest {
        if ("HLG10" !in facts.dynamicRangeProfiles) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não anuncia HLG10.")
        }
        val size = facts.formats["YCBCR_P010"].orEmpty()
            .filter { it.width <= 1920 && it.height <= 1080 }
            .maxByOrNull { it.width * it.height }
            ?: facts.formats["YCBCR_P010"].orEmpty().minByOrNull { it.width * it.height }
            ?: return IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não entrega P010 para leitura.")
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YCBCR_P010, 4)
        var session: CameraCaptureSession? = null
        try {
            val output = OutputConfiguration(reader.surface).apply { dynamicRangeProfile = DynamicRangeProfiles.HLG10 }
            session = rig.session(camera.device, listOf(output))
            val done = CompletableDeferred<Pair<Int, Double>>()
            var skip = 8
            reader.setOnImageAvailableListener({ r ->
                runCatching {
                    r.acquireLatestImage()?.use { image ->
                        if (skip-- <= 0 && !done.isCompleted) done.complete(FrameMetrics.tenBitLevels(readP010Luma(image)))
                    }
                }
            }, rig.imageHandler)
            val request = camera.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { addTarget(reader.surface) }
            session.setRepeatingRequest(request.build(), null, rig.cameraHandler)
            val (levels, lowBits) = withTimeoutOrNull(SAMPLE_TIMEOUT_MS * 2) { done.await() }
                ?: return IspTest(TestStatus.FALHOU, detail = "Nenhum quadro HLG chegou dentro do tempo.")
            return IspVerdicts.tenBit(levels, lowBits).toTest()
        } finally {
            session?.let { rig.closeSession(it) }
            runCatching { reader.close() }
        }
    }

    private fun chooseYuvSize(facts: CameraFacts): SizeEntry? {
        val sizes = facts.formats["YUV_420_888"].orEmpty()
        return sizes.filter { it.width <= 1920 && it.height <= 1080 }.maxByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { it.width * it.height }
    }

    private fun readCrop(image: Image): CropFrame {
        val y = image.planes[0]
        val cropW = minOf(CROP, image.width)
        val cropH = minOf(CROP, image.height)
        val startX = (image.width - cropW) / 2
        val startY = (image.height - cropH) / 2
        val luma = ByteArray(cropW * cropH)
        val buffer = y.buffer
        for (row in 0 until cropH) {
            buffer.position((startY + row) * y.rowStride + startX * y.pixelStride)
            if (y.pixelStride == 1) {
                buffer.get(luma, row * cropW, cropW)
            } else {
                for (col in 0 until cropW) {
                    luma[row * cropW + col] = buffer.get((startY + row) * y.rowStride + (startX + col) * y.pixelStride)
                }
            }
        }
        return CropFrame(luma, cropW, cropH, chromaMean(image.planes[1], image), chromaMean(image.planes[2], image))
    }

    private fun chromaMean(plane: Image.Plane, image: Image): Double {
        val buffer = plane.buffer
        val w = image.width / 2
        val h = image.height / 2
        var sum = 0L
        var count = 0
        var row = h / 4
        while (row < h * 3 / 4) {
            var col = w / 4
            while (col < w * 3 / 4) {
                val index = row * plane.rowStride + col * plane.pixelStride
                if (index < buffer.limit()) {
                    sum += buffer.get(index).toInt() and 0xFF
                    count++
                }
                col += 8
            }
            row += 8
        }
        return if (count == 0) 128.0 else sum.toDouble() / count
    }

    private fun readP010Luma(image: Image): ShortArray {
        val plane = image.planes[0]
        val buffer = plane.buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val out = ShortArray((image.width / 4) * (image.height / 4))
        var i = 0
        var row = 0
        while (row < image.height && i < out.size) {
            var col = 0
            while (col < image.width && i < out.size) {
                val index = row * plane.rowStride + col * plane.pixelStride
                if (index + 1 < buffer.limit()) out[i++] = buffer.getShort(index)
                col += 4
            }
            row += 4
        }
        return if (i == out.size) out else out.copyOf(i)
    }

    private fun curvePoints(count: Int, f: (Float) -> Float): FloatArray {
        val out = FloatArray(count * 2)
        for (i in 0 until count) {
            val x = i.toFloat() / (count - 1)
            out[i * 2] = x
            out[i * 2 + 1] = f(x).coerceIn(0f, 1f)
        }
        return out
    }

    private companion object {
        const val SETTLE_MS = 900L
        const val SAMPLE_TIMEOUT_MS = 2_000L
        const val CROP = 640
    }
}
