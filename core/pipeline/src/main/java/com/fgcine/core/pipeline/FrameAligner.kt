package com.fgcine.core.pipeline

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * O quanto um quadro andou em relação a outro: [dx] e [dy] em frações da imagem, [turn] em radianos.
 * @param agreement de 0 a 1, quantas partes da imagem concordam com esse movimento.
 * @param growth quanto o quadro está maior que a referência, quando se pediu para medir.
 */
data class FrameShift(val dx: Float, val dy: Float, val turn: Float, val agreement: Float, val growth: Float = 0f) {
    companion object {
        val NONE = FrameShift(0f, 0f, 0f, 1f)
    }
}

/** Uma imagem pequena em tons de cinza (0 a 255), linha por linha. */
class GrayImage(val width: Int, val height: Int, val luma: FloatArray) {
    init {
        require(luma.size == width * height)
    }

    fun half(): GrayImage {
        val w = width / 2
        val h = height / 2
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * 2 * width + x * 2
                out[y * w + x] = (luma[i] + luma[i + 1] + luma[i + width] + luma[i + width + 1]) * 0.25f
            }
        }
        return GrayImage(w, h, out)
    }
}

/**
 * Acha o tremor da mão entre dois quadros para a foto noturna poder somá-los. Primeiro o deslocamento geral, da imagem
 * menor para a maior; depois, em blocos, o ajuste fino e o giro. Blocos onde algo se mexeu sozinho não opinam.
 */
class FrameAligner(reference: GrayImage) {
    private val levels = generateSequence(reference) { if (it.width >= 120) it.half() else null }.toList()

    fun shiftOf(frame: GrayImage): FrameShift {
        val frames = generateSequence(frame) { if (it.width >= 120) it.half() else null }.toList()
        var dx = 0
        var dy = 0
        for (level in levels.indices.reversed()) {
            dx *= 2
            dy *= 2
            val range = if (level == levels.lastIndex) COARSE_RANGE else 2
            val best = search(levels[level], frames[level], dx, dy, range)
            dx = best.first
            dy = best.second
        }
        return refine(levels[0], frames[0], dx, dy)
    }

    /**
     * O mesmo, quando já se sabe por alto quanto andou: [baseX] e [baseY], em pontos. Mede também se o quadro está maior ou menor, o que
     * só acontece entre lentes diferentes.
     */
    fun around(frame: GrayImage, baseX: Int, baseY: Int): FrameShift = refine(levels[0], frame, baseX, baseY, resized = true)

    /** O deslocamento inteiro com a menor diferença, comparado sem o brilho médio (a luz pode mudar entre quadros). */
    private fun search(ref: GrayImage, cur: GrayImage, aroundX: Int, aroundY: Int, range: Int): Pair<Int, Int> {
        var best = Float.MAX_VALUE
        var result = aroundX to aroundY
        for (oy in aroundY - range..aroundY + range) {
            for (ox in aroundX - range..aroundX + range) {
                val x0 = maxOf(0, -ox)
                val x1 = minOf(ref.width, ref.width - ox)
                val y0 = maxOf(0, -oy)
                val y1 = minOf(ref.height, ref.height - oy)
                if (x1 - x0 < ref.width / 2 || y1 - y0 < ref.height / 2) continue
                val cost = difference(ref, cur, x0, y0, x1, y1, ox, oy)
                if (cost < best) {
                    best = cost
                    result = ox to oy
                }
            }
        }
        return result
    }

    private fun difference(ref: GrayImage, cur: GrayImage, x0: Int, y0: Int, x1: Int, y1: Int, ox: Int, oy: Int): Float {
        var bias = 0f
        val count = (x1 - x0) * (y1 - y0)
        for (y in y0 until y1) {
            var a = y * ref.width + x0
            var b = (y + oy) * cur.width + x0 + ox
            for (x in x0 until x1) bias += cur.luma[b++] - ref.luma[a++]
        }
        bias /= count
        var sum = 0f
        for (y in y0 until y1) {
            var a = y * ref.width + x0
            var b = (y + oy) * cur.width + x0 + ox
            for (x in x0 until x1) sum += abs(cur.luma[b++] - ref.luma[a++] - bias)
        }
        return sum / count
    }

    /** A mesma diferença ao quadrado: perto do melhor ponto ela é uma parábola, e dá para achar a fração do pixel. */
    private fun squared(ref: GrayImage, cur: GrayImage, x0: Int, y0: Int, x1: Int, y1: Int, ox: Int, oy: Int): Float {
        var sum = 0f
        var squares = 0f
        for (y in y0 until y1) {
            var a = y * ref.width + x0
            var b = (y + oy) * cur.width + x0 + ox
            for (x in x0 until x1) {
                val d = cur.luma[b++] - ref.luma[a++]
                sum += d
                squares += d * d
            }
        }
        val count = (x1 - x0) * (y1 - y0)
        return squares / count - (sum / count) * (sum / count)
    }

    private class Vote(val x: Float, val y: Float, val u: Float, val v: Float, var weight: Float)

