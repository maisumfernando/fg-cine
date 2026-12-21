package com.fgcine.core.ml

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Onde está a pessoa numa imagem de [SIDE] de lado. Usar de uma thread só.
 */
class PersonMask(context: Context) : AutoCloseable {
    private val model = Models.open(context, "pessoa.tflite")
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(SIDE * SIDE * 4).order(ByteOrder.nativeOrder())
    private var previous: FloatArray? = null

    /** @param coverage quanto da imagem é pessoa, de 0 a 1. */
    class Result(val values: ByteBuffer, val coverage: Float) {
        val hasPerson: Boolean get() = coverage > MIN_COVERAGE
    }

    /**
     * @param rgba [SIDE]×[SIDE] pontos em RGBA, da linha de cima para a de baixo, com a pessoa em pé.
     * @param live quadros seguidos do visor: a borda de um é suavizada com a do anterior, para não tremer.
     */
    fun find(rgba: ByteBuffer, live: Boolean): Result {
        input.position(0)
        for (i in 0 until SIDE * SIDE) {
            input.putFloat((rgba.get(i * 4).toInt() and 0xFF) / 255f)
            input.putFloat((rgba.get(i * 4 + 1).toInt() and 0xFF) / 255f)
            input.putFloat((rgba.get(i * 4 + 2).toInt() and 0xFF) / 255f)
        }
        input.position(0)
        output.position(0)
        model.run(input, output)
        output.position(0)
        val now = FloatArray(SIDE * SIDE) { output.float.coerceIn(0f, 1f) }
        val before = previous
        if (live && before != null) {
            // Onde o modelo tem certeza, vale o quadro de agora; onde hesita (cabelo, borda), pesa o anterior.
            for (i in now.indices) now[i] += (before[i] - now[i]) * STEADINESS * (1f - abs(2f * now[i] - 1f))
        }
        previous = if (live) now else null
        val values = ByteBuffer.allocateDirect(SIDE * SIDE)
        var total = 0f
        for (value in now) {
            total += value
            values.put((value * 255f + 0.5f).toInt().toByte())
        }
        values.position(0)
        return Result(values, total / now.size)
    }

    override fun close() = model.close()

    companion object {
        const val SIDE = 256
        private const val STEADINESS = 0.75f
        private const val MIN_COVERAGE = 0.012f
    }
}
