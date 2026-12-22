package com.fgcine.core.ml

import com.fgcine.core.ml.MaskMath.BODY_SIDE
import com.fgcine.core.ml.MaskMath.around
import com.fgcine.core.ml.MaskMath.smooth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * O que impede o retrato de desfocar a própria pessoa. A rede de recorte faz a melhor borda, mas em luz fraca, com o chuvisco do
 * sensor, ela perde pedaços inteiros: um lado do rosto, a testa, o ombro. As contas daqui devolvem esses pedaços, e não mexem em
 * nada quando o recorte já está inteiro.
 */
internal object CutGuard {
    /**
     * Quanto chuvisco há na imagem, em níveis de 0 a 255 numa imagem de 256 pontos de lado. Mede nos pedaços mais lisos, onde o que
     * varia de um ponto ao outro é só ele.
     */
    fun noise(pixels: ByteArray, side: Int): Float {
        fun luma(i: Int) = ((pixels[i].toInt() and 0xFF) * 77 + (pixels[i + 1].toInt() and 0xFF) * 150 + (pixels[i + 2].toInt() and 0xFF) * 29) shr 8
        val sums = FloatArray(BLOCKS * BLOCKS)
        val counts = IntArray(BLOCKS * BLOCKS)
        val row = side * 4
        for (y in 1 until side - 1) for (x in 1 until side - 1) {
            val i = (y * side + x) * 4
            val v = luma(i - row - 4) - 2 * luma(i - row) + luma(i - row + 4) - 2 * luma(i - 4) + 4 * luma(i) - 2 * luma(i + 4) + luma(i + row - 4) - 2 * luma(i + row) + luma(i + row + 4)
            val b = y * BLOCKS / side * BLOCKS + x * BLOCKS / side
            sums[b] += abs(v).toFloat()
            counts[b]++
        }
        for (b in sums.indices) sums[b] /= maxOf(1, counts[b])
        sums.sort()
        return sums[sums.size * 35 / 100] * sqrt(PI.toFloat() / 2) / 6f * BODY_SIDE / side
    }

    /** Tira o chuvisco sem borrar as bordas: cada ponto vira a média dos vizinhos parecidos com ele. Sem chuvisco, não faz nada. */
    fun calm(pixels: ByteArray, side: Int, noise: Float) {
        if (noise < QUIET) return
        val spread = (noise * 7f).coerceIn(8f, 110f)
        val likeness = FloatArray(766) { exp(-it * it / (2f * spread * spread)) }
        val steps = ArrayList<Pair<Int, Float>>()
        val shiftX = ArrayList<Int>()
        val shiftY = ArrayList<Int>()
        for (dy in -2..2) for (dx in -2..2) if ((dx != 0 || dy != 0) && dx * dx + dy * dy <= 4) {
            steps += (dy * side + dx) * 4 to exp(-(dx * dx + dy * dy) / 8f)
            shiftX += dx
            shiftY += dy
        }
        val offsets = IntArray(steps.size) { steps[it].first }
        val weights = FloatArray(steps.size) { steps[it].second }
        val source = pixels.copyOf()
        for (y in 0 until side) for (x in 0 until side) {
            val i = (y * side + x) * 4
            val r = source[i].toInt() and 0xFF
            val g = source[i + 1].toInt() and 0xFF
            val b = source[i + 2].toInt() and 0xFF
            var sr = r.toFloat()
            var sg = g.toFloat()
            var sb = b.toFloat()
            var sum = 1f
            val edge = x < 2 || y < 2 || x >= side - 2 || y >= side - 2
            for (k in offsets.indices) {
                if (edge && (x + shiftX[k] !in 0 until side || y + shiftY[k] !in 0 until side)) continue
                val j = i + offsets[k]
                val nr = source[j].toInt() and 0xFF
                val ng = source[j + 1].toInt() and 0xFF
                val nb = source[j + 2].toInt() and 0xFF
                val w = weights[k] * likeness[abs(nr - r) + abs(ng - g) + abs(nb - b)]
                sr += nr * w
                sg += ng * w
                sb += nb * w
                sum += w
            }
            pixels[i] = (sr / sum + 0.5f).toInt().toByte()
            pixels[i + 1] = (sg / sum + 0.5f).toInt().toByte()
            pixels[i + 2] = (sb / sum + 0.5f).toInt().toByte()
        }
    }

