package com.fgcine.core.pipeline

import kotlin.math.abs
import kotlin.math.roundToInt

/** Um ponto da linha do tempo de um clipe. */
data class TimelinePoint(
    val seconds: Int,
    val frames: Int,
    val fps: Double,
    val thermalStatus: Int,
    val batteryTempC: Double?,
)

/** Uma mudança de taxa durante o clipe. */
data class RateChange(val atSeconds: Int, val fromFps: Int, val toFps: Int)

/**
 * Taxa ao longo do clipe. A média sozinha esconde o que importa: no teste real, 21,3 fps de média
 * eram cerca de 3 minutos a 24 fps e o resto a 20, com o aparelho esquentando.
 */
class RateTimeline {
    private val samples = ArrayList<TimelinePoint>()

    val points: List<TimelinePoint> get() = samples.toList()

    fun add(seconds: Int, frames: Int, thermalStatus: Int, batteryTempC: Double?) {
        val previous = samples.lastOrNull()
        val span = seconds - (previous?.seconds ?: 0)
        val fps = if (span > 0) (frames - (previous?.frames ?: 0)).toDouble() / span else 0.0
        samples += TimelinePoint(seconds, frames, fps, thermalStatus, batteryTempC)
    }

    /** Mudanças de pelo menos 1 fps que se mantêm no ponto seguinte: oscilação passageira não conta. */
    fun rateChanges(): List<RateChange> {
        val changes = ArrayList<RateChange>()
        var current = samples.firstOrNull()?.fps?.roundToInt() ?: return changes
        for (i in samples.indices) {
            val rate = samples[i].fps
            if (abs(rate - current) < MIN_CHANGE_FPS) continue
            val next = samples.getOrNull(i + 1)?.fps
            val settled = next == null || abs(next - rate) < MIN_CHANGE_FPS
            if (settled) {
                changes += RateChange(samples[i].seconds, current, rate.roundToInt())
                current = rate.roundToInt()
            }
        }
        return changes
    }

    private companion object {
        const val MIN_CHANGE_FPS = 1.0
    }
}
