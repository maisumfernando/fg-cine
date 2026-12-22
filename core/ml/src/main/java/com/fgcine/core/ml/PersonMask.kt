package com.fgcine.core.ml

import android.content.Context
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer

/**
 * Onde está a pessoa numa imagem quadrada. Duas redes trabalham juntas: uma pequena, que quase não erra o corpo mas tem a
 * borda grossa, e uma de recorte, que enxerga até os fios de cabelo mas às vezes deixa escapar um pedaço do meio. O meio da
 * primeira tapa os buracos da segunda.
 */
class PersonMask(private val context: Context) : AutoCloseable {
    private val body = Models.open(context, "pessoa.tflite")
    private val bodyInput = Models.floats(BODY_SIDE * BODY_SIDE * 3)
    private val bodyOutput = Models.floats(BODY_SIDE * BODY_SIDE)

    private class Cutter(val side: Int, val model: Interpreter) {
        val input = Models.floats(side * side * 3)
        val output = Models.floats(side * side)
    }

    private var cutter: Cutter? = null

    /** Quanto a última imagem levou, em milissegundos. */
    var lastMs = 0L
        private set

    /** @param coverage quanto da imagem é pessoa, de 0 a 1. */
    class Result(val values: FloatArray, val coverage: Float) {
        val hasPerson: Boolean get() = coverage > MIN_COVERAGE
    }

    private fun cutterFor(side: Int, threads: Int): Cutter {
        cutter?.let { if (it.side == side) return it else it.model.close() }
        return Cutter(side, Models.open(context, "recorte_$side.tflite", threads)).also { cutter = it }
    }

    /**
     * @param rgba [side]×[side] pontos em RGBA, da linha de cima para a de baixo, com a pessoa em pé.
     * @param side [QUICK] ou [FINE].
     */
    @Synchronized
    fun find(rgba: ByteBuffer, side: Int, threads: Int = 2): Result {
        val since = SystemClock.elapsedRealtime()
        val active = cutterFor(side, threads)
        val pixels = ByteArray(side * side * 4)
        rgba.position(0)
        rgba.get(pixels)
        active.input.position(0)
        for (i in 0 until side * side) for (c in 0..2) active.input.putFloat((pixels[i * 4 + c].toInt() and 0xFF) / 127.5f - 1f)
        active.input.position(0)
        active.output.position(0)
        active.model.run(active.input, active.output)
        active.output.position(0)
        val fine = FloatArray(side * side) { active.output.float.coerceIn(0f, 1f) }
        val rough = roughBody(pixels, side)
        MaskMath.fillBody(fine, side, rough, BODY_SIDE)
        lastMs = SystemClock.elapsedRealtime() - since
        return Result(fine, fine.average().toFloat())
    }

    private fun roughBody(pixels: ByteArray, side: Int): FloatArray {
        bodyInput.position(0)
        val step = side.toFloat() / BODY_SIDE
        for (y in 0 until BODY_SIDE) {
            val sy = ((y + 0.5f) * step - 0.5f).coerceIn(0f, side - 1.001f)
            val y0 = sy.toInt()
            val fy = sy - y0
            for (x in 0 until BODY_SIDE) {
                val sx = ((x + 0.5f) * step - 0.5f).coerceIn(0f, side - 1.001f)
                val x0 = sx.toInt()
                val fx = sx - x0
                val i = (y0 * side + x0) * 4
                val j = i + if (y0 + 1 < side) side * 4 else 0
                val right = if (x0 + 1 < side) 4 else 0
                for (c in 0..2) {
                    fun p(k: Int) = (pixels[k + c].toInt() and 0xFF).toFloat()
                    val top = p(i) + (p(i + right) - p(i)) * fx
                    val bottom = p(j) + (p(j + right) - p(j)) * fx
                    bodyInput.putFloat((top + (bottom - top) * fy) / 255f)
                }
            }
        }
        bodyInput.position(0)
        bodyOutput.position(0)
        body.run(bodyInput, bodyOutput)
        bodyOutput.position(0)
        return FloatArray(BODY_SIDE * BODY_SIDE) { bodyOutput.float.coerceIn(0f, 1f) }
    }

    @Synchronized
    override fun close() {
        body.close()
        cutter?.model?.close()
        cutter = null
    }

    companion object {
        /** Os dois tamanhos do recorte: o do visor e o das fotos, que também serve ao visor num celular rápido. */
        const val QUICK = 256
        const val FINE = 384
        private const val BODY_SIDE = 256
        private const val MIN_COVERAGE = 0.012f
    }
}

/** As contas do recorte, separadas dos modelos para poderem ser conferidas sozinhas. */
internal object MaskMath {
    private fun smooth(from: Float, to: Float, v: Float): Float {
        val t = ((v - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** A média de um quadrado em volta, com a borda repetida. */
    private fun around(from: FloatArray, side: Int, reach: Int): FloatArray {
        val middle = FloatArray(from.size)
        val out = FloatArray(from.size)
        val n = 2 * reach + 1
        for (y in 0 until side) {
            var sum = 0f
            for (k in -reach..reach) sum += from[y * side + k.coerceIn(0, side - 1)]
            for (x in 0 until side) {
                middle[y * side + x] = sum / n
                sum += from[y * side + minOf(x + reach + 1, side - 1)] - from[y * side + maxOf(x - reach, 0)]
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

    /**
     * Tapa no recorte [fine] os buracos que ficam no meio do corpo [rough], longe da borda dele. Só onde o recorte já vê
     * pessoa em volta: um desconhecido ao fundo, que a rede do corpo também acha, não entra.
     */
    fun fillBody(fine: FloatArray, side: Int, rough: FloatArray, roughSide: Int) {
        // Bem dentro do corpo, a média de um quadrado grande continua perto de 1.
        val inside = around(rough, roughSide, INSIDE)
        val company = around(fine, side, (COMPANY * side).toInt())
        val step = roughSide.toFloat() / side
        for (y in 0 until side) {
            val ry = ((y + 0.5f) * step).toInt().coerceIn(0, roughSide - 1)
            for (x in 0 until side) {
                val i = y * side + x
                if (fine[i] > 0.98f) continue
                val core = smooth(0.90f, 0.985f, inside[ry * roughSide + ((x + 0.5f) * step).toInt().coerceIn(0, roughSide - 1)])
                if (core <= 0f) continue
                fine[i] = maxOf(fine[i], core * smooth(0.40f, 0.65f, company[i]))
            }
        }
    }

    private const val INSIDE = 8
    private const val COMPANY = 0.1f
}
