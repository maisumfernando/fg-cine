package com.fgcine.core.encoder

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat

/** AAC a 48 kHz. Recebe o PCM na thread de captura e entrega ao muxer sem bloquear. */
class AudioEncoder(
    sampleRate: Int,
    channels: Int,
    bitrateBps: Int,
    private val muxer: ClipMuxer,
) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private val microsPerFrame = 1_000_000.0 / sampleRate
    private val bytesPerFrame = channels * 2
    private var ended = false

    @Volatile var droppedBlocks = 0
        private set
    @Volatile var error: String? = null
        private set

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_BYTES)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    fun encode(samples: ShortArray, count: Int, ptsUs: Long) {
        try {
            var offset = 0
            var pts = ptsUs
            // O bloco pode ser maior do que a entrada do codificador: divide sem perder o tempo.
            while (offset < count) {
                val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (index < 0) {
                    droppedBlocks++
                    break
                }
                val input = checkNotNull(codec.getInputBuffer(index))
                input.clear()
                val fit = minOf((count - offset), input.remaining() / 2)
                input.asShortBuffer().put(samples, offset, fit)
                val bytes = fit * 2
                codec.queueInputBuffer(index, 0, bytes, pts, 0)
                offset += fit
                pts += ((bytes / bytesPerFrame) * microsPerFrame).toLong()
                drain(0)
            }
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun drain(timeoutUs: Long) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, timeoutUs)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> muxer.addAudioFormat(codec.outputFormat)
                index >= 0 -> {
                    codec.getOutputBuffer(index)?.let { muxer.writeAudio(it, info) }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        ended = true
                        return
                    }
                }
            }
        }
    }

    /** Fecha o áudio e espera o último bloco sair. */
    fun finish() {
        runCatching {
            val index = codec.dequeueInputBuffer(FINISH_TIMEOUT_US)
            if (index >= 0) codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            val deadline = System.nanoTime() + FINISH_DEADLINE_NS
            while (!ended && System.nanoTime() < deadline) drain(DRAIN_TIMEOUT_US)
        }
    }

    fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    private companion object {
        const val MAX_INPUT_BYTES = 32_768
        const val INPUT_TIMEOUT_US = 10_000L
        const val DRAIN_TIMEOUT_US = 10_000L
        const val FINISH_TIMEOUT_US = 200_000L
        const val FINISH_DEADLINE_NS = 1_000_000_000L
    }
}
