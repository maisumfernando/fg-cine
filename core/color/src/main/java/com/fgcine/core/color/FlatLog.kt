package com.fgcine.core.color

import kotlin.math.ln
import kotlin.math.pow

/**
 * FG Flat: o "log" do app. A câmera do Pura 80 Pro não aceita curva de tom na lente principal e o
 * codificador não grava 10 bits, então a curva é aplicada na GPU sobre a imagem já processada: o arquivo
 * sai plano (sombras levantadas, altas luzes comprimidas, cor contida) e sem look, pronto para tratar na
 * edição. Não cria alcance dinâmico que o sensor não entregou; facilita a correção de cor.
 *
 * As mesmas contas estão no shader da GPU (GlVideoPipeline): mudar aqui exige mudar lá.
 */
object FlatLog {
    const val K = 8f
    const val FLOOR = 0.06f
    const val SPAN = 0.88f
    const val SATURATION = 0.85f
    private val LOG_K = ln(1f + K)

    fun encodeChannel(v: Float): Float = FLOOR + SPAN * (ln(1f + K * v.coerceIn(0f, 1f)) / LOG_K)

    fun decodeChannel(f: Float): Float {
        val t = ((f - FLOOR) / SPAN).coerceIn(0f, 1f)
        return ((Math.E.pow((t * LOG_K).toDouble()).toFloat() - 1f) / K).coerceIn(0f, 1f)
    }

    /** Cor normal para FG Flat: curva em cada canal, depois a cor contida (o brilho fica igual). */
    fun encode(r: Float, g: Float, b: Float): FloatArray {
        val c = floatArrayOf(encodeChannel(r), encodeChannel(g), encodeChannel(b))
        val y = luma(c)
        return FloatArray(3) { y + (c[it] - y) * SATURATION }
    }

    /** O inverso exato: devolve a cor normal. É o que vai na LUT de correção. */
    fun decode(r: Float, g: Float, b: Float): FloatArray {
        val c = floatArrayOf(r, g, b)
        val y = luma(c)
        return FloatArray(3) { decodeChannel(y + (c[it] - y) / SATURATION) }
    }

    private fun luma(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]

    /** A LUT .cube que leva o arquivo FG Flat de volta à cor normal, para usar no editor. */
    fun restoreLut(size: Int = 33): Lut {
        val data = FloatArray(size * size * size * 3)
        var i = 0
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val out = decode(r / (size - 1f), g / (size - 1f), b / (size - 1f))
            data[i++] = out[0]
            data[i++] = out[1]
            data[i++] = out[2]
        }
        return Lut(size, data)
    }
}
