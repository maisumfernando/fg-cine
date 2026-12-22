package com.fgcine.core.pipeline

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * Onde está a pessoa e a que distância está cada coisa, numa imagem quadrada, da linha de cima para a de baixo.
 * @param values [side]×[side] valores de 0 (fundo) a 1 (pessoa).
 * @param depth [DEPTH_SIDE]×[DEPTH_SIDE] valores que crescem com a proximidade, numa escala qualquer; nulo se não foi medida.
 */
class SubjectMask(val side: Int, val values: FloatArray, val hasPerson: Boolean, val depth: FloatArray? = null) {
    companion object {
        const val DEPTH_SIDE = 256
        fun nobody(side: Int) = SubjectMask(side, FloatArray(side * side), false)
    }
}

/** Contas com imagens quadradas de um valor por ponto, usadas pelo retrato. */
internal object Fields {
    /** A média de um quadrado de 2·[reach]+1 pontos em volta de cada um, com a borda repetida. */
    fun around(from: FloatArray, side: Int, reach: Int): FloatArray {
        val middle = FloatArray(from.size)
        val out = FloatArray(from.size)
        val n = 2 * reach + 1
        for (y in 0 until side) {
            val row = y * side
            var sum = 0f
            for (k in -reach..reach) sum += from[row + k.coerceIn(0, side - 1)]
            for (x in 0 until side) {
                middle[row + x] = sum / n
                sum += from[row + minOf(x + reach + 1, side - 1)] - from[row + maxOf(x - reach, 0)]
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

    /** O maior ([largest]) ou o menor valor num quadrado de 2·[reach]+1 pontos em volta. */
    fun extreme(from: FloatArray, side: Int, reach: Int, largest: Boolean): FloatArray {
        val middle = FloatArray(from.size)
        val out = FloatArray(from.size)
        for (y in 0 until side) for (x in 0 until side) {
            var v = from[y * side + x]
            for (u in maxOf(0, x - reach)..minOf(side - 1, x + reach)) from[y * side + u].let { if (largest == it > v) v = it }
            middle[y * side + x] = v
        }
        for (y in 0 until side) for (x in 0 until side) {
            var v = middle[y * side + x]
            for (u in maxOf(0, y - reach)..minOf(side - 1, y + reach)) middle[u * side + x].let { if (largest == it > v) v = it }
            out[y * side + x] = v
        }
        return out
    }

    fun resize(from: FloatArray, side: Int, to: Int): FloatArray {
        if (side == to) return from
        // Para baixo, a média do que cabe em cada ponto; para cima, a passagem suave entre vizinhos.
        val source = if (side > to) around(from, side, (side / to - 1).coerceAtLeast(0) / 2 + if (side % to != 0) 1 else 0) else from
        val out = FloatArray(to * to)
        val step = side.toFloat() / to
        for (y in 0 until to) for (x in 0 until to) out[y * to + x] = at(source, side, (x + 0.5f) * step - 0.5f, (y + 0.5f) * step - 0.5f)
        return out
    }

    /** O valor num ponto qualquer, entre os quatro mais próximos. */
    fun at(from: FloatArray, side: Int, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, side - 1f)
        val cy = y.coerceIn(0f, side - 1f)
        val x0 = cx.toInt().coerceAtMost(side - 2)
        val y0 = cy.toInt().coerceAtMost(side - 2)
        val fx = cx - x0
        val fy = cy - y0
        val i = y0 * side + x0
        val top = from[i] + (from[i + 1] - from[i]) * fx
        val bottom = from[i + side] + (from[i + side + 1] - from[i + side]) * fx
        return top + (bottom - top) * fy
    }

    /** Leva uma imagem pelo movimento de [MotionField]: cada ponto busca o valor onde ele estava. */
    fun carry(from: FloatArray, side: Int, motion: FloatArray): FloatArray {
        val out = FloatArray(from.size)
        val n = MotionField.BLOCKS
        // O centro do primeiro e do último bloco, em frações da imagem.
        val scale = (n - 1) / (1f - 2 * EDGE)
        for (y in 0 until side) {
            val v = (((y + 0.5f) / side - EDGE) * scale).coerceIn(0f, n - 1f)
            val y0 = v.toInt().coerceAtMost(n - 2)
            val fy = v - y0
            for (x in 0 until side) {
                val u = (((x + 0.5f) / side - EDGE) * scale).coerceIn(0f, n - 1f)
                val x0 = u.toInt().coerceAtMost(n - 2)
                val fx = u - x0
                val i = (y0 * n + x0) * 2
                val j = i + n * 2
                val dx = (motion[i] * (1 - fx) + motion[i + 2] * fx) * (1 - fy) + (motion[j] * (1 - fx) + motion[j + 2] * fx) * fy
                val dy = (motion[i + 1] * (1 - fx) + motion[i + 3] * fx) * (1 - fy) + (motion[j + 1] * (1 - fx) + motion[j + 3] * fx) * fy
                out[y * side + x] = at(from, side, x + dx * side, y + dy * side)
            }
        }
        return out
    }

    /** Meio bloco: onde fica o centro do primeiro, em frações de uma imagem de [PortraitTracker.GRAY_SIDE]. */
    const val EDGE = 8f / PortraitTracker.GRAY_SIDE

    fun smooth(from: Float, to: Float, value: Float): Float {
        val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Vira a imagem quadrada [quarters] quartos de volta para a direita. */
    fun turn(from: FloatArray, side: Int, quarters: Int): FloatArray {
        val q = ((quarters % 4) + 4) % 4
        if (q == 0) return from
        val out = FloatArray(from.size)
        val last = side - 1
        for (y in 0 until side) for (x in 0 until side) {
            val to = when (q) {
                1 -> x * side + (last - y)
                2 -> (last - y) * side + (last - x)
                else -> (last - x) * side + y
            }
            out[to] = from[y * side + x]
        }
        return out
    }
}

/**
 * Quanto cada lugar do fundo desfoca, de 0 a 1, pela distância até a pessoa: logo atrás dela pouco, no fim da cena tudo. É o
 * que uma lente de verdade faz, e o que faltava para o desfoque não parecer colado.
 */
internal object SpreadMap {
    const val SIDE = 128

    fun even(): FloatArray = FloatArray(SIDE * SIDE) { 1f }

    fun of(mask: SubjectMask): FloatArray {
        val depth = Fields.resize(mask.depth ?: return even(), SubjectMask.DEPTH_SIDE, SIDE)
        val person = Fields.resize(mask.values, mask.side, SIDE)
        // Perto do contorno a distância medida mistura a pessoa e o fundo: ali vale a do fundo mais afastado.
        val near = Fields.extreme(person, SIDE, MARGIN, largest = true)
        val body = ArrayList<Float>()
        val scene = ArrayList<Float>()
        for (i in depth.indices) {
            if (person[i] > 0.9f) body += depth[i]
            if (near[i] < 0.1f) scene += depth[i]
        }
        if (body.size < SIDE / 2 || scene.size < SIDE) return even()
        body.sort()
        scene.sort()
        val subject = body[body.size / 2]
        val far = scene[scene.size * 3 / 100]
        val range = (subject - far).coerceAtLeast(1e-3f)
        val weight = FloatArray(depth.size)
        val known = FloatArray(depth.size)
        for (i in depth.indices) {
            val t = (subject - depth[i]) / range
            // Atrás da pessoa, cresce depressa no começo; na frente dela também desfoca, um pouco menos.
            val blur = if (t >= 0f) t.coerceAtMost(1f).pow(0.7f) else (-t).coerceAtMost(1f) * 0.8f
            weight[i] = if (near[i] < 0.1f) 1f else 0f
            known[i] = (LEAST + (1f - LEAST) * blur) * weight[i]
        }
        // Atrás da pessoa vale a continuação do que há em volta.
        val value = FloatArray(depth.size)
        val total = FloatArray(depth.size)
        var share = 1f
        for (reach in intArrayOf(2, 6, 18, 50)) {
            val v = Fields.around(Fields.around(known, SIDE, reach), SIDE, reach)
            val w = Fields.around(Fields.around(weight, SIDE, reach), SIDE, reach)
            for (i in value.indices) {
                value[i] += v[i] * share
                total[i] += w[i] * share
            }
            share *= 0.05f
        }
        val out = FloatArray(depth.size) { i -> if (weight[i] > 0f) known[i] else value[i] / total[i].coerceAtLeast(1e-6f) }
        return Fields.around(out, SIDE, 1)
    }

    /** O que está à mesma distância da pessoa, mas não é ela, ainda desfoca um pouco. */
    private const val LEAST = 0.28f
    private const val MARGIN = 3
}

/**
 * Acompanha a pessoa de um recorte ao outro. O modelo leva alguns quadros para responder, e nesse tempo ela se mexe: cada
 * recorte é levado até o quadro de agora pelo movimento da imagem, e juntado com o anterior para a borda não tremer.
 */
class PortraitTracker {
    /**
     * Um recorte pronto.
     * @param gray a imagem em que ele foi feito, para medir o movimento desde então.
     * @param texture três valores por ponto (o recorte, o menor e o maior em volta), de 0 a 255.
     */
    class Track(val side: Int, val values: FloatArray, val gray: IntArray, val texture: ByteBuffer, val spread: ByteBuffer, val hasPerson: Boolean)

    private val motion = MotionField(GRAY_SIDE, GRAY_SIDE)
    private var last: Track? = null
    private var lastSpread: FloatArray? = null

    fun reset() {
        last = null
        lastSpread = null
    }

    /** Junta um recorte novo ao que já se sabia. @param gray a mesma imagem que o modelo viu, em [GRAY_SIDE] de lado. */
    fun add(mask: SubjectMask, gray: IntArray): Track {
        val before = last?.takeIf { it.side == mask.side && it.hasPerson && mask.hasPerson }
        val values = if (before == null) mask.values else blend(mask.values, mask.side, gray, before)
        val fresh = if (mask.hasPerson) SpreadMap.of(SubjectMask(mask.side, values, true, mask.depth)) else SpreadMap.even()
        val spread = lastSpread?.takeIf { before != null }?.let { old -> FloatArray(fresh.size) { old[it] + (fresh[it] - old[it]) * SPREAD_PACE } } ?: fresh
        lastSpread = spread
        return Track(mask.side, values, gray, pack(values, mask.side), bytes(spread), mask.hasPerson).also { last = it }
    }

    private fun blend(now: FloatArray, side: Int, gray: IntArray, before: Track): FloatArray {
        val field = motion.between(gray, before.gray)
        val carried = Fields.carry(before.values, side, field)
        val old = Fields.carry(FloatArray(before.gray.size) { before.gray[it].toFloat() }, GRAY_SIDE, field)
        val change = Fields.around(FloatArray(old.size) { abs(old[it] - gray[it]) }, GRAY_SIDE, 2)
        val step = GRAY_SIDE.toFloat() / side
        return FloatArray(now.size) { i ->
            val moved = Fields.at(change, GRAY_SIDE, (i % side + 0.5f) * step - 0.5f, (i / side + 0.5f) * step - 0.5f) / SAME_TONES
            // Onde a imagem é a mesma, o recorte também devia ser: pesa o anterior, e mais ainda onde o modelo hesita.
            val doubt = 1f - abs(2f * now[i] - 1f)
            val keep = exp(-moved * moved) * (STEADY + DOUBTFUL * doubt)
            now[i] + (carried[i] - now[i]) * keep
        }
    }

    companion object {
        /** O lado da imagem em cinza usada para medir o movimento. */
        const val GRAY_SIDE = 128
        private const val STEADY = 0.35f
        private const val DOUBTFUL = 0.3f
        private const val SAME_TONES = 6f
        private const val SPREAD_PACE = 0.35f

        /** O recorte como a GPU o recebe: em cada ponto, o valor, o menor e o maior dos vizinhos. */
        internal fun pack(values: FloatArray, side: Int): ByteBuffer {
            val low = Fields.extreme(values, side, 1, largest = false)
            val high = Fields.extreme(values, side, 1, largest = true)
            val out = ByteBuffer.allocateDirect(values.size * 3)
            for (i in values.indices) out.put(byte(values[i])).put(byte(low[i])).put(byte(high[i]))
            out.position(0)
            return out
        }

        internal fun bytes(values: FloatArray): ByteBuffer {
            val out = ByteBuffer.allocateDirect(values.size)
            for (v in values) out.put(byte(v))
            out.position(0)
            return out
        }

        private fun byte(v: Float): Byte = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
    }
}
