package com.fgcine.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * O ganho do microfone e o filtro de vento. Com ganho, o que passaria do limite é dobrado para dentro dele em vez de
 * cortado: um grito fica cheio, não estalado.
 */
class SoundShaper(sampleRate: Int, private val channels: Int) {
    /** Quanto aumentar ou diminuir o som, em decibéis. */
    @Volatile var gainDb = 0

    /** Tira o ronco grave do vento e do manuseio, abaixo da voz. */
    @Volatile var windCut = false

    // Filtro passa-altas de segunda ordem (Butterworth) em 100 Hz.
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double
    private val x1 = DoubleArray(channels)
    private val x2 = DoubleArray(channels)
    private val y1 = DoubleArray(channels)
    private val y2 = DoubleArray(channels)

    init {
        val w = 2 * PI * CUT_HZ / sampleRate
        val alpha = sin(w) / (2 * (1 / sqrt(2.0)))
        val a0 = 1 + alpha
        b0 = (1 + cos(w)) / 2 / a0
        b1 = -(1 + cos(w)) / a0
        b2 = b0
        a1 = -2 * cos(w) / a0
        a2 = (1 - alpha) / a0
    }

    /** Muda o som no próprio bloco. Sem ganho e sem filtro, não toca em nada. */
    fun apply(samples: ShortArray, count: Int) {
        val filter = windCut
        val gain = if (gainDb == 0) 1.0 else 10.0.pow(gainDb / 20.0)
        if (!filter && gainDb == 0) return
        for (i in 0 until count) {
            var value = samples[i].toDouble()
            if (filter) {
                val c = i % channels
                val out = b0 * value + b1 * x1[c] + b2 * x2[c] - a1 * y1[c] - a2 * y2[c]
                x2[c] = x1[c]
                x1[c] = value
                y2[c] = y1[c]
                y1[c] = out
                value = out
            }
            samples[i] = limit(value * gain).toInt().toShort()
        }
    }

    private fun limit(value: Double): Double {
        val size = abs(value)
        if (size <= KNEE) return value
        // Do joelho para cima, a subida vai ficando mais lenta e nunca chega ao máximo.
        val over = (size - KNEE) / (MAX - KNEE)
        val bent = KNEE + (MAX - KNEE) * (1 - 1 / (1 + over))
        return if (value < 0) -bent else bent
    }

    private companion object {
        const val CUT_HZ = 100.0
        const val MAX = 32_760.0
        const val KNEE = 26_000.0
    }
}
