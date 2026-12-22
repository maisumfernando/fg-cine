package com.fgcine.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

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
 *
 * O piso é o momento mais quieto dos últimos segundos. Até quem fala sem parar deixa frestas entre as palavras, e nelas
 * aparece o ruído do lugar: um ventilador que liga no meio da leitura vira piso em dois ou três segundos, em vez de passar por voz para
 * sempre. Os graves pesam menos na conta, porque é neles que está quase todo o barulho de ventilador e de ar-condicionado.
 * @param sensitivity quanto acima do ruído precisa estar para contar como fala, em dB.
 */
class VoiceActivity(private val sampleRate: Int = 16_000, var sensitivity: Float = 9f) {
    private val frame = sampleRate / 50
    private val frameMs = 1000 * frame / sampleRate
    private var filled = 0
    private var last = 0f
    private var sum = 0.0
    private var clearSum = 0.0

    /** O momento mais quieto do período de agora e o do anterior: juntos, cobrem sempre os últimos segundos. */
    private var quietest = START_FLOOR_DB
    private var quietestBefore = START_FLOOR_DB

    /** E o mais forte: com a voz pouco acima do ruído, o limite precisa ficar no meio do caminho entre os dois. */
    private var loudest = START_FLOOR_DB
    private var loudestBefore = START_FLOOR_DB
    private var periodMs = 0
    private var loudFrames = 0
    private var quietMs = 0

    /** Está falando agora (com a folga de [HANGOVER_MS] depois da última sílaba). */
    @Volatile var speaking = false
        private set

    /** Há voz neste instante. Solta logo que o som some, sem a folga de [speaking]: é o que faz o texto parar junto com a pessoa. */
    @Volatile var voiced = false
        private set

    /** Milissegundos de silêncio desde a última fala. */
    @Volatile var silenceMs = 0
        private set

    @Volatile var levelDb = -90f
        private set

    fun feed(samples: ShortArray, count: Int) {
        for (i in 0 until count) {
            val now = samples[i] / 32768f
            val clear = now - BASS_CUT * last
            last = now
            sum += (now * now).toDouble()
            clearSum += (clear * clear).toDouble()
            if (++filled == frame) {
                onFrame()
                filled = 0
                sum = 0.0
                clearSum = 0.0
            }
        }
    }

    private fun decibels(energy: Double): Float = (10 * log10((energy / frame).coerceAtLeast(1e-12))).toFloat()

    private fun onFrame() {
        levelDb = decibels(sum)
        val clear = decibels(clearSum)
        quietest = minOf(quietest, clear)
        loudest = maxOf(loudest, clear)
        periodMs += frameMs
        if (periodMs >= PERIOD_MS) {
            periodMs = 0
            quietestBefore = quietest
            quietest = clear
            loudestBefore = loudest
            loudest = clear
        }
        val floor = minOf(quietest, quietestBefore) + FLOOR_SPREAD_DB
        val range = maxOf(loudest, loudestBefore) - floor
        val margin = (range * RANGE_SHARE).coerceIn(MIN_MARGIN_DB, maxOf(MIN_MARGIN_DB, sensitivity))
        val loud = clear > floor + margin && levelDb > ABSOLUTE_FLOOR_DB
        if (loud) {
            loudFrames++
            quietMs = 0
            if (loudFrames >= ATTACK_FRAMES) speaking = true
        } else {
            loudFrames = 0
            quietMs += frameMs
            if (quietMs >= HANGOVER_MS) speaking = false
        }
        voiced = speaking && quietMs < BREAK_MS
        silenceMs = if (speaking) 0 else quietMs
    }

    private companion object {
        const val ATTACK_FRAMES = 2
        const val HANGOVER_MS = 240

        /** Entre as sílabas e nas consoantes mudas o som some por menos do que isto. */
        const val BREAK_MS = 140
        const val ABSOLUTE_FLOOR_DB = -55f
        const val BASS_CUT = 0.9f
        const val PERIOD_MS = 1_500

        /** O instante mais quieto fica um pouco abaixo do ruído médio. */
        const val FLOOR_SPREAD_DB = 2f
        const val START_FLOOR_DB = -58f
        const val RANGE_SHARE = 0.35f
        const val MIN_MARGIN_DB = 4.5f
    }
}
