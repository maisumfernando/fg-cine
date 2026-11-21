package com.fgcine.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Converte o som do vídeo (48 kHz estéreo) para o do reconhecedor (16 kHz mono) numa cópia: o áudio do
 * vídeo não muda (seção 17.4). Um filtro passa-baixa antes de descartar amostras evita o som "metálico"
 * que a conversão simples causa.
 */
class SpeechDownsampler {
    private val taps = lowPass(TAPS, CUTOFF)
    private val history = FloatArray(TAPS)
    private var phase = 0

    /** @return quantas amostras de 16 kHz foram escritas em [out]. */
    fun process(stereo: ShortArray, count: Int, out: ShortArray): Int {
        var written = 0
        var i = 0
        while (i + 1 < count) {
            val mono = (stereo[i].toFloat() + stereo[i + 1].toFloat()) * 0.5f
            System.arraycopy(history, 1, history, 0, TAPS - 1)
            history[TAPS - 1] = mono
            phase++
            if (phase == FACTOR) {
                phase = 0
                var acc = 0f
                for (k in 0 until TAPS) acc += history[k] * taps[k]
                if (written < out.size) out[written++] = acc.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            i += 2
        }
        return written
    }

    companion object {
        const val FACTOR = 3
        private const val TAPS = 31
        private const val CUTOFF = 7_200f / 48_000f

        /** Filtro passa-baixa de seno cardinal com janela de Hamming. */
        fun lowPass(n: Int, cutoff: Float): FloatArray {
            val m = n - 1
            val taps = FloatArray(n) { k ->
                val x = k - m / 2f
                val sinc = if (x == 0f) 2f * cutoff else (sin(2.0 * PI * cutoff * x) / (PI * x)).toFloat()
                val window = (0.54 - 0.46 * cos(2.0 * PI * k / m)).toFloat()
                sinc * window
            }
            val sum = taps.sum()
            for (k in taps.indices) taps[k] /= sum
            return taps
        }
    }
}

/**
 * Detector de fala por energia, com um piso de ruído que se adapta ao ambiente. Diz quando a pessoa está
 * falando e quando parou: é isso que para e retoma a rolagem (seção 17.3, item 3).
 * @param sensitivity quanto acima do ruído precisa estar para contar como fala, em dB.
 */
class VoiceActivity(private val sampleRate: Int = 16_000, var sensitivity: Float = 9f) {
    private val frame = sampleRate / 50
    private val buffer = FloatArray(frame)
    private var filled = 0
    private var noiseDb = -60f
    private var loudFrames = 0
    private var quietMs = 0

    /** Está falando agora (com a folga de [HANGOVER_MS] depois da última sílaba). */
    @Volatile var speaking = false
        private set

    /** Milissegundos de silêncio desde a última fala. */
    @Volatile var silenceMs = 0
        private set

    @Volatile var levelDb = -90f
        private set

    fun feed(samples: ShortArray, count: Int) {
        for (i in 0 until count) {
            buffer[filled++] = samples[i] / 32768f
            if (filled == frame) {
                onFrame()
                filled = 0
            }
        }
    }

    private fun onFrame() {
        var sum = 0.0
        for (v in buffer) sum += (v * v).toDouble()
        val rms = sqrt(sum / frame)
        val db = (20 * log10(rms.coerceAtLeast(1e-6))).toFloat()
        levelDb = db
        val frameMs = 1000 * frame / sampleRate
        val loud = db > noiseDb + sensitivity && db > ABSOLUTE_FLOOR_DB
        if (loud) {
            loudFrames++
            quietMs = 0
            if (loudFrames >= ATTACK_FRAMES) speaking = true
        } else {
            loudFrames = 0
            quietMs += frameMs
            if (quietMs >= HANGOVER_MS) speaking = false
            // O piso desce rápido (ambiente ficou quieto) e sobe devagar (para não confundir fala com ruído).
            noiseDb = if (db < noiseDb) noiseDb + (db - noiseDb) * 0.3f else noiseDb + (db - noiseDb) * 0.02f
        }
        silenceMs = if (speaking) 0 else quietMs
    }

    private companion object {
        const val ATTACK_FRAMES = 2
        const val HANGOVER_MS = 240
        const val ABSOLUTE_FLOOR_DB = -55f
    }
}
