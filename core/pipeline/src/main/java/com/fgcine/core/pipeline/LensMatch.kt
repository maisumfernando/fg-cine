package com.fgcine.core.pipeline

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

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
    /**
     * Do grosso para o fino, para levar poucos milésimos de segundo: quem espera é a imagem na tela.
     * @param old o que se via, [new] o que a outra lente vê, do mesmo tamanho.
     */
    fun fit(old: GrayImage, new: GrayImage): LensFit {
        val halfOld = old.half()
        val halfNew = new.half()
        val quarterOld = halfOld.half()
        val quarterNew = halfNew.half()
        // Numa imagem de poucos pontos, qualquer tamanho e lugar possíveis; na dobro dela, só em volta do melhor.
        var place = Place(1f, 0, 0, Float.MAX_VALUE)
        for (i in -3..3) place = better(place, quarterOld, scaled(quarterNew, 1f + i * 0.04f), 1f + i * 0.04f, 0, 0, REACH, 1f + 0.006f * abs(i))
        val rough = place
        place = Place(rough.scale, 0, 0, Float.MAX_VALUE)
        for (i in -1..1) {
            val scale = rough.scale + i * 0.02f
            place = better(place, halfOld, scaled(halfNew, scale), scale, rough.dx * 2, rough.dy * 2, 1, 1f + 0.003f * abs(i))
        }
        // Os pedaços da imagem dizem o resto: para onde cada um andou mostra o tamanho, o lugar e o giro de uma vez só.
        val aligner = FrameAligner(old)
        val first = aligner.around(scaled(new, place.scale), place.dx * 2, place.dy * 2)
        val scale = place.scale * (1f + first.growth.coerceIn(-0.03f, 0.03f))
        val last = aligner.around(scaled(new, scale), (first.dx * old.width).roundToInt(), (first.dy * old.height).roundToInt())
        return LensFit(scale, last.dx, last.dy, last.turn, last.agreement)
    }

    /** Um encaixe por alto: o recorte, e quantos pontos andar. */
    private class Place(val scale: Float, val dx: Int, val dy: Int, val cost: Float)

    /** O melhor entre [best] e os lugares até [reach] pontos em volta de [aroundX] e [aroundY]. */
    private fun better(best: Place, a: GrayImage, b: GrayImage, scale: Float, aroundX: Int, aroundY: Int, reach: Int, handicap: Float): Place {
        var found = best
        for (dy in aroundY - reach..aroundY + reach) for (dx in aroundX - reach..aroundX + reach) {
            val cost = difference(a, b, dx, dy) * handicap
            if (cost < found.cost) found = Place(scale, dx, dy, cost)
        }
        return found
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

    /** A diferença entre as duas com a segunda [dx] e [dy] pontos ao lado, sem contar o brilho médio. */
    private fun difference(a: GrayImage, b: GrayImage, dx: Int, dy: Int): Float {
        val left = maxOf(0, -dx)
        val right = minOf(a.width, a.width - dx)
        val top = maxOf(0, -dy)
        val bottom = minOf(a.height, a.height - dy)
        val count = (right - left) * (bottom - top)
        if (count < a.width * a.height / 2) return Float.MAX_VALUE
        val one = a.luma
        val two = b.luma
        var bias = 0f
        for (y in top until bottom) {
            var i = y * a.width + left
            var j = (y + dy) * b.width + left + dx
            for (x in left until right) bias += two[j++] - one[i++]
        }
        bias /= count
        var sum = 0f
        for (y in top until bottom) {
            var i = y * a.width + left
            var j = (y + dy) * b.width + left + dx
            for (x in left until right) sum += abs(two[j++] - one[i++] - bias)
        }
        return sum / count
    }

    /**
     * Quanto multiplicar as cores da lente nova, em luz linear, para ficarem como as da outra.
     * @param old e [new] as médias de vermelho, verde e azul do que as duas veem em comum, de 0 a 255.
     */
    fun gains(old: FloatArray, new: FloatArray): FloatArray = FloatArray(3) { i ->
        ((old[i] + 2f) / (new[i] + 2f)).pow(2.2f).coerceIn(0.45f, 2.2f)
    }

    /** Até um décimo da largura para cada lado. */
    private const val REACH = 4
}
