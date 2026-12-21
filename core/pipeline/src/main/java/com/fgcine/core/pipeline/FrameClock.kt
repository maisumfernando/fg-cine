package com.fgcine.core.pipeline

import kotlin.math.abs

/** O Android tem dois relógios (um conta o tempo em que o aparelho dorme, o outro não), e cada saída da câmera carimba num. */
object FrameClock {
    /**
     * @param frameNs o carimbo com que um quadro chegou.
     * @param sensorNs o carimbo de um quadro de agora, no relógio da câmera; zero se não se sabe.
     * @param bootMinusMonoNs quanto o relógio que conta o sono está à frente do outro.
     * @return quanto somar a [frameNs] para ele ficar no relógio da câmera.
     */
    fun shiftNs(frameNs: Long, sensorNs: Long, bootMinusMonoNs: Long): Long {
        if (sensorNs <= 0L || bootMinusMonoNs < SAME_CLOCK_NS) return 0L
        return listOf(0L, bootMinusMonoNs, -bootMinusMonoNs).minBy { abs(frameNs + it - sensorNs) }
    }

    private const val SAME_CLOCK_NS = 1_000_000L
}