    private fun refine(ref: GrayImage, cur: GrayImage, baseX: Int, baseY: Int, resized: Boolean = false): FrameShift {
        val block = ref.width / 8
        val votes = ArrayList<Vote>()
        var tried = 0
        var top = block / 2
        while (top + block <= ref.height - block / 2) {
            var left = block / 2
            while (left + block <= ref.width - block / 2) {
                tried++
                vote(ref, cur, left, top, block, baseX, baseY)?.let { votes += it }
                left += block
            }
            top += block
        }
        if (votes.size < MIN_VOTES) return FrameShift(baseX.toFloat() / ref.width, baseY.toFloat() / ref.height, 0f, votes.size.toFloat() / maxOf(tried, 1))
        var dx = 0f
        var dy = 0f
        var turn = 0f
        var growth = 0f
        repeat(4) { round ->
            // Mínimos quadrados para u = dx + aumento*x - giro*y e v = dy + aumento*y + giro*x, com x e y contados do centro.
            var w = 0f; var sx = 0f; var sy = 0f; var su = 0f; var sv = 0f; var srr = 0f; var sc = 0f; var sd = 0f
            for (p in votes) {
                w += p.weight; sx += p.weight * p.x; sy += p.weight * p.y; su += p.weight * p.u; sv += p.weight * p.v
                srr += p.weight * (p.x * p.x + p.y * p.y)
                sc += p.weight * (p.x * p.v - p.y * p.u)
                sd += p.weight * (p.x * p.u + p.y * p.v)
            }
            if (w <= 0f) return@repeat
            val spread = srr - (sx * sx + sy * sy) / w
            turn = if (spread > 1f) (sc - (sx * sv - sy * su) / w) / spread else 0f
            if (resized) growth = if (spread > 1f) (sd - (sx * su + sy * sv) / w) / spread else 0f
            dx = (su - growth * sx + turn * sy) / w
            dy = (sv - growth * sy - turn * sx) / w
            // Quem discorda demais perde o voto: ali algo se mexeu, não a câmera.
            val limit = if (round == 0) 1.5f else 0.7f
            for (p in votes) {
                val eu = p.u - (dx + growth * p.x - turn * p.y)
                val ev = p.v - (dy + growth * p.y + turn * p.x)
                p.weight = if (sqrt(eu * eu + ev * ev) <= limit) 1f else 0f
            }
        }
        val agreement = votes.count { it.weight > 0f }.toFloat() / votes.size
        return FrameShift(dx / ref.width, dy / ref.height, turn, agreement, growth)
    }

    private fun vote(ref: GrayImage, cur: GrayImage, left: Int, top: Int, block: Int, baseX: Int, baseY: Int): Vote? {
        val right = left + block
        val bottom = top + block
        val range = BLOCK_RANGE
        if (left + baseX - range < 0 || top + baseY - range < 0 || right + baseX + range > cur.width || bottom + baseY + range > cur.height) return null
        // Uma parede lisa parece igual em qualquer lugar: não serve para medir movimento.
        var mean = 0f
        for (y in top until bottom) for (x in left until right) mean += ref.luma[y * ref.width + x]
        mean /= block * block
        var texture = 0f
        for (y in top until bottom) for (x in left until right) texture += abs(ref.luma[y * ref.width + x] - mean)
        if (texture / (block * block) < MIN_TEXTURE) return null
        val side = range * 2 + 1
        val costs = FloatArray(side * side)
        var best = 0
        for (oy in -range..range) {
            for (ox in -range..range) {
                val i = (oy + range) * side + ox + range
                costs[i] = squared(ref, cur, left, top, right, bottom, baseX + ox, baseY + oy)
                if (costs[i] < costs[best]) best = i
            }
        }
        val bx = best % side
        val by = best / side
        if (bx == 0 || by == 0 || bx == side - 1 || by == side - 1) return null
        // Uma superfície curva ajustada aos nove pontos em volta do melhor: o fundo dela é a fração do pixel. Olhar
        // cada direção sozinha erra quando o desenho da cena é inclinado.
        var sum = 0f; var sx = 0f; var sy = 0f; var sxx = 0f; var syy = 0f; var sxy = 0f
        for (j in -1..1) {
            for (i in -1..1) {
                val f = costs[best + j * side + i]
                sum += f; sx += i * f; sy += j * f; sxx += i * i * f; syy += j * j * f; sxy += i * j * f
            }
        }
        val a = sxx / 2 - sum / 3
        val b = syy / 2 - sum / 3
        val c = sxy / 4
        val d = sx / 6
        val e = sy / 6
        val det = 4 * a * b - c * c
        // Um desenho só de riscos numa direção não diz quanto andou ao longo deles.
        if (a <= 0f || b <= 0f || det < 0.05f * a * b) return null
        val px = (c * e - 2 * b * d) / det
        val py = (c * d - 2 * a * e) / det
        if (abs(px) > 1f || abs(py) > 1f) return null
        val u = baseX + bx - range + px
        val v = baseY + by - range + py
        return Vote(left + block / 2f - ref.width / 2f, top + block / 2f - ref.height / 2f, u, v, 1f)
    }

    private companion object {
        const val COARSE_RANGE = 6
        const val BLOCK_RANGE = 3
        const val MIN_TEXTURE = 1.6f
        const val MIN_VOTES = 5
    }
}
