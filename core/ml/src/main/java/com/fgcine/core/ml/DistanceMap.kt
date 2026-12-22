package com.fgcine.core.ml

import android.content.Context
import java.nio.ByteBuffer

/**
 * A que distância está cada coisa numa imagem quadrada, calculado de uma foto só. Os valores crescem com a proximidade, numa
 * escala que só vale dentro da mesma imagem.
 */
class DistanceMap(context: Context) : AutoCloseable {
    private val model = Models.open(context, "distancia.tflite")
    private val input = Models.floats(SIDE * SIDE * 3)
    private val output = Models.floats(SIDE * SIDE)

    /** @param rgba [side]×[side] pontos em RGBA, da linha de cima para a de baixo, com a cena em pé. */
    @Synchronized
    fun measure(rgba: ByteBuffer, side: Int): FloatArray {
        input.position(0)
        for (y in 0 until SIDE) {
            val sy = (y * side + side / 2) / SIDE
            for (x in 0 until SIDE) {
                val i = (sy * side + (x * side + side / 2) / SIDE) * 4
                for (c in 0..2) input.putFloat(((rgba.get(i + c).toInt() and 0xFF) / 255f - MEAN[c]) / SPREAD[c])
            }
        }
        input.position(0)
        output.position(0)
        model.run(input, output)
        output.position(0)
        return FloatArray(SIDE * SIDE) { output.float }
    }

    @Synchronized
    override fun close() = model.close()

    companion object {
        const val SIDE = 256
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val SPREAD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
