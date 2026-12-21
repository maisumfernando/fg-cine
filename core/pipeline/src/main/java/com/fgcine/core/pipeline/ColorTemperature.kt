package com.fgcine.core.pipeline

import kotlin.math.pow

/** A cor de uma luz pela temperatura, em Kelvin: baixa é a vela, alta é a sombra num dia de céu azul. */
object ColorTemperature {
    /** @return vermelho, verde e azul em luz linear, com o verde valendo 1. */
    fun rgb(kelvin: Double): DoubleArray {
        val t = kelvin.coerceIn(1_667.0, 25_000.0)
        // Aproximação de Kim et al. para a curva dos corpos negros, em coordenadas de cor.
        val x = if (t <= 4_000) {
            -0.2661239e9 / t.pow(3) - 0.2343589e6 / t.pow(2) + 0.8776956e3 / t + 0.179910
        } else {
            -3.0258469e9 / t.pow(3) + 2.1070379e6 / t.pow(2) + 0.2226347e3 / t + 0.240390
        }
        val y = when {
            t <= 2_222 -> -1.1063814 * x.pow(3) - 1.34811020 * x.pow(2) + 2.18555832 * x - 0.20219683
            t <= 4_000 -> -0.9549476 * x.pow(3) - 1.37418593 * x.pow(2) + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x.pow(3) - 5.87338670 * x.pow(2) + 3.75112997 * x - 0.37001483
        }
        val bigX = x / y
        val bigZ = (1 - x - y) / y
        val r = 3.2404542 * bigX - 1.5371385 - 0.4985314 * bigZ
        val g = -0.9692660 * bigX + 1.8760108 + 0.0415560 * bigZ
        val b = 0.0556434 * bigX - 0.2040259 + 1.0572252 * bigZ
        return doubleArrayOf((r / g).coerceAtLeast(0.01), 1.0, (b / g).coerceAtLeast(0.01))
    }

    /**
     * Quanto multiplicar cada cor para uma imagem feita com o branco em [cameraKelvin] ficar como se fosse em
     * [wantedKelvin]. O brilho não muda.
     */
    fun gains(cameraKelvin: Int, wantedKelvin: Int): FloatArray {
        if (cameraKelvin == wantedKelvin) return floatArrayOf(1f, 1f, 1f)
        val from = rgb(cameraKelvin.toDouble())
        val to = rgb(wantedKelvin.toDouble())
        val gain = DoubleArray(3) { from[it] / to[it] }
        val brightness = 0.2126 * gain[0] + 0.7152 * gain[1] + 0.0722 * gain[2]
        return FloatArray(3) { (gain[it] / brightness).toFloat() }
    }
}
