package com.fgcine.core.pipeline

import kotlin.math.abs

/**
 * Para onde cada parte da imagem andou entre dois quadros, em blocos: é o que mantém o recorte da pessoa em cima dela
 * enquanto o próximo não fica pronto. Trabalha em duas imagens pequenas em cinza (0 a 255), linha por linha.
 *
 * Primeiro o movimento geral (a mão que treme), depois o de cada bloco, que experimenta o dos vizinhos antes de procurar por
 * conta própria: assim o campo sai liso e uma parede sem desenho segue quem está em volta.
 */
class MotionField(private val width: Int, private val height: Int) {
    private val halfWidth = width / 2
    private val halfHeight = height / 2
    private val smallNow = IntArray(halfWidth * halfHeight)
    private val smallBefore = IntArray(halfWidth * halfHeight)
    private val mx = IntArray(BLOCKS * BLOCKS)
    private val my = IntArray(BLOCKS * BLOCKS)

    /**
     * @param now a imagem de agora, @param before a de antes, com [width]×[height] pontos.
     * @return para cada bloco, de cima para baixo, quanto somar à posição de agora para achar o mesmo ponto na de antes: x e y,
     * em frações da imagem.
     */
    fun between(now: IntArray, before: IntArray): FloatArray {
        half(now, smallNow)
        half(before, smallBefore)
        val (gx, gy) = general()
        coarse(gx, gy)
        spread()
        return fine(now, before)
    }

    private fun half(from: IntArray, to: IntArray) {
        for (y in 0 until halfHeight) {
            var i = y * 2 * width
            var o = y * halfWidth
            repeat(halfWidth) {
                to[o++] = (from[i] + from[i + 1] + from[i + width] + from[i + width + 1] + 2) shr 2
                i += 2
            }
        }
    }

