package com.fgcine.core.encoder

import android.media.MediaCodec
import android.media.MediaFormat
import com.fgcine.core.encoder.mp4.Mp4Writer
import com.fgcine.core.encoder.mp4.TrackConfig
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Junta vídeo e áudio em um MP4 que não se perde (ver [Mp4Writer]). O arquivo começa no primeiro quadro de vídeo:
 * o áudio de antes dele é descartado e todos os tempos são contados a partir dele. As pausas saem do tempo.
 * @param speed quantas vezes mais lento o vídeo toca: 4 para 120 quadros por segundo vistos a 30.
 */
class ClipMuxer(
    file: FileDescriptor,
    private val width: Int,
    private val height: Int,
    private val rotationDegrees: Int,
    private val fps: Int,
    private val hasAudio: Boolean,
    private val speed: Double = 1.0,
    /** Chamado com o carimbo do primeiro quadro: devolve quanto somar aos carimbos do som (ver [VideoClock]). */
    private val audioShiftFor: ((firstVideoPtsUs: Long) -> Long)? = null,
) {
    private class Pending(val data: ByteArray, val ptsUs: Long, val sync: Boolean, val isVideo: Boolean)

    private val output = FileOutputStream(file)
    private val writer = Mp4Writer(output.channel)
    private val timeline = ClipTimeline(fps)
    private val lock = Any()
    private val pending = ArrayList<Pending>()
    private val heldAudio = ArrayDeque<Pending>()
    private var videoTrack = -1
    private var audioTrack = -1
    private var videoConfig: TrackConfig? = null
    private var audioConfig: TrackConfig? = null
    private var hevc = false
    private var started = false
    private var stopped = false
    private var nextAudioTicks = -1L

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
    @Volatile private var ownError: String? = null
    val error: String? get() = ownError ?: writer.error?.let { "O armazenamento parou de responder ($it)." }
    @Volatile var videoBytes = 0L
        private set
    @Volatile var videoSamples = 0
        private set
    @Volatile var audioSamples = 0
        private set

    /** O maior acúmulo na memória esperando o disco. */
    val peakPendingBytes: Long get() = writer.peakPendingBytes

    /** Carimbo do primeiro quadro de vídeo, que vira o zero do arquivo; -1 antes de ele chegar. */
    val firstVideoPtsUs: Long get() = synchronized(lock) { timeline.baseUs }

    /** Duração do vídeo já gravado, sem as pausas e sem a câmera lenta. */
    val videoDurationUs: Long get() = synchronized(lock) { timeline.durationUs }

    /** Tempo somado das pausas, no relógio da câmera. */
    val pausedUs: Long get() = synchronized(lock) { timeline.pausedUs }

    fun addVideoFormat(format: MediaFormat) = synchronized(lock) {
        videoFormat = format
        val mime = format.getString(MediaFormat.KEY_MIME) ?: TrackConfig.MIME_HEVC
        hevc = mime == TrackConfig.MIME_HEVC
        val sets = listOf("csd-0", "csd-1", "csd-2").mapNotNull { format.getByteBuffer(it) }.fold(ByteArray(0)) { all, part -> all + bytes(part) }
        videoConfig = TrackConfig.video(mime, width, height, rotationDegrees, sets)
        maybeStart()
    }

    fun addAudioFormat(format: MediaFormat) = synchronized(lock) {
        val specific = checkNotNull(format.getByteBuffer("csd-0")) { "O codificador de som não informou o cabeçalho." }
        val bitrate = if (format.containsKey(MediaFormat.KEY_BIT_RATE)) format.getInteger(MediaFormat.KEY_BIT_RATE) else 256_000
        audioConfig = TrackConfig.audio(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), bitrate, bytes(specific))
        maybeStart()
    }

    private fun bytes(buffer: ByteBuffer): ByteArray = buffer.duplicate().let { copy ->
        copy.rewind()
        ByteArray(copy.remaining()).also { copy.get(it) }
    }

    private fun maybeStart() {
        val video = videoConfig ?: return
        if (started || (hasAudio && audioConfig == null)) return
        videoTrack = writer.addTrack(video, nominalFrameTicks = (TrackConfig.VIDEO_TIMESCALE * speed / fps).toInt())
        audioConfig?.let { audioTrack = writer.addTrack(it, nominalFrameTicks = AAC_FRAME) }
        writer.start()
        started = true
        // Vídeo primeiro: é ele que define o começo do arquivo.
        pending.filter { it.isVideo }.forEach { deliver(it) }
        pending.filterNot { it.isVideo }.forEach { deliver(it) }
        pending.clear()
    }

    /** A partir daqui a imagem para: o tempo até ela voltar sai do arquivo, no vídeo e no som. */
    fun pause() = synchronized(lock) { timeline.pause() }

    fun resume() = synchronized(lock) { timeline.resume() }

    fun writeVideo(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = accept(buffer, info, isVideo = true)

    fun writeAudio(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = accept(buffer, info, isVideo = false)

    private fun accept(buffer: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) = synchronized(lock) {
        if (stopped || info.size <= 0 || info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return@synchronized
        val sync = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        try {
            if (started && isVideo) {
                video(buffer, info.offset, info.size, info.presentationTimeUs, sync)
                return@synchronized
            }
            val copy = ByteArray(info.size)
            buffer.position(info.offset)
            buffer.get(copy)
            val sample = Pending(copy, info.presentationTimeUs, sync, isVideo)
            if (started) {
                deliver(sample)
                return@synchronized
            }
            // Fila cheia: sai o som mais antigo, que é de antes do primeiro quadro e não entraria no arquivo.
            // O som mais novo fica: é ele que acompanha os primeiros quadros.
            if (pending.size >= MAX_PENDING) {
                val oldest = pending.indexOfFirst { !it.isVideo }
                if (oldest < 0) return@synchronized
                pending.removeAt(oldest)
            }
            pending += sample
        } catch (t: Throwable) {
            ownError = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun deliver(sample: Pending) {
        if (sample.isVideo) video(ByteBuffer.wrap(sample.data), 0, sample.data.size, sample.ptsUs, sample.sync) else audio(sample)
    }

    private fun video(buffer: ByteBuffer, offset: Int, size: Int, ptsUs: Long, sync: Boolean) {
        if (timeline.baseUs < 0) audioShiftUs = runCatching { audioShiftFor?.invoke(ptsUs) ?: 0L }.getOrDefault(0L)
        val resumed = timeline.waiting
        val at = timeline.video(ptsUs)
        writer.writeVideo(videoTrack, buffer, offset, size, (at * speed * TrackConfig.VIDEO_TIMESCALE / 1_000_000).toLong(), sync, hevc)
        videoBytes += size
        videoSamples++
        // A imagem voltou da pausa: agora se sabe onde o som guardado se encaixa.
        if (resumed && !timeline.waiting) {
            while (heldAudio.isNotEmpty()) audio(heldAudio.removeFirst())
        }
    }

    private fun audio(sample: Pending) {
        if (audioTrack < 0) return
        val stamp = sample.ptsUs + audioShiftUs
        when (val at = timeline.audio(stamp)) {
            ClipTimeline.DROP -> return
            ClipTimeline.HOLD -> {
                heldAudio.addLast(sample)
                if (heldAudio.size > MAX_HELD) heldAudio.removeFirst()
            }
            else -> writeAudioAt(sample, at)
        }
    }

    /**
     * O som é contínuo: cada bloco começa onde o anterior acaba. O carimbo do microfone só corrige a diferença
     * entre os dois relógios, aos poucos; um buraco de verdade é respeitado.
     */
    private fun writeAudioAt(sample: Pending, atUs: Long) {
        val rate = audioConfig?.timescale ?: return
        val measured = atUs * rate / 1_000_000
        val ticks = if (nextAudioTicks < 0) {
            measured
        } else {
            val drift = measured - nextAudioTicks
            when {
                drift > AAC_FRAME * 2 -> measured
                drift < -AAC_FRAME * 2 -> return
                else -> nextAudioTicks + drift / DRIFT_SHARE
            }
        }
        writer.writeAudio(audioTrack, ByteBuffer.wrap(sample.data), 0, sample.data.size, ticks)
        nextAudioTicks = ticks + AAC_FRAME
        audioSamples++
        if (firstAudioPtsUs < 0) firstAudioPtsUs = atUs
        lastAudioPtsUs = atUs
    }

    /** @return verdadeiro se o arquivo fechou direito e tem quadros. */
    fun stop(): Boolean {
        synchronized(lock) {
            if (stopped) return false
            stopped = true
        }
        val ok = started && writer.finish()
        runCatching { output.channel.force(true) }
        return ok && videoSamples > 0
    }

    private companion object {
        const val MAX_PENDING = 256
        const val MAX_HELD = 400
        const val AAC_FRAME = 1_024
        const val DRIFT_SHARE = 32
    }
}
