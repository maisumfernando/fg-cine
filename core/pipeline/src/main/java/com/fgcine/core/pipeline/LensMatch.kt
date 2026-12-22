package com.fgcine.core.pipeline

import kotlin.math.abs
import kotlin.math.pow

/**
 * Como encaixar a imagem de uma lente na de outra que via a mesma cena com o mesmo zoom. As lentes ficam a centímetros uma da
 * outra e nunca têm exatamente o ângulo que o aparelho diz.
 * @param scale quanto abrir (maior que 1) ou fechar o recorte da nova.
 * @param dx e [dy] para onde andar na imagem nova, em frações do que se vê; [turn] quanto girar, em radianos.
 * @param agreement de 0 a 1, quanto da cena concorda com o encaixe.
 */
data class LensFit(val scale: Float, val dx: Float, val dy: Float, val turn: Float, val agreement: Float) {
    /** Só se confia num encaixe em que boa parte da cena concorda: um errado seria pior que nenhum. */
    val trusted: Boolean get() = agreement >= 0.4f && abs(dx) < 0.12f && abs(dy) < 0.12f && abs(turn) < 0.06f

    companion object {
        val NONE = LensFit(1f, 0f, 0f, 0f, 0f)
    }
}

object LensMatch {
    /** @param old o que se via, [new] o que a outra lente vê, do mesmo tamanho. */
    fun fit(old: GrayImage, new: GrayImage): LensFit {
        val aligner = FrameAligner(old)
        val smallOld = old.half().let { if (it.width > 100) it.half() else it }
        val smallNew = new.half().let { if (it.width > 100) it.half() else it }
        // Primeiro a escala por alto, com a imagem pequena; depois a fina, só em volta da melhor.
        var best = 1f
        var lowest = Float.MAX_VALUE
        for (i in -6..6) {
            val scale = 1f + i * 0.02f
            val cost = cheapest(smallOld, scaled(smallNew, scale)) * (1f + 0.003f * abs(i))
            if (cost < lowest) {
                lowest = cost
                best = scale
            }
        }
        var result = LensFit.NONE
        lowest = Float.MAX_VALUE
        for (i in -2..2) {
            val scale = best + i * 0.006f
            val moved = scaled(new, scale)
            val shift = aligner.shiftOf(moved)
            val cost = residual(old, moved, shift)
            if (cost < lowest) {
                lowest = cost
                result = LensFit(scale, shift.dx, shift.dy, shift.turn, shift.agreement)
            }
        }
        return result
    }

    /** A imagem vista com um recorte [scale] vezes maior, pelo centro. */
    internal fun scaled(image: GrayImage, scale: Float): GrayImage {
        if (abs(scale - 1f) < 1e-4f) return image
        val out = FloatArray(image.luma.size)
        for (y in 0 until image.height) for (x in 0 until image.width) out[y * image.width + x] =
            at(image, (x + 0.5f - image.width / 2f) * scale + image.width / 2f - 0.5f, (y + 0.5f - image.height / 2f) * scale + image.height / 2f - 0.5f)
        return GrayImage(image.width, image.height, out)
    }

    private fun at(image: GrayImage, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, image.width - 1.001f)
        val cy = y.coerceIn(0f, image.height - 1.001f)
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val fx = cx - x0
        val fy = cy - y0
        val i = y0 * image.width + x0
        val down = if (y0 + 1 < image.height) image.width else 0
        val top = image.luma[i] + (image.luma[i + 1] - image.luma[i]) * fx
        val bottom = image.luma[i + down] + (image.luma[i + down + 1] - image.luma[i + down]) * fx
        return top + (bottom - top) * fy
    }

    /** A menor diferença entre as duas, andando até [REACH] pontos, sem contar o brilho médio. */
    private fun cheapest(a: GrayImage, b: GrayImage): Float {
        var best = Float.MAX_VALUE
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) best = minOf(best, difference(a, b, dx, dy))
        return best
    }

    private fun difference(a: GrayImage, b: GrayImage, dx: Int, dy: Int): Float {
        var bias = 0f
        var n = 0
        for (y in REACH until a.height - REACH) for (x in REACH until a.width - REACH) {
            bias += b.luma[(y + dy) * b.width + x + dx] - a.luma[y * a.width + x]
            n++
        }
        bias /= n.coerceAtLeast(1)
        var sum = 0f
        for (y in REACH until a.height - REACH) for (x in REACH until a.width - REACH) sum += abs(b.luma[(y + dy) * b.width + x + dx] - a.luma[y * a.width + x] - bias)
        return sum / n.coerceAtLeast(1)
    }

    private fun residual(a: GrayImage, b: GrayImage, shift: FrameShift): Float {
        val aspect = a.width.toFloat() / a.height
        val margin = a.width / 12
        var bias = 0f
        val values = ArrayList<Float>()
        for (y in margin until a.height - margin step 2) for (x in margin until a.width - margin step 2) {
            val u = ((x + 0.5f) / a.width - 0.5f) * aspect
            val v = (y + 0.5f) / a.height - 0.5f
            val bx = ((u - shift.turn * v) / aspect + 0.5f + shift.dx) * a.width - 0.5f
            val by = (v + shift.turn * u + 0.5f + shift.dy) * a.height - 0.5f
            val d = at(b, bx, by) - a.luma[y * a.width + x]
            values += d
            bias += d
        }
        bias /= values.size.coerceAtLeast(1)
        return values.sumOf { abs(it - bias).toDouble() }.toFloat() / values.size.coerceAtLeast(1)
    }

    /**
     * Quanto multiplicar as cores da lente nova, em luz linear, para ficarem como as da outra.
     * @param old e [new] as médias de vermelho, verde e azul do que as duas veem em comum, de 0 a 255.
     */
    fun gains(old: FloatArray, new: FloatArray): FloatArray = FloatArray(3) { i ->
        ((old[i] + 2f) / (new[i] + 2f)).pow(2.2f).coerceIn(0.45f, 2.2f)
    }

    private const val REACH = 4
}
