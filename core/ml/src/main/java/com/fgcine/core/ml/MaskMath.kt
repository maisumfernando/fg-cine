package com.fgcine.core.ml

/** As contas do recorte, separadas dos modelos para poderem ser conferidas sozinhas. */
internal object MaskMath {
    /** O lado da imagem que a rede do corpo recebe e devolve. */
    const val BODY_SIDE = 256

    fun smooth(from: Float, to: Float, v: Float): Float {
        val t = ((v - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Lê uma imagem RGBA noutro tamanho e entrega vermelho, verde e azul de cada ponto, de 0 a 255. */
    inline fun sample(pixels: ByteArray, side: Int, to: Int, give: (Float) -> Unit) {
        val step = side.toFloat() / to
        for (y in 0 until to) {
            val sy = ((y + 0.5f) * step - 0.5f).coerceIn(0f, side - 1.001f)
            val y0 = sy.toInt()
            val fy = sy - y0
            for (x in 0 until to) {
                val sx = ((x + 0.5f) * step - 0.5f).coerceIn(0f, side - 1.001f)
                val x0 = sx.toInt()
                val fx = sx - x0
                val i = (y0 * side + x0) * 4
                val j = i + if (y0 + 1 < side) side * 4 else 0
                val right = if (x0 + 1 < side) 4 else 0
                for (c in 0..2) {
                    val a = (pixels[i + c].toInt() and 0xFF).toFloat()
                    val b = (pixels[i + right + c].toInt() and 0xFF).toFloat()
                    val d = (pixels[j + c].toInt() and 0xFF).toFloat()
                    val e = (pixels[j + right + c].toInt() and 0xFF).toFloat()
                    val top = a + (b - a) * fx
                    val bottom = d + (e - d) * fx
                    give(top + (bottom - top) * fy)
                }
            }
        }
    }

    /** O mesmo mapa noutro tamanho. */
    fun resize(from: FloatArray, side: Int, to: Int): FloatArray {
        if (side == to) return from
        val out = FloatArray(to * to)
        val step = side.toFloat() / to
        for (y in 0 until to) {
            val sy = ((y + 0.5f) * step - 0.5f).coerceIn(0f, side - 1.001f)
            val y0 = sy.toInt()
            for (x in 0 until to) {
                val sx = ((x + 0.5f) * step - 0.5f).coerceIn(0f, side - 1.001f)
                val x0 = sx.toInt()
                val i = y0 * side + x0
                val top = from[i] + (from[i + 1] - from[i]) * (sx - x0)
                val bottom = from[i + side] + (from[i + side + 1] - from[i + side]) * (sx - x0)
                out[y * to + x] = top + (bottom - top) * (sy - y0)
            }
        }
        return out
    }

    /** A média de um quadrado em volta, com a borda repetida. */
    fun around(from: FloatArray, side: Int, reach: Int): FloatArray {
        val middle = FloatArray(from.size)
        val out = FloatArray(from.size)
        val n = 2 * reach + 1
        for (y in 0 until side) {
            var sum = 0f
            for (k in -reach..reach) sum += from[y * side + k.coerceIn(0, side - 1)]
            for (x in 0 until side) {
                middle[y * side + x] = sum / n
                sum += from[y * side + minOf(x + reach + 1, side - 1)] - from[y * side + maxOf(x - reach, 0)]
            }
        }
        for (x in 0 until side) {
            var sum = 0f
            for (k in -reach..reach) sum += middle[k.coerceIn(0, side - 1) * side + x]
            for (y in 0 until side) {
                out[y * side + x] = sum / n
                sum += middle[minOf(y + reach + 1, side - 1) * side + x] - middle[maxOf(y - reach, 0) * side + x]
            }
        }
        return out
    }

    /**
     * Tapa no recorte [fine] os buracos que ficam no meio do corpo [rough], longe da borda dele. Só onde o recorte já vê
     * pessoa em volta: um desconhecido ao fundo, que a rede do corpo também acha, não entra.
     */
    fun fillBody(fine: FloatArray, side: Int, rough: FloatArray, roughSide: Int) {
        // Bem dentro do corpo, a média de um quadrado grande continua perto de 1.
        val inside = around(rough, roughSide, INSIDE)
        val company = around(fine, side, (COMPANY * side).toInt())
        val step = roughSide.toFloat() / side
        for (y in 0 until side) {
            val ry = ((y + 0.5f) * step).toInt().coerceIn(0, roughSide - 1)
            for (x in 0 until side) {
                val i = y * side + x
                if (fine[i] > 0.98f) continue
                val core = smooth(0.90f, 0.985f, inside[ry * roughSide + ((x + 0.5f) * step).toInt().coerceIn(0, roughSide - 1)])
                if (core <= 0f) continue
                fine[i] = maxOf(fine[i], core * smooth(0.40f, 0.65f, company[i]))
            }
        }
    }

    private const val INSIDE = 8
    private const val COMPANY = 0.1f
}