    /**
     * Com chuvisco, a rede do corpo erra bem menos que a de recorte. Cada corpo que ela vê é comparado com o recorte: o que está
     * pela metade é completado, e onde ela não vê ninguém nem por perto o recorte não inventa. Quem o recorte não viu de jeito
     * nenhum só entra se for a pessoa principal da foto.
     */
    fun keepBody(fine: FloatArray, side: Int, rough: FloatArray, faces: List<FoundFace>, noise: Float) {
        val weight = smooth(1.3f, 2.6f, noise)
        if (weight <= 0f) return
        val n = BODY_SIDE
        val reach = around(rough, n, 10)
        put(fine, side) { v, x, y -> minOf(v, 1f - weight * (1f - smooth(0.02f, 0.12f, read(reach, x, y)))) }
        val seen = MaskMath.resize(fine, side, n)
        val deep = around(rough, n, 8)
        val label = IntArray(PATCHES * PATCHES)
        val sizes = patches(deep, label)
        if (sizes.size < 2) return
        val biggest = faces.maxByOrNull { it.area }
        val owner = biggest?.let { label[(((it.eyeAy + it.eyeBy) / 2 * PATCHES).toInt().coerceIn(0, PATCHES - 1)) * PATCHES + ((it.eyeAx + it.eyeBx) / 2 * PATCHES).toInt().coerceIn(0, PATCHES - 1)] }?.takeIf { it > 0 }
            ?: sizes.indices.drop(1).maxByOrNull { sizes[it] } ?: return
        val inside = around(rough, n, 4)
        val scale = n / PATCHES
        val add = FloatArray(n * n)
        for (who in 1 until sizes.size) {
            if (sizes[who] < SMALLEST) continue
            var sum = 0f
            var count = 0
            for (y in 0 until n) for (x in 0 until n) if (deep[y * n + x] > DEEP && label[y / scale * PATCHES + x / scale] == who) {
                sum += seen[y * n + x]
                count++
            }
            val whole = sum / maxOf(1, count)
            if (who != owner && whole < 0.3f) continue
            val missing = (1f - smooth(0.93f, 0.985f, whole)) * weight
            if (missing <= 0f) continue
            for (py in 0 until PATCHES) for (px in 0 until PATCHES) {
                if (!near(label, px, py, who)) continue
                for (y in py * scale until (py + 1) * scale) for (x in px * scale until (px + 1) * scale) {
                    val i = y * n + x
                    add[i] = maxOf(add[i], smooth(0.55f, 0.95f, inside[i]) * missing)
                }
            }
        }
        put(fine, side) { v, x, y -> maxOf(v, read(add, x, y)) }
    }

    /**
     * A cabeça de quem foi recortado entra inteira: olhos e boca sempre, e o resto se faltar um pedaço dela. O rosto de alguém ao
     * fundo, que o recorte deixou de fora por bem, continua de fora.
     */
    fun keepHeads(fine: FloatArray, side: Int, rough: FloatArray, faces: List<FoundFace>) {
        if (faces.isEmpty()) return
        val n = BODY_SIDE
        val seen = MaskMath.resize(fine, side, n)
        val shapes = faces.map { HeadShape(it) }
        val shares = shapes.map { shape -> share(seen, shape.face) { x, y -> shape.fromFace(x, y) < 1f } }
        val main = shapes.indices.filter { shares[it] > HAS }.maxOfOrNull { faces[it].area } ?: 0f
        val inside by lazy { around(rough, n, 3) }
        val deep by lazy { around(rough, n, 7) }
        val close = around(rough, n, 8)
        val add = FloatArray(n * n)
        for ((k, shape) in shapes.withIndex()) {
            if (shares[k] <= HAS && !(faces[k].area >= 0.5f * main && overBody(seen, shape))) continue
            val left = ((shape.centerX - shape.wide) * n).toInt().coerceIn(0, n - 1)
            val right = ((shape.centerX + shape.wide) * n).toInt().coerceIn(0, n - 1)
            val top = ((shape.centerY - shape.high) * n).toInt().coerceIn(0, n - 1)
            val bottom = ((shape.face.bottom + shape.high * 0.1f) * n).toInt().coerceIn(0, n - 1)
            var sum = 0f
            var weight = 0f
            for (y in top..bottom) for (x in left..right) {
                val w = shape.head((x + 0.5f) / n, (y + 0.5f) / n)
                if (w <= 0f) continue
                val q = w * smooth(0.93f, 0.99f, deep[y * n + x])
                sum += q * seen[y * n + x]
                weight += q
            }
            val missing = if (weight < 1f) 0f else 1f - smooth(0.955f, 0.99f, sum / weight)
            for (y in top..bottom) for (x in left..right) {
                val i = y * n + x
                val fx = (x + 0.5f) / n
                val fy = (y + 0.5f) / n
                val face = (1f - smooth(0.85f, 1.15f, shape.fromFace(fx, fy))) * smooth(0.45f, 0.75f, close[i])
                val head = if (missing > 0f) shape.head(fx, fy) * smooth(0.6f, 0.95f, inside[i]) * missing else 0f
                add[i] = maxOf(add[i], face, head)
            }
        }
        put(fine, side) { v, x, y -> maxOf(v, read(add, x, y)) }
    }

