package com.fgcine.core.encoder

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Junta vídeo e áudio em um MP4. O arquivo começa no primeiro quadro de vídeo: o áudio de antes
 * dele é descartado e todos os tempos são contados a partir dele.
 */
class ClipMuxer(
    file: FileDescriptor,
    rotationDegrees: Int,
    private val hasAudio: Boolean,
    /** Chamado com o carimbo do primeiro quadro: devolve quanto somar aos carimbos do som (ver [VideoClock]). */
    private val audioShiftFor: ((firstVideoPtsUs: Long) -> Long)? = null,
) {
    private class Pending(val data: ByteArray, val info: MediaCodec.BufferInfo, val isVideo: Boolean)

    private val muxer = MediaMuxer(file, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply { setOrientationHint(rotationDegrees) }
    private val lock = Any()
    private val pending = ArrayList<Pending>()
    private var videoTrack = -1
    private var audioTrack = -1
    private var started = false
    private var stopped = false
    private var basePtsUs = -1L
    private var lastVideoPtsUs = -1L

    /** Quanto foi somado aos carimbos do som para ficarem no relógio da imagem. */
    @Volatile var audioShiftUs = 0L
        private set

    /** Onde o som começa e termina no arquivo, contado do primeiro quadro; -1 sem som gravado. */
    @Volatile var firstAudioPtsUs = -1L
        private set
    @Volatile var lastAudioPtsUs = -1L
        private set

    @Volatile var videoFormat: MediaFormat? = null
        private set
    @Volatile var audioFormat: MediaFormat? = null
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var videoBytes = 0L
        private set
    @Volatile var videoSamples = 0
        private set
    @Volatile var audioSamples = 0
        private set

    /** Carimbo do primeiro quadro de vídeo, que vira o zero do arquivo; -1 antes de ele chegar. */
    val firstVideoPtsUs: Long get() = synchronized(lock) { basePtsUs }

    /** Duração do vídeo já gravado. */
    val videoDurationUs: Long get() = if (lastVideoPtsUs >= 0) lastVideoPtsUs else 0

    fun addVideoFormat(format: MediaFormat) = synchronized(lock) {
        videoFormat = format
        videoTrack = muxer.addTrack(format)
        maybeStart()
    }

    fun addAudioFormat(format: MediaFormat) = synchronized(lock) {
        audioFormat = format
        audioTrack = muxer.addTrack(format)
        maybeStart()
    }

    private fun maybeStart() {
        if (started || videoTrack < 0 || (hasAudio && audioTrack < 0)) return
        muxer.start()
        started = true
        // Vídeo primeiro: é ele que define o começo do arquivo.
        pending.filter { it.isVideo }.forEach { flush(it) }
        pending.filterNot { it.isVideo }.forEach { flush(it) }
        pending.clear()
    }

    private fun flush(sample: Pending) {
        write(ByteBuffer.wrap(sample.data), sample.info, sample.isVideo)
    }

    fun writeVideo(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = accept(buffer, info, isVideo = true)

    fun writeAudio(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = accept(buffer, info, isVideo = false)

    private fun accept(buffer: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) = synchronized(lock) {
        if (stopped || info.size <= 0 || info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return@synchronized
        if (!started) {
            // Fila cheia: sai o som mais antigo, que é de antes do primeiro quadro e não entraria no arquivo.
            // O som mais novo fica: é ele que acompanha os primeiros quadros.
            if (pending.size >= MAX_PENDING) {
                val oldest = pending.indexOfFirst { !it.isVideo }
                if (oldest < 0) return@synchronized
                pending.removeAt(oldest)
            }
            val copy = ByteArray(info.size)
            buffer.position(info.offset)
            buffer.get(copy)
            val saved = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            pending += Pending(copy, saved, isVideo)
            return@synchronized
        }
        write(buffer, info, isVideo)
    }

    private fun write(buffer: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) {
        if (isVideo && basePtsUs < 0) {
            basePtsUs = info.presentationTimeUs
            audioShiftUs = runCatching { audioShiftFor?.invoke(basePtsUs) ?: 0L }.getOrDefault(0L)
        }
        val stamp = if (isVideo) info.presentationTimeUs else info.presentationTimeUs + audioShiftUs
        if (basePtsUs < 0 || stamp < basePtsUs) return
        val pts = stamp - basePtsUs
        val rebased = MediaCodec.BufferInfo().apply { set(info.offset, info.size, pts, info.flags) }
        try {
            muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, buffer, rebased)
            if (isVideo) {
                videoBytes += info.size
                videoSamples++
                lastVideoPtsUs = pts
            } else {
                audioSamples++
                if (firstAudioPtsUs < 0) firstAudioPtsUs = pts
                lastAudioPtsUs = pts
            }
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** @return true se o arquivo fechou direito e tem quadros. */
    fun stop(): Boolean = synchronized(lock) {
        if (stopped) return@synchronized false
        stopped = true
        val closedOk = if (started) {
            runCatching { muxer.stop() }.onFailure { error = "${it.javaClass.simpleName}: ${it.message}" }.isSuccess
        } else {
            false
        }
        runCatching { muxer.release() }
        closedOk && videoSamples > 0
    }

    private companion object {
        const val MAX_PENDING = 256
    }
}
