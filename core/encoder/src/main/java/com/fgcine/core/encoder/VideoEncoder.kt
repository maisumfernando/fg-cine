package com.fgcine.core.encoder

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * @param fps os quadros por segundo que entram no arquivo.
 * @param inputFps os que chegam na superfície, se forem mais: a sobra é descartada antes de codificar.
 */
data class VideoEncoderConfig(
    val mime: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
    val gopSeconds: Double,
    val cbr: Boolean = false,
    val inputFps: Int = fps,
)

/**
 * Codificador de vídeo com entrada por superfície: quem escreve nela é a GPU ou a própria câmera.
 * @param persistentInput uma superfície que já está na sessão da câmera; sem ela, o codificador cria a dele.
 * @param onFrameEncoded carimbo em nanossegundos de cada quadro que sai. É como se mede o caminho direto.
 */
class VideoEncoder(
    private val config: VideoEncoderConfig,
    private val muxer: ClipMuxer,
    private val persistentInput: Surface? = null,
    private val onFrameEncoded: ((Long) -> Unit)? = null,
) {
    private val thread = HandlerThread("fg-encoder-video").apply { start() }
    private val handler = Handler(thread.looper)
    private val finished = CountDownLatch(1)
    @Volatile private var delivered = 0
    private var codec: MediaCodec? = null

    lateinit var inputSurface: Surface
        private set

    /** Taxa que o codificador aceitou de fato, depois do limite dele. */
    var bitrateBps = config.bitrateBps
        private set
    var codecName = ""
        private set

    /** Falso se o codificador recusou as marcas de cor: aí só o contêiner as leva. */
    var colorTagged = true
        private set

    @Volatile var error: String? = null
        private set

    fun start() {
        val created = MediaCodec.createEncoderByType(config.mime)
        codec = created
        codecName = created.name
        bitrateBps = created.codecInfo.getCapabilitiesForType(config.mime).videoCapabilities?.bitrateRange?.clamp(config.bitrateBps) ?: config.bitrateBps
        var failure: Throwable? = null
        // Do pedido mais completo ao mais simples: há aparelhos que recusam uma chave só na hora de iniciar.
        for (detail in Detail.entries) {
            try {
                created.setCallback(callback, handler)
                created.configure(format(config, bitrateBps, detail, created), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = if (persistentInput != null) persistentInput.also { created.setInputSurface(it) } else created.createInputSurface()
                created.start()
                colorTagged = detail != Detail.BASIC
                return
            } catch (t: Throwable) {
                failure = t
                if (persistentInput == null && ::inputSurface.isInitialized) runCatching { inputSurface.release() }
                runCatching { created.reset() }
            }
        }
        throw IllegalStateException("O codificador não iniciou: ${failure?.message}", failure)
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            runCatching { muxer.addVideoFormat(format) }.onFailure { error = "${it.javaClass.simpleName}: ${it.message}" }
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            delivered++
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

    /** O próximo quadro sai inteiro: é o que se pede ao voltar de uma pausa. */
    fun requestSyncFrame() {
        runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    /** Pede o fim e espera os quadros a caminho saírem. Enquanto eles saem, vale esperar: desistir cortaria o fim do vídeo. */
    fun finish() {
        if (runCatching { codec?.signalEndOfInputStream() }.isFailure) return
        var before: Int
        var waits = 0
        do {
            before = delivered
            if (finished.await(FINISH_STALL_S, TimeUnit.SECONDS)) return
        } while (delivered != before && ++waits < FINISH_WAITS)
    }

    fun release() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        if (persistentInput == null && ::inputSurface.isInitialized) runCatching { inputSurface.release() }
        thread.quitSafely()
    }

    /** Quanto se pede ao codificador: perfil e cor, só cor, ou o mínimo. */
    private enum class Detail { FULL, COLOR, BASIC }

    companion object {
        /** Quanto esperar sem que saia nenhum quadro, e quantas vezes recomeçar essa espera. */
        private const val FINISH_STALL_S = 4L
        private const val FINISH_WAITS = 5
        private const val KEY_MAX_FPS_TO_ENCODER = "max-fps-to-encoder"

        private fun format(config: VideoEncoderConfig, bitrateBps: Int, detail: Detail, codec: MediaCodec): MediaFormat =
            MediaFormat.createVideoFormat(config.mime, config.width, config.height).apply {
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
                if (config.inputFps > config.fps) setFloat(KEY_MAX_FPS_TO_ENCODER, config.fps.toFloat())
                if (detail == Detail.BASIC) return@apply
                // Sem isto, o codificador do Pura 80 Pro marca o 4K como BT.2020 e a cor abre errada no PC.
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                if (detail != Detail.FULL) return@apply
                // Quadros que dependem do futuro não servem para um arquivo gravado em pedaços.
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                highProfile(config, codec)?.let { (profile, level) ->
                    setInteger(MediaFormat.KEY_PROFILE, profile)
                    setInteger(MediaFormat.KEY_LEVEL, level)
                }
            }

        /** O perfil High do H.264 guarda mais detalhe na mesma taxa. Só se o codificador o anuncia. */
        private fun highProfile(config: VideoEncoderConfig, codec: MediaCodec): Pair<Int, Int>? {
            if (config.mime != MediaFormat.MIMETYPE_VIDEO_AVC) return null
            val levels = codec.codecInfo.getCapabilitiesForType(config.mime).profileLevels.orEmpty()
            return levels.filter { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh }.maxByOrNull { it.level }?.let { it.profile to it.level }
        }

        /**
         * Uma superfície que a câmera pode ter na sessão desde o visor, antes de a gravação existir: começar a gravar
         * deixa de reabrir a câmera. Ela só ganha tamanho depois de passar por um codificador, e é isso que se faz aqui.
         * @return nulo se o aparelho não aceita.
         */
        fun createPersistentInput(config: VideoEncoderConfig): Surface? {
            val surface = runCatching { MediaCodec.createPersistentInputSurface() }.getOrNull() ?: return null
            val primed = runCatching {
                val codec = MediaCodec.createEncoderByType(config.mime)
                try {
                    codec.configure(format(config, config.bitrateBps, Detail.BASIC, codec), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    codec.setInputSurface(surface)
                } finally {
                    codec.release()
                }
            }.isSuccess
            if (!primed) {
                runCatching { surface.release() }
                return null
            }
            return surface
        }
    }
}