    /** A forma do rosto e da cabeça em volta dele. */
    private class HeadShape(val face: FoundFace) {
        private val eyesX = (face.eyeAx + face.eyeBx) / 2
        private val eyesY = (face.eyeAy + face.eyeBy) / 2

        /** Dos olhos à boca. */
        val length = maxOf(hypot(face.mouthX - eyesX, face.mouthY - eyesY), 0.25f * (face.bottom - face.top))
        val middleX = (eyesX + face.mouthX) / 2
        val middleY = (eyesY + face.mouthY) / 2
        val span = maxOf(abs(face.eyeBx - face.eyeAx), 0.5f * length)
        val wide = face.right - face.left
        val high = (face.bottom - face.top) * 1.15f
        val centerX = (face.left + face.right) / 2
        val centerY = face.top + (face.bottom - face.top) * 0.35f

        /** A distância até o triângulo dos olhos e da boca: abaixo de 1, é rosto com certeza. */
        fun fromFace(x: Float, y: Float): Float {
            val a = side(face.eyeAx, face.eyeAy, face.eyeBx, face.eyeBy, x, y)
            val b = side(face.eyeBx, face.eyeBy, face.mouthX, face.mouthY, x, y)
            val c = side(face.mouthX, face.mouthY, face.eyeAx, face.eyeAy, x, y)
            if ((a >= 0 && b >= 0 && c >= 0) || (a <= 0 && b <= 0 && c <= 0)) return 0f
            val near = minOf(
                toLine(face.eyeAx, face.eyeAy, face.eyeBx, face.eyeBy, x, y),
                toLine(face.eyeBx, face.eyeBy, face.mouthX, face.mouthY, x, y),
                toLine(face.mouthX, face.mouthY, face.eyeAx, face.eyeAy, x, y),
            )
            return near / (length * 0.3f)
        }

        /** Quanto este ponto é cabeça, com cabelo, mas sem o pescoço nem os ombros. */
        fun head(x: Float, y: Float): Float {
            val tall = face.bottom - face.top
            return (1f - smooth(0.8f, 1f, hypot((x - centerX) / wide, (y - centerY) / high))) * (1f - smooth(face.bottom - 0.1f * tall, face.bottom + 0.05f * tall, y))
        }

        private fun side(ax: Float, ay: Float, bx: Float, by: Float, x: Float, y: Float) = (bx - ax) * (y - ay) - (by - ay) * (x - ax)

        private fun toLine(ax: Float, ay: Float, bx: Float, by: Float, x: Float, y: Float): Float {
            val dx = bx - ax
            val dy = by - ay
            val t = (((x - ax) * dx + (y - ay) * dy) / maxOf(dx * dx + dy * dy, 1e-9f)).coerceIn(0f, 1f)
            return hypot(x - ax - t * dx, y - ay - t * dy)
        }
    }

