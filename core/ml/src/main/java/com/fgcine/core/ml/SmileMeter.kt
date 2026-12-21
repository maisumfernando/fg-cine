package com.fgcine.core.ml

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot

/** Quanto uma pessoa está sorrindo, pelos pontos da boca e dos olhos. Usar de uma thread só. */
class SmileMeter(context: Context) : AutoCloseable {
    private val model = Models.open(context, "rosto.tflite")
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder())
    private val points = ByteBuffer.allocateDirect(POINTS * 3 * 4).order(ByteOrder.nativeOrder())
    private val presence = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())

    /**
     * @param argb a imagem, linha por linha, com as pessoas em pé.
     * @param left e os outros lados: o rosto, em pontos da imagem.
     * @return de 0 (sério) a 1 (sorriso aberto), ou nulo se ali não há um rosto de frente.
     */
    fun measure(argb: IntArray, width: Int, height: Int, left: Float, top: Float, right: Float, bottom: Float): Float? {
        // O modelo espera o rosto com uma margem em volta, num quadrado.
        val centerX = (left + right) / 2
        val centerY = (top + bottom) / 2
        val side = maxOf(right - left, bottom - top) * MARGIN
        if (side < MIN_FACE) return null
        input.position(0)
        for (y in 0 until SIDE) {
            val sy = (centerY - side / 2 + side * (y + 0.5f) / SIDE).toInt().coerceIn(0, height - 1)
            for (x in 0 until SIDE) {
                val sx = (centerX - side / 2 + side * (x + 0.5f) / SIDE).toInt().coerceIn(0, width - 1)
                val p = argb[sy * width + sx]
                input.putFloat(((p shr 16) and 0xFF) / 255f)
                input.putFloat(((p shr 8) and 0xFF) / 255f)
                input.putFloat((p and 0xFF) / 255f)
            }
        }
        input.position(0)
        points.position(0)
        presence.position(0)
        model.runForMultipleInputsOutputs(arrayOf<Any>(input), mapOf(0 to points, 1 to presence))
        presence.position(0)
        if (presence.float < MIN_PRESENCE) return null
        return SmileRule.score { index -> points.getFloat(index * 12) to points.getFloat(index * 12 + 4) }
    }

    override fun close() = model.close()

    private companion object {
        const val SIDE = 192
        const val POINTS = 468
        const val MARGIN = 1.5f
        const val MIN_FACE = 48f
        const val MIN_PRESENCE = 4f
    }
}

/** A conta do sorriso, separada do modelo para poder ser conferida sozinha. */
internal object SmileRule {
    private const val MOUTH_LEFT = 61
    private const val MOUTH_RIGHT = 291
    private const val LIP_TOP = 13
    private const val LIP_BOTTOM = 14
    private const val EYE_LEFT = 33
    private const val EYE_RIGHT = 263

    /** Boca mais larga e cantos mais altos que o meio dos lábios, os dois medidos pela distância entre os olhos. */
    fun score(point: (Int) -> Pair<Float, Float>): Float {
        val a = point(EYE_LEFT)
        val b = point(EYE_RIGHT)
        val eyes = hypot(b.first - a.first, b.second - a.second)
        if (eyes < 1f) return 0f
        val left = point(MOUTH_LEFT)
        val right = point(MOUTH_RIGHT)
        val top = point(LIP_TOP)
        val bottom = point(LIP_BOTTOM)
        val width = hypot(right.first - left.first, right.second - left.second) / eyes
        // A cabeça pode estar inclinada: a altura é medida para fora da linha dos olhos.
        val upX = (b.second - a.second) / eyes
        val upY = -(b.first - a.first) / eyes
        val cornersX = (left.first + right.first) / 2 - (top.first + bottom.first) / 2
        val cornersY = (left.second + right.second) / 2 - (top.second + bottom.second) / 2
        val lift = (cornersX * upX + cornersY * upY) / eyes
        return ((width - NEUTRAL_WIDTH) / WIDTH_RANGE).coerceIn(0f, 1f) * 0.5f + (lift / LIFT_RANGE).coerceIn(0f, 1f) * 0.5f
    }

    private const val NEUTRAL_WIDTH = 0.55f
    private const val WIDTH_RANGE = 0.12f
    private const val LIFT_RANGE = 0.06f
}
