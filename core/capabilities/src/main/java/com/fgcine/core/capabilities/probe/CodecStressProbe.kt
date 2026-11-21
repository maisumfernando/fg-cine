package com.fgcine.core.capabilities.probe

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.BatteryManager
import android.os.PowerManager
import android.view.Surface
import com.fgcine.core.capabilities.model.EncoderStressResult
import com.fgcine.core.capabilities.model.EncoderStressSpec
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.model.StressLabels
import com.fgcine.core.capabilities.model.TestStatus
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Teste real de codificação da seção 5.1: 4K30 a 150 Mbps em HEVC 10 bits por 10 segundos,
 * depois dois codificadores em paralelo (4K + 1080p), medindo se o tempo real se mantém.
 */
internal class CodecStressProbe(private val context: Context, private val hardwareOnly: Boolean = true) {

    /** O codificador da Huawei recusou 10 bits em BT.709: testa as outras formas de pedir. */
    enum class TenBitVariant(val label: String, val standard: Int?, val transfer: Int?, val level: Int?) {
        HLG("BT.2020 HLG", MediaFormat.COLOR_STANDARD_BT2020, MediaFormat.COLOR_TRANSFER_HLG, null),
        PQ("BT.2020 PQ", MediaFormat.COLOR_STANDARD_BT2020, MediaFormat.COLOR_TRANSFER_ST2084, null),
        SDR("BT.709", MediaFormat.COLOR_STANDARD_BT709, MediaFormat.COLOR_TRANSFER_SDR_VIDEO, null),
        SEM_COR("sem dados de cor", null, null, null),
        NIVEL_51("nível 5.1", null, null, MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51),
    }

    class Request(
        val mime: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrateBps: Int,
        val tenBit: Boolean,
        val variant: TenBitVariant? = null,
    )

    private class Running(val request: Request, val spec: EncoderChoice, val codec: MediaCodec, val surface: Surface) {
        val frames = AtomicInteger()
        val bytes = AtomicLong()
        val eos = CountDownLatch(1)
        @Volatile var firstPtsUs = -1L
        @Volatile var lastPtsUs = -1L
        @Volatile var outputFormat = ""
        @Volatile var error: String? = null
    }

    private data class EncoderChoice(val name: String, val bitrateBps: Int)