    /** Logo abaixo deste rosto há corpo recortado? */
    private fun overBody(seen: FloatArray, shape: HeadShape): Boolean {
        val y = shape.middleY + shape.length * 1.9f
        val n = BODY_SIDE
        var sum = 0f
        var count = 0
        for (py in ((y - shape.length * 0.4f) * n).toInt().coerceAtLeast(0)..((y + shape.length * 0.4f) * n).toInt().coerceAtMost(n - 1)) {
            for (px in ((shape.middleX - shape.span * 0.5f) * n).toInt().coerceAtLeast(0)..((shape.middleX + shape.span * 0.5f) * n).toInt().coerceAtMost(n - 1)) {
                sum += seen[py * n + px]
                count++
            }
        }
        return count > 0 && sum / count > 0.6f
    }

    private inline fun share(seen: FloatArray, face: FoundFace, counts: (Float, Float) -> Boolean): Float {
        val n = BODY_SIDE
        var sum = 0f
        var count = 0
        for (y in (face.top * n).toInt().coerceAtLeast(0)..(face.bottom * n).toInt().coerceAtMost(n - 1)) {
            for (x in (face.left * n).toInt().coerceAtLeast(0)..(face.right * n).toInt().coerceAtMost(n - 1)) if (counts((x + 0.5f) / n, (y + 0.5f) / n)) {
                sum += seen[y * n + x]
                count++
            }
        }
        return if (count == 0) 0f else sum / count
    }

    /** Separa os corpos que não se tocam. @return o tamanho de cada um; o primeiro é o fundo. */
    private fun patches(deep: FloatArray, label: IntArray): List<Int> {
        val scale = BODY_SIDE / PATCHES
        val body = BooleanArray(PATCHES * PATCHES) { i ->
            var count = 0
            for (y in 0 until scale) for (x in 0 until scale) if (deep[(i / PATCHES * scale + y) * BODY_SIDE + i % PATCHES * scale + x] > DEEP) count++
            count * 2 >= scale * scale
        }
        val sizes = arrayListOf(0)
        val queue = IntArray(body.size)
        for (start in body.indices) {
            if (!body[start] || label[start] != 0) continue
            val who = sizes.size
            var head = 0
            var tail = 0
            queue[tail++] = start
            label[start] = who
            while (head < tail) {
                val at = queue[head++]
                for (dy in -1..1) for (dx in -1..1) {
                    val x = at % PATCHES + dx
                    val y = at / PATCHES + dy
                    if (x !in 0 until PATCHES || y !in 0 until PATCHES) continue
                    val next = y * PATCHES + x
                    if (body[next] && label[next] == 0) {
                        label[next] = who
                        queue[tail++] = next
                    }
                }
            }
            sizes += tail
        }
        return sizes
    }

    private fun near(label: IntArray, px: Int, py: Int, who: Int): Boolean {
        for (y in maxOf(0, py - 2)..minOf(PATCHES - 1, py + 2)) for (x in maxOf(0, px - 2)..minOf(PATCHES - 1, px + 2)) if (label[y * PATCHES + x] == who) return true
        return false
    }

    /** Um mapa de [BODY_SIDE] lido em frações da imagem, com os pontos vizinhos misturados. */
    private fun read(map: FloatArray, x: Float, y: Float): Float {
        val n = BODY_SIDE
        val sx = (x * n - 0.5f).coerceIn(0f, n - 1.001f)
        val sy = (y * n - 0.5f).coerceIn(0f, n - 1.001f)
        val x0 = sx.toInt()
        val y0 = sy.toInt()
        val i = y0 * n + x0
        val top = map[i] + (map[i + 1] - map[i]) * (sx - x0)
        val bottom = map[i + n] + (map[i + n + 1] - map[i + n]) * (sx - x0)
        return top + (bottom - top) * (sy - y0)
    }

    private inline fun put(fine: FloatArray, side: Int, change: (Float, Float, Float) -> Float) {
        for (y in 0 until side) for (x in 0 until side) fine[y * side + x] = change(fine[y * side + x], (x + 0.5f) / side, (y + 0.5f) / side)
    }

    /** Abaixo disto, a imagem não tem chuvisco que atrapalhe. */
    private const val QUIET = 1f
    private const val BLOCKS = 16
    private const val PATCHES = 64
    private const val SMALLEST = 20
    private const val DEEP = 0.93f

    /** Quanto do rosto o recorte precisa ter visto para ele ser de quem está em foco. */
    private const val HAS = 0.35f
}
