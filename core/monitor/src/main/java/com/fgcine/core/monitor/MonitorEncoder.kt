package com.fgcine.core.monitor

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.util.concurrent.atomic.AtomicInteger

/**
 * O codificador da imagem para a TV: H.264, que toda TV decodifica em hardware, sem quadros que dependam do futuro. Não tem
 * nada a ver com o codificador da gravação: nem o arquivo passa por aqui, nem este espera por ele.
 * @param onSetup os cabeçalhos do vídeo, antes do primeiro quadro.
 * @param onFrame cada quadro pronto, já no formato que viaja no fio, e se ele é inteiro.
 */
class MonitorEncoder(val plan: MonitorPlan, private val onSetup: (ByteArray) -> Unit, private val onFrame: (ByteArray, Boolean) -> Unit, private val onError: (String) -> Unit) {
    private val thread = HandlerThread("fg-tv-video").apply { start() }
    private val codec = MediaCodec.createEncoderByType(MIME)
    private val inside = AtomicInteger()
    @Volatile private var lastOut = 0L

    /** A maior e a atual taxa de bits: numa rede ruim ela desce, e volta aos poucos. */
    private val best = clamp(plan.bitrateBps)
    private var bitrate = best

    val surface: Surface

    init {
        var failure: Throwable? = null
        var input: Surface? = null
        for (detail in listOf(2, 1, 0)) {
            try {
                codec.setCallback(callback(), Handler(thread.looper))
                codec.configure(format(detail), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                input = codec.createInputSurface()
                codec.start()
                break
            } catch (t: Throwable) {
                failure = t
                input?.release()
                input = null
                runCatching { codec.reset() }
            }
        }
        if (input == null) {
            codec.release()
            thread.quitSafely()
            throw IllegalStateException("O codificador da TV não iniciou: ${failure?.message}", failure)
        }
        surface = input
    }

    private fun callback() = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            val headers = listOf("csd-0", "csd-1").mapNotNull { format.getByteBuffer(it) }.map { buffer -> ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) } }.fold(ByteArray(0)) { all, one -> all + one }
            onSetup(LowDelaySps.apply(headers))
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            runCatching {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    lastOut = SystemClock.elapsedRealtime()
                    inside.updateAndGet { (it - 1).coerceAtLeast(0) }
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    c.getOutputBuffer(index)?.let { onFrame(Parcel.frame(key, info.presentationTimeUs, it), key) }
                }
                c.releaseOutputBuffer(index, false)
            }
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) = onError(e.message ?: "erro ${e.errorCode}")
    }

    /**
     * Pergunta se cabe mais um quadro e, se couber, conta com ele. É o que impede a GPU de esperar por este codificador: com
     * três quadros dentro, o próximo é pulado.
     */
    fun accepts(): Boolean {
        if (inside.get() >= MAX_INSIDE) {
            // Um codificador que descarta quadros por conta própria deixaria a conta presa para sempre.
            if (SystemClock.elapsedRealtime() - lastOut < STUCK_MS) return false
            inside.set(0)
            lastOut = SystemClock.elapsedRealtime()
        }
        inside.incrementAndGet()
        return true
    }

    fun requestKey() = parameter(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)

    /** A rede não deu conta: menos bits. */
    fun ease() = setBitrate((bitrate * 0.65).toInt())

    /** A rede folgou: mais bits, até o melhor. */
    fun improve() {
        if (bitrate < best) setBitrate((bitrate * 1.2).toInt())
    }

    private fun setBitrate(wanted: Int) {
        bitrate = wanted.coerceIn(MIN_BITRATE.coerceAtMost(best), best)
        parameter(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate)
    }

    private fun parameter(key: String, value: Int) {
        runCatching { codec.setParameters(Bundle().apply { putInt(key, value) }) }
    }

    fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { surface.release() }
        thread.quitSafely()
    }

    private fun clamp(wanted: Int): Int = codec.codecInfo.getCapabilitiesForType(MIME).videoCapabilities?.bitrateRange?.clamp(wanted) ?: wanted

    /** @param detail 2 pede tudo; 1 deixa de fora o que alguns aparelhos recusam; 0 é o mínimo. */
    private fun format(detail: Int): MediaFormat = MediaFormat.createVideoFormat(MIME, plan.width, plan.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, best)
        setInteger(MediaFormat.KEY_FRAME_RATE, plan.fps)
        // Um quadro inteiro a cada quatro segundos; quando a TV entra ou a rede engasga, ele é pedido na hora.
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 4)
        if (detail == 0) return@apply
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        if (detail == 1) return@apply
        // A gravação vem antes: se os dois disputarem o codificador, quem cede é este.
        setInteger(MediaFormat.KEY_PRIORITY, 1)
        setInteger(MediaFormat.KEY_LATENCY, 1)
        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
    }

    companion object {
        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val MAX_INSIDE = 3
        private const val STUCK_MS = 500L
        private const val MIN_BITRATE = 1_800_000

        /** O que o codificador aceita. Lido uma vez só: abrir um codificador bem no começo de uma gravação atrapalharia o dela. */
        private val limits: MediaCodecInfo.VideoCapabilities? by lazy {
            runCatching {
                val codec = MediaCodec.createEncoderByType(MIME)
                try { codec.codecInfo.getCapabilitiesForType(MIME).videoCapabilities } finally { codec.release() }
            }.getOrNull()
        }

        /** O mesmo plano num tamanho que o codificador deste aparelho aceita: há os que só trabalham com múltiplos de 16. */
        fun fit(make: (step: Int) -> MonitorPlan): MonitorPlan {
            val video = limits
            return listOf(2, 8, 16).map(make).firstOrNull { video == null || video.isSizeSupported(it.width, it.height) } ?: make(16)
        }
    }
}