    private fun general(): Pair<Int, Int> {
        var best = Float.MAX_VALUE
        var gx = 0
        var gy = 0
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) {
            var sum = 0
            var y = REACH
            while (y < halfHeight - REACH) {
                var a = y * halfWidth + REACH
                var b = (y + dy) * halfWidth + REACH + dx
                val end = y * halfWidth + halfWidth - REACH
                while (a < end) {
                    sum += abs(smallNow[a] - smallBefore[b])
                    a += 2
                    b += 2
                }
                y += 2
            }
            val cost = sum * (1f + 0.002f * (abs(dx) + abs(dy)))
            if (cost < best) {
                best = cost
                gx = dx
                gy = dy
            }
        }
        return gx to gy
    }

    /** A diferença entre um bloco de [size] pontos e o deslocado, parando assim que passa de [limit]. */
    private fun difference(a: IntArray, b: IntArray, w: Int, h: Int, x: Int, y: Int, size: Int, dx: Int, dy: Int, limit: Int): Int {
        var sum = 0
        val inside = x + dx >= 0 && x + dx + size <= w
        for (j in 0 until size) {
            val ya = y + j
            val row = (ya + dy).coerceIn(0, h - 1) * w
            var i = ya * w + x
            if (inside) {
                var k = row + x + dx
                val end = i + size
                while (i < end) sum += abs(a[i++] - b[k++])
            } else {
                for (u in 0 until size) sum += abs(a[i++] - b[row + (x + u + dx).coerceIn(0, w - 1)])
            }
            if (sum > limit) return sum
        }
        return sum
    }

    private var bestCost = 0f
    private var bestX = 0
    private var bestY = 0

    private fun tryMove(x: Int, y: Int, dx: Int, dy: Int, aroundX: Float, aroundY: Float) {
        if (abs(dx) > REACH * 2 || abs(dy) > REACH * 2) return
        val bend = SMOOTH * (abs(dx - aroundX) + abs(dy - aroundY))
        if (bend >= bestCost) return
        val cost = bend + difference(smallNow, smallBefore, halfWidth, halfHeight, x, y, BLOCK, dx, dy, (bestCost - bend).coerceAtMost(1e8f).toInt())
        if (cost < bestCost) {
            bestCost = cost
            bestX = dx
            bestY = dy
        }
    }

    private fun coarse(gx: Int, gy: Int) {
        for (i in 0 until BLOCKS * BLOCKS) {
            val bx = i % BLOCKS
            val by = i / BLOCKS
            val x = bx * (halfWidth - BLOCK) / (BLOCKS - 1)
            val y = by * (halfHeight - BLOCK) / (BLOCKS - 1)
            var ax = gx.toFloat()
            var ay = gy.toFloat()
            if (bx > 0 && by > 0) {
                ax = (mx[i - 1] + mx[i - BLOCKS]) / 2f
                ay = (my[i - 1] + my[i - BLOCKS]) / 2f
            } else if (bx > 0) {
                ax = mx[i - 1].toFloat()
                ay = my[i - 1].toFloat()
            } else if (by > 0) {
                ax = mx[i - BLOCKS].toFloat()
                ay = my[i - BLOCKS].toFloat()
            }
            bestCost = Float.MAX_VALUE
            tryMove(x, y, gx, gy, ax, ay)
            tryMove(x, y, 0, 0, ax, ay)
            if (bx > 0) tryMove(x, y, mx[i - 1], my[i - 1], ax, ay)
            if (by > 0) {
                tryMove(x, y, mx[i - BLOCKS], my[i - BLOCKS], ax, ay)
                if (bx < BLOCKS - 1) tryMove(x, y, mx[i - BLOCKS + 1], my[i - BLOCKS + 1], ax, ay)
            }
            // O que já combina não precisa de busca: é o que deixa a conta barata com a imagem quase parada.
            if (bestCost > GOOD) for (dy in -REACH..REACH) for (dx in -REACH..REACH) tryMove(x, y, gx + dx, gy + dy, ax, ay)
            mx[i] = bestX
            my[i] = bestY
        }
    }

    /** De trás para a frente, cada bloco experimenta o movimento de todos os vizinhos. */
    private fun spread() {
        for (i in BLOCKS * BLOCKS - 1 downTo 0) {
            val bx = i % BLOCKS
            val by = i / BLOCKS
            val x = bx * (halfWidth - BLOCK) / (BLOCKS - 1)
            val y = by * (halfHeight - BLOCK) / (BLOCKS - 1)
            var sx = 0
            var sy = 0
            var n = 0
            fun add(k: Int) {
                sx += mx[k]
                sy += my[k]
                n++
            }
            if (bx > 0) add(i - 1)
            if (bx < BLOCKS - 1) add(i + 1)
            if (by > 0) add(i - BLOCKS)
            if (by < BLOCKS - 1) add(i + BLOCKS)
            val ax = sx.toFloat() / n
            val ay = sy.toFloat() / n
            bestCost = Float.MAX_VALUE
            tryMove(x, y, mx[i], my[i], ax, ay)
            if (bx > 0) tryMove(x, y, mx[i - 1], my[i - 1], ax, ay)
            if (bx < BLOCKS - 1) tryMove(x, y, mx[i + 1], my[i + 1], ax, ay)
            if (by > 0) tryMove(x, y, mx[i - BLOCKS], my[i - BLOCKS], ax, ay)
            if (by < BLOCKS - 1) tryMove(x, y, mx[i + BLOCKS], my[i + BLOCKS], ax, ay)
            mx[i] = bestX
            my[i] = bestY
        }
    }

    /** Na imagem inteira, o ponto exato e a fração dele, pela curva da diferença em volta do melhor. */
    private fun fine(now: IntArray, before: IntArray): FloatArray {
        val size = BLOCK * 2
        val out = FloatArray(BLOCKS * BLOCKS * 2)
        for (i in 0 until BLOCKS * BLOCKS) {
            val x = i % BLOCKS * (width - size) / (BLOCKS - 1)
            val y = i / BLOCKS * (height - size) / (BLOCKS - 1)
            var best = Float.MAX_VALUE
            var tx = 0
            var ty = 0
            for (dy in -1..1) for (dx in -1..1) {
                val cost = difference(now, before, width, height, x, y, size, mx[i] * 2 + dx, my[i] * 2 + dy, best.coerceAtMost(1e8f).toInt()) * (1f + 0.01f * (abs(dx) + abs(dy)))
                if (cost < best) {
                    best = cost
                    tx = mx[i] * 2 + dx
                    ty = my[i] * 2 + dy
                }
            }
            fun at(dx: Int, dy: Int) = difference(now, before, width, height, x, y, size, tx + dx, ty + dy, Int.MAX_VALUE).toFloat()
            val middle = at(0, 0)
            val left = at(-1, 0)
            val right = at(1, 0)
            val up = at(0, -1)
            val down = at(0, 1)
            val bendX = left + right - 2 * middle
            val bendY = up + down - 2 * middle
            val fx = if (bendX > 1f) (0.5f * (left - right) / bendX).coerceIn(-0.5f, 0.5f) else 0f
            val fy = if (bendY > 1f) (0.5f * (up - down) / bendY).coerceIn(-0.5f, 0.5f) else 0f
            out[i * 2] = (tx + fx) / width
            out[i * 2 + 1] = (ty + fy) / height
        }
        return soften(out)
    }

    /** Uma média leve com os vizinhos: a borda entre dois movimentos vira uma passagem, não um degrau. */
    private fun soften(field: FloatArray): FloatArray {
        val out = FloatArray(field.size)
        for (y in 0 until BLOCKS) for (x in 0 until BLOCKS) {
            var sx = 0f
            var sy = 0f
            var n = 0
            for (v in maxOf(0, y - 1)..minOf(BLOCKS - 1, y + 1)) for (u in maxOf(0, x - 1)..minOf(BLOCKS - 1, x + 1)) {
                sx += field[(v * BLOCKS + u) * 2]
                sy += field[(v * BLOCKS + u) * 2 + 1]
                n++
            }
            out[(y * BLOCKS + x) * 2] = sx / n
            out[(y * BLOCKS + x) * 2 + 1] = sy / n
        }
        return out
    }

    companion object {
        /** Blocos por lado. */
        const val BLOCKS = 22
        private const val BLOCK = 8

        /** O quanto se procura em cada direção, na imagem reduzida à metade. */
        private const val REACH = 4
        private const val SMOOTH = 48f

        /** Diferença média de menos de 1,5 tom por ponto: é o mesmo lugar. */
        private const val GOOD = BLOCK * BLOCK * 1.5f
    }
}
