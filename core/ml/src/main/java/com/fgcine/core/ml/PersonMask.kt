package com.fgcine.core.ml

import android.content.Context
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer

/**
 * Onde está a pessoa numa imagem quadrada. Três redes trabalham juntas: uma de recorte, que enxerga até os fios de cabelo mas às
 * vezes deixa escapar um pedaço da pessoa; uma pequena, que quase não erra o corpo mas tem a borda grossa; e uma que acha os
 * rostos. A borda é sempre da primeira, e as outras duas garantem que o meio do corpo e a cabeça nunca fiquem de fora. Em imagem
 * com chuvisco, em que a de recorte se perde, o chuvisco sai antes e a do corpo ganha mais voz.
 */
class PersonMask(private val context: Context) : AutoCloseable {
    private val body = Models.open(context, "pessoa.tflite")
    private val bodyInput = Models.floats(BODY_SIDE * BODY_SIDE * 3)
    private val bodyOutput = Models.floats(BODY_SIDE * BODY_SIDE)

    // Sem ela, o recorte ainda funciona.
    private val faces = runCatching { FaceFinder(context) }.getOrNull()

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
        val noise = CutGuard.noise(pixels, side)
        CutGuard.calm(pixels, side, noise)
        active.input.position(0)
        for (i in 0 until side * side) for (c in 0..2) active.input.putFloat((pixels[i * 4 + c].toInt() and 0xFF) / 127.5f - 1f)
        active.input.position(0)
        active.output.position(0)
        active.model.run(active.input, active.output)
        active.output.position(0)
        val fine = FloatArray(side * side) { active.output.float.coerceIn(0f, 1f) }
        val rough = roughBody(pixels, side)
        val found = faces?.let { runCatching { it.find(pixels, side) }.getOrNull() }.orEmpty()
        MaskMath.fillBody(fine, side, rough, BODY_SIDE)
        CutGuard.keepBody(fine, side, rough, found, noise)
        CutGuard.keepHeads(fine, side, rough, found)
        lastMs = SystemClock.elapsedRealtime() - since
        return Result(fine, fine.average().toFloat())
    }

    private fun roughBody(pixels: ByteArray, side: Int): FloatArray {
        bodyInput.position(0)
        MaskMath.sample(pixels, side, BODY_SIDE) { bodyInput.putFloat(it / 255f) }
        bodyInput.position(0)
        bodyOutput.position(0)
        body.run(bodyInput, bodyOutput)
        bodyOutput.position(0)
        return FloatArray(BODY_SIDE * BODY_SIDE) { bodyOutput.float.coerceIn(0f, 1f) }
    }

    @Synchronized
    override fun close() {
        body.close()
        faces?.close()
        cutter?.model?.close()
        cutter = null
    }

    companion object {
        /** Os dois tamanhos do recorte: o do visor e o das fotos, que também serve ao visor num celular rápido. */
        const val QUICK = 256
        const val FINE = 384
        private const val BODY_SIDE = MaskMath.BODY_SIDE
        private const val MIN_COVERAGE = 0.012f
    }
}
