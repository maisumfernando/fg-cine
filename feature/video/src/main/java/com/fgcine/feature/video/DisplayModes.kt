package com.fgcine.feature.video

import kotlin.math.abs
import kotlin.math.roundToInt

/** Escolhe a taxa de atualização da tela para o visor. */
object DisplayModes {
    /** @return o id do modo, ou null se nenhum modo alcança o mínimo. */
    fun lowestAtLeast(modes: List<Pair<Int, Float>>, minHz: Float): Int? =
        modes.filter { it.second >= minHz - 0.5f }.minByOrNull { it.second }?.first

    /**
     * A menor taxa da tela que seja múltipla da taxa da câmera: cada quadro fica o mesmo tempo na tela.
     * A 24 fps numa tela de 60 Hz os quadros alternam 3 e 2 atualizações e o movimento treme; a 72 Hz
     * todos ficam 3. Sem múltiplo disponível, ao menos o dobro da câmera, onde a irregularidade some mais.
     */
    fun forCamera(modes: List<Pair<Int, Float>>, cameraFps: Int, minHz: Float): Int? {
        if (cameraFps <= 0) return lowestAtLeast(modes, minHz)
        val multiples = modes.filter { (_, hz) ->
            val times = hz / cameraFps
            hz >= minHz - 0.5f && times >= 0.99f && abs(times - times.roundToInt()) < 0.02f
        }
        return multiples.minByOrNull { it.second }?.first ?: lowestAtLeast(modes, maxOf(minHz, cameraFps * 2f))
    }
}
