package com.fgcine.core.audio

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import kotlin.math.abs

/**
 * A captura única de microfone da seção 14: hoje alimenta o AAC; depois, também o WAV e o
 * reconhecimento de fala do teleprompter. Vários gravadores no mesmo microfone não funcionam.
 */
class AudioCapture(private val sensorClockIsBootTime: Boolean, private val shaper: SoundShaper? = null) {
    fun interface Sink {
        fun onPcm(samples: ShortArray, count: Int, ptsUs: Long)
    }

    @Volatile private var record: AudioRecord? = null
    private var worker: Thread? = null
    @Volatile private var route: MicRoute? = null
    @Volatile private var running = false

    @Volatile var peakLeft = 0f
        private set
    @Volatile var peakRight = 0f
        private set
    @Volatile var error: String? = null
        private set

    /** O microfone por onde o som está entrando de fato, segundo o sistema. */
    val routedDevice: AudioDeviceInfo? get() = runCatching { record?.routedDevice }.getOrNull()

    /** @param route sem ela, o sistema escolhe o microfone. */
    fun start(route: MicRoute?, sink: Sink) {
        this.route = route
        val created = open(route)
        record = created
        running = true
        created.startRecording()
        worker = Thread({ readLoop(sink) }, "fg-audio").apply { start() }
    }

    /** Troca de microfone sem parar a gravação. */
    fun switchTo(next: MicRoute) {
        route = next
        runCatching { record?.setPreferredDevice(next.device) }
    }

    @SuppressLint("MissingPermission")
    private fun open(route: MicRoute?): AudioRecord {
        val channelMask = AudioFormat.CHANNEL_IN_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelMask, encoding)
        check(minBuffer > 0) { "O microfone recusou 48 kHz estéreo (código $minBuffer)." }
        val created = AudioRecord.Builder()
            .setAudioSource(route?.audioSource ?: MediaRecorder.AudioSource.CAMCORDER)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setChannelMask(channelMask).setEncoding(encoding).build())
            .setBufferSizeInBytes(maxOf(minBuffer * 4, BLOCK_FRAMES * CHANNELS * 2 * 8))
            .build()
        check(created.state == AudioRecord.STATE_INITIALIZED) { "O microfone não abriu." }
        route?.device?.let { created.setPreferredDevice(it) }
        return created
    }

    /** Se o microfone sumir (cabo puxado, por exemplo), a captura reabre e a gravação segue. */
    private fun reopen(): AudioRecord? {
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        return runCatching { open(route).also { it.startRecording() } }.getOrNull()?.also { record = it }
    }

    private fun readLoop(sink: Sink) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var source = checkNotNull(record)
        val clock = AudioClock(SAMPLE_RATE)
        val buffer = ShortArray(BLOCK_FRAMES * CHANNELS)
        val stamp = AudioTimestamp()
        val timebase = if (sensorClockIsBootTime) AudioTimestamp.TIMEBASE_BOOTTIME else AudioTimestamp.TIMEBASE_MONOTONIC
        var framesRead = 0L
        try {
            while (running) {
                val read = source.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) {
                    if (read < 0 && running) {
                        val reopened = reopen()
                        if (reopened == null) {
                            error = "O microfone parou de responder (erro $read). A imagem continua gravando."
                            return
                        }
                        source = reopened
                        framesRead = 0
                    }
                    continue
                }
                val frames = read / CHANNELS
                val hasStamp = source.getTimestamp(stamp, timebase) == AudioRecord.SUCCESS
                val now = if (sensorClockIsBootTime) SystemClock.elapsedRealtimeNanos() else System.nanoTime()
                val pts = clock.ptsUs(
                    if (hasStamp) stamp.nanoTime else null,
                    if (hasStamp) stamp.framePosition else null,
                    framesRead,
                    frames,
                    now,
                )
                framesRead += frames
                shaper?.apply(buffer, read)
                updateLevels(buffer, read)
                sink.onPcm(buffer, read, pts)
            }
        } catch (t: Throwable) {
            error = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun updateLevels(samples: ShortArray, count: Int) {
        var left = 0
        var right = 0
        var i = 0
        while (i + 1 < count) {
            left = maxOf(left, abs(samples[i].toInt()))
            right = maxOf(right, abs(samples[i + 1].toInt()))
            i += 2
        }
        peakLeft = left / 32768f
        peakRight = right / 32768f
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        runCatching { worker?.join(STOP_TIMEOUT_MS) }
        runCatching { record?.release() }
        record = null
        worker = null
        peakLeft = 0f
        peakRight = 0f
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
        const val BLOCK_FRAMES = 1_024
        private const val STOP_TIMEOUT_MS = 1_500L
    }
}