    /** O primeiro codificador de hardware que aceita o formato, com a taxa ajustada ao limite dele. */
    private fun chooseEncoder(request: Request): EncoderChoice? {
        val candidates = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            info.isEncoder && (info.isHardwareAccelerated || !hardwareOnly) && info.supportedTypes.any { it.equals(request.mime, ignoreCase = true) }
        }
        for (info in candidates) {
            val caps = runCatching { info.getCapabilitiesForType(request.mime) }.getOrNull() ?: continue
            val video = caps.videoCapabilities ?: continue
            if (!runCatching { video.areSizeAndRateSupported(request.width, request.height, request.fps.toDouble()) }.getOrDefault(false)) continue
            if (request.tenBit && caps.profileLevels.none { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }) continue
            return EncoderChoice(info.name, request.bitrateBps.coerceIn(video.bitrateRange.lower, video.bitrateRange.upper))
        }
        return null
    }

    private fun start(request: Request, choice: EncoderChoice): Running {
        val format = MediaFormat.createVideoFormat(request.mime, request.width, request.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, choice.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, request.fps)
            setInteger(MediaFormat.KEY_OPERATING_RATE, request.fps)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (request.tenBit) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
                request.variant?.let { variant ->
                    variant.standard?.let {
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, it)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    }
                    variant.transfer?.let { setInteger(MediaFormat.KEY_COLOR_TRANSFER, it) }
                    variant.level?.let { setInteger(MediaFormat.KEY_LEVEL, it) }
                }
            }
        }
        val codec = MediaCodec.createByCodecName(choice.name)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            val running = Running(request, choice, codec, surface)
            codec.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

                override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    runCatching {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            running.frames.incrementAndGet()
                            running.bytes.addAndGet(info.size.toLong())
                            if (running.firstPtsUs < 0) running.firstPtsUs = info.presentationTimeUs
                            running.lastPtsUs = info.presentationTimeUs
                        }
                        c.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) running.eos.countDown()
                    }
                }

                override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                    running.error = e.describe()
                    running.eos.countDown()
                }

                override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
                    running.outputFormat = format.toString()
                }
            })
            codec.start()
            return running
        } catch (t: Throwable) {
            runCatching { codec.release() }
            throw t
        }
    }

    private fun stop(running: Running) {
        runCatching { running.codec.stop() }
        runCatching { running.codec.release() }
        runCatching { running.surface.release() }
    }

    fun drive(label: String, requests: List<Request>, durationMs: Long): EncoderStressResult {
        val thermalBefore = thermalStatus()
        val batteryBefore = batteryTempC()
        val specs = requests.map { request ->
            chooseEncoder(request) ?: throw ProbeFailure(
                "nenhum codificador${if (hardwareOnly) " de hardware" else ""} aceita ${request.width}x${request.height}@${request.fps} ${request.mime}" +
                    if (request.tenBit) " em 10 bits" else "",
            )
        }
        val runs = ArrayList<Running>()
        var source: GpuNoiseSource? = null
        val tenBit = requests.first().tenBit
        val fps = requests.first().fps
        val frameNs = 1_000_000_000L / fps
        var sourceDropped = 0
        var submitted = 0
        val startNs: Long
        try {
            requests.zip(specs).forEach { (request, choice) -> runs += start(request, choice) }
            source = GpuNoiseSource(tenBit, runs.map { it.surface })
            startNs = System.nanoTime()
            val totalFrames = (durationMs * fps / 1000).toInt()
            var index = 0
            while (index < totalFrames) {
                val pts = startNs + index * frameNs
                runs.forEachIndexed { i, run ->
                    source.draw(i, index / fps.toFloat(), pts, run.request.width, run.request.height)
                }
                submitted++
                val next = startNs + (index + 1) * frameNs
                val now = System.nanoTime()
                if (now < next) {
                    val waitNs = next - now
                    Thread.sleep(waitNs / 1_000_000, (waitNs % 1_000_000).toInt())
                    index++
                } else {
                    // Atrasou: mantém a linha do tempo real e conta o quadro que não foi gerado.
                    val behind = ((now - startNs) / frameNs).toInt()
                    sourceDropped += (behind - index - 1).coerceAtLeast(0)
                    index = behind.coerceAtLeast(index + 1)
                }
            }
            runs.forEach { runCatching { it.codec.signalEndOfInputStream() } }
            runs.forEach { it.eos.await(1_500, TimeUnit.MILLISECONDS) }
        } finally {
            runCatching { source?.release() }
            runs.forEach { stop(it) }
        }
        val elapsedMs = durationMs
        val expected = (durationMs * fps / 1000).toInt()
        val results = runs.map { run ->
            val spanSeconds = if (run.lastPtsUs > run.firstPtsUs) (run.lastPtsUs - run.firstPtsUs) / 1_000_000.0 else 0.0
            val measuredFps = if (spanSeconds > 0) (run.frames.get() - 1) / spanSeconds else 0.0
            val mbps = run.bytes.get() * 8.0 / (elapsedMs / 1000.0) / 1_000_000.0
            EncoderStressSpec(
                mime = run.request.mime,
                codec = run.spec.name,
                width = run.request.width,
                height = run.request.height,
                fps = run.request.fps,
                tenBit = run.request.tenBit,
                requestedBitrateMbps = run.request.bitrateBps / 1_000_000.0,
                configuredBitrateMbps = run.spec.bitrateBps / 1_000_000.0,
                encodedFrames = run.frames.get(),
                expectedFrames = expected,
                measuredBitrateMbps = mbps,
                measuredFps = measuredFps,
                outputFormat = run.outputFormat,
                error = run.error,
                colorVariant = run.request.variant?.label,
            )
        }
        val worstRatio = results.minOf { it.encodedFrames.toDouble() / expected.coerceAtLeast(1) }
        val status = when {
            results.any { it.error != null } -> TestStatus.FALHOU
            worstRatio >= 0.98 -> TestStatus.OK
            worstRatio >= 0.85 -> TestStatus.LIMITADO
            else -> TestStatus.FALHOU
        }
        val detail = results.joinToString("; ") {
            val bits = if (it.tenBit) "10 bits (${it.colorVariant})" else "8 bits"
            "${it.width}x${it.height} $bits em ${it.codec}: ${it.encodedFrames}/$expected quadros, " +
                "%.1f fps, %.0f Mbps".format(java.util.Locale.ROOT, it.measuredFps, it.measuredBitrateMbps)
        }
        return EncoderStressResult(
            label = label,
            status = status,
            durationMs = durationMs,
            sourceDroppedFrames = sourceDropped,
            encoders = results,
            thermalStatusBefore = thermalBefore,
            thermalStatusAfter = thermalStatus(),
            batteryTempBeforeC = batteryBefore,
            batteryTempAfterC = batteryTempC(),
            detail = detail,
        )
    }

    /** A forma de pedir 10 bits que o aparelho aceitou, para o teste com dois codificadores usar a mesma. */
    var acceptedTenBit: TenBitVariant? = null
        private set

    /**
     * Teste principal: tenta HEVC 10 bits em cada variante e, se nenhuma passar, HEVC 8 bits.
     * Variante recusada falha na hora, sem gastar os 10 segundos.
     */
    fun runSingle(): List<EncoderStressResult> {
        val attempts = ArrayList<EncoderStressResult>()
        for (variant in TenBitVariant.entries) {
            val request = Request(Mime.HEVC, 3840, 2160, 30, 150_000_000, tenBit = true, variant = variant)
            try {
                val result = drive(StressLabels.SINGLE, listOf(request), DURATION_MS).copy(tenBitAttempt = true)
                attempts += result
                if (result.status != TestStatus.FALHOU) {
                    acceptedTenBit = variant
                    return attempts
                }
                break
            } catch (t: Throwable) {
                attempts += EncoderStressResult(
                    "${StressLabels.SINGLE} (10 bits, ${variant.label})",
                    TestStatus.FALHOU,
                    detail = t.describe(),
                    tenBitAttempt = true,
                )
            }
        }
        try {
            attempts += drive(StressLabels.SINGLE, listOf(Request(Mime.HEVC, 3840, 2160, 30, 150_000_000, tenBit = false)), DURATION_MS)
        } catch (t: Throwable) {
            attempts += EncoderStressResult("${StressLabels.SINGLE} (8 bits)", TestStatus.FALHOU, detail = t.describe())
        }
        return attempts
    }

    fun runDual(): EncoderStressResult = try {
        val variant = acceptedTenBit
        drive(
            StressLabels.DUAL,
            listOf(
                Request(Mime.HEVC, 3840, 2160, 30, 100_000_000, variant != null, variant),
                Request(Mime.HEVC, 1920, 1080, 30, 25_000_000, variant != null, variant),
            ),
            DURATION_MS,
        )
    } catch (t: Throwable) {
        EncoderStressResult(StressLabels.DUAL, TestStatus.FALHOU, detail = t.describe())
    }

    private fun thermalStatus(): Int? = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
    }.getOrNull()

    private fun batteryTempC(): Double? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.div(10.0)
    }.getOrNull()

    companion object {
        const val DURATION_MS = 10_000L
        const val ESTIMATE_MS = 12_500L
        const val HARD_TIMEOUT_MS = 30_000L
    }
}
