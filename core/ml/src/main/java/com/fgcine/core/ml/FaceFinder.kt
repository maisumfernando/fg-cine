package com.fgcine.core.ml

import android.content.Context
import kotlin.math.exp

/** Um rosto na imagem, tudo em frações dela: a caixa, os olhos e a boca. */
internal class FoundFace(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val eyeAx: Float,
    val eyeAy: Float,
    val eyeBx: Float,
    val eyeBy: Float,
    val mouthX: Float,
    val mouthY: Float,
) {
    val area: Float get() = (right - left) * (bottom - top)
}

/** Acha os rostos de uma imagem quadrada, até os que estão a alguns metros. Leva poucos milésimos de segundo. */
internal class FaceFinder(context: Context) : AutoCloseable {
    private val model = Models.open(context, "acha_rosto.tflite")
    private val input = Models.floats(SIDE * SIDE * 3)
    private val places = Models.floats(CELLS * CELLS * NUMBERS)
    private val scores = Models.floats(CELLS * CELLS)

    // A ordem das saídas depende de como o modelo foi gravado: vale a forma de cada uma.
    private val outputs: Map<Int, Any> = (0 until model.outputTensorCount).associateWith { if (model.getOutputTensor(it).shape().last() == NUMBERS) places else scores }

    /** @param pixels [side]×[side] pontos em RGBA, com as pessoas em pé. */
    fun find(pixels: ByteArray, side: Int): List<FoundFace> {
        input.position(0)
        MaskMath.sample(pixels, side, SIDE) { input.putFloat(it / 127.5f - 1f) }
        input.position(0)
        places.position(0)
        scores.position(0)
        model.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)
        places.position(0)
        scores.position(0)
        return gather(FloatArray(CELLS * CELLS * NUMBERS) { places.float }, FloatArray(CELLS * CELLS) { scores.float })
    }

    override fun close() = model.close()

    internal companion object {
        const val SIDE = 192
        const val CELLS = 48
        const val NUMBERS = 16
        private const val SURE = 0.5f
        private const val SAME = 0.3f

        /** Junta as respostas de cada casa da grade: as que falam do mesmo rosto viram uma só, pesadas pela certeza. */
        fun gather(places: FloatArray, scores: FloatArray): List<FoundFace> {
            fun x(cell: Int, k: Int) = places[cell * NUMBERS + k] / SIDE + (cell % CELLS + 0.5f) / CELLS
            fun y(cell: Int, k: Int) = places[cell * NUMBERS + k] / SIDE + (cell / CELLS + 0.5f) / CELLS
            fun box(cell: Int): FloatArray {
                val w = places[cell * NUMBERS + 2] / SIDE / 2
                val h = places[cell * NUMBERS + 3] / SIDE / 2
                return floatArrayOf(x(cell, 0) - w, y(cell, 1) - h, x(cell, 0) + w, y(cell, 1) + h)
            }
            fun sure(cell: Int) = 1f / (1f + exp(-scores[cell].coerceIn(-80f, 80f)))
            var left = scores.indices.filter { sure(it) > SURE }.sortedByDescending { scores[it] }
            val out = ArrayList<FoundFace>()
            while (left.isNotEmpty()) {
                val first = left[0]
                val main = box(first)
                val area = (main[2] - main[0]) * (main[3] - main[1])
                val (same, others) = left.partition { cell ->
                    val b = box(cell)
                    val shared = (minOf(b[2], main[2]) - maxOf(b[0], main[0])).coerceAtLeast(0f) * (minOf(b[3], main[3]) - maxOf(b[1], main[1])).coerceAtLeast(0f)
                    cell == first || shared / ((b[2] - b[0]) * (b[3] - b[1]) + area - shared) > SAME
                }
                val sum = FloatArray(4)
                var weight = 0f
                for (cell in same) {
                    val w = sure(cell)
                    val b = box(cell)
                    for (i in 0..3) sum[i] += b[i] * w
                    weight += w
                }
                out += FoundFace(sum[0] / weight, sum[1] / weight, sum[2] / weight, sum[3] / weight, x(first, 4), y(first, 5), x(first, 6), y(first, 7), x(first, 10), y(first, 11))
                left = others
            }
            return out
        }
    }
}
