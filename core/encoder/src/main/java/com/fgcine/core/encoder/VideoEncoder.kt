package com.fgcine.core.encoder

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class VideoEncoderConfig(
    val mime: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
    val gopSeconds: Double,
    val cbr: Boolean = false,
)

/**
 * Codificador de vídeo com entrada por superfície: quem escreve nela é a GPU ou a própria câmera.
 * @param onFrameEncoded carimbo em nanossegundos de cada quadro que sai. É como se mede o caminho direto.
 */
class VideoEncoder(
    private val config: VideoEncoderConfig,
    private val muxer: ClipMuxer,
    private val onFrameEncoded: ((Long) -> Unit)? = null,
) {
    private val thread = HandlerThread("fg-encoder-video").apply { start() }
    private val handler = Handler(thread.looper)
    private val finished = CountDownLatch(1)
    private lateinit var codec: MediaCodec

    lateinit var inputSurface: Surface
        private set

    /** Taxa que o codificador aceitou de fato, depois do limite dele. */
    var bitrateBps = config.bitrateBps
        private set
    var codecName = ""
        private set

    /** Falso se o codificador recusou as marcas de cor: aí o arquivo fica sem elas. */
    var colorTagged = true
        private set

    @Volatile var error: String? = null
        private set

    fun start() {
        codec = MediaCodec.createEncoderByType(config.mime)
        codecName = codec.name
        val range = codec.codecInfo.getCapabilitiesForType(config.mime).videoCapabilities?.bitrateRange
        bitrateBps = range?.clamp(config.bitrateBps) ?: config.bitrateBps
        try {
            begin(withColor = true)
        } catch (_: Exception) {
            // O aparelho pode recusar só na hora de iniciar: sem as marcas, o vídeo ainda grava.
            if (::inputSurface.isInitialized) runCatching { inputSurface.release() }
            codec.reset()
            begin(withColor = false)
            colorTagged = false
        }
    }

    private fun begin(withColor: Boolean) {
        codec.setCallback(callback, handler)
        configure(withColor)
        inputSurface = codec.createInputSurface()
        codec.start()
    }

    private fun configure(withColor: Boolean) {
        val format = MediaFormat.createVideoFormat(config.mime, config.width, config.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
            setInteger(MediaFormat.KEY_OPERATING_RATE, config.fps)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, config.gopSeconds.toFloat())
            setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                if (config.cbr) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
            )
            if (withColor) {
                // Sem isto, o codificador do Pura 80 Pro marca o 4K como BT.2020 e a cor abre errada no PC.
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            runCatching { muxer.addVideoFormat(format) }.onFailure { error = "${it.javaClass.simpleName}: ${it.message}" }
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            runCatching {
                c.getOutputBuffer(index)?.let { muxer.writeVideo(it, info) }
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) onFrameEncoded?.invoke(info.presentationTimeUs * 1_000)
                c.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished.countDown()
            }.onFailure { error = "${it.javaClass.simpleName}: ${it.message}" }
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            error = "CodecException: ${e.message}"
            finished.countDown()
        }
    }

    /** Pede o fim e espera os quadros a caminho saírem. */
    fun finish() {
        runCatching { codec.signalEndOfInputStream() }
        finished.await(FINISH_TIMEOUT_S, TimeUnit.SECONDS)
    }

    fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        if (::inputSurface.isInitialized) runCatching { inputSurface.release() }
        thread.quitSafely()
    }

    private companion object {
        const val FINISH_TIMEOUT_S = 4L
    }
}
