package com.fgcine.core.capabilities.probe

import com.fgcine.core.capabilities.model.TestStatus

data class FrameTimingStats(
    val frames: Int,
    val measuredFps: Double,
    val medianIntervalMs: Double,
    val p95IntervalMs: Double,
    val maxIntervalMs: Double,
    val gaps: Int,
)

/** Mede a taxa real a partir dos carimbos de tempo, nunca a partir do que foi pedido. */
object FrameTiming {
    private const val TOLERANCE_OK = 0.97
    private const val TOLERANCE_LIMITED = 0.50

    /** @param skipInitialMs descarta o começo da sessão, em que o ISP ainda está estabilizando. */
    fun analyze(timestampsNs: LongArray, expectedFps: Double, skipInitialMs: Long = 300): FrameTimingStats {
        val sorted = timestampsNs.distinct().sorted()
        if (sorted.isEmpty()) return FrameTimingStats(0, 0.0, 0.0, 0.0, 0.0, 0)
        val cutoff = sorted.first() + skipInitialMs * 1_000_000
        val window = sorted.filter { it >= cutoff }.ifEmpty { sorted }
        if (window.size < 2) return FrameTimingStats(window.size, 0.0, 0.0, 0.0, 0.0, 0)

        val intervalsMs = DoubleArray(window.size - 1) { (window[it + 1] - window[it]) / 1_000_000.0 }
        val spanSeconds = (window.last() - window.first()) / 1_000_000_000.0
        val fps = if (spanSeconds > 0) (window.size - 1) / spanSeconds else 0.0
        val ordered = intervalsMs.sorted()
        // Comparado com o ritmo real: uma taxa menor e regular não é salto, é só outra taxa.
        val median = percentile(ordered, 0.5)
        val gapLimitMs = maxOf(if (expectedFps > 0) 1_500.0 / expectedFps else 0.0, median * 1.5)
        return FrameTimingStats(
            frames = window.size,
            measuredFps = fps,
            medianIntervalMs = median,
            p95IntervalMs = percentile(ordered, 0.95),
            maxIntervalMs = ordered.last(),
            gaps = intervalsMs.count { it > gapLimitMs },
        )
    }

    fun median(values: List<Long>): Long? = values.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    fun percentile95(values: List<Double>): Double = percentile(values.sorted(), 0.95)

    /** Quanto do que a câmera capturou chegou ao codificador, de 0 a 1. */
    fun coverage(captured: Int, encoded: Int): Double =
        if (captured <= 0) 0.0 else (encoded.toDouble() / captured).coerceAtMost(1.0)

    fun classify(measuredFps: Double, targetFps: Double): TestStatus = when {
        measuredFps <= 0.0 -> TestStatus.FALHOU
        measuredFps >= targetFps * TOLERANCE_OK -> TestStatus.OK
        measuredFps >= targetFps * TOLERANCE_LIMITED -> TestStatus.LIMITADO
        else -> TestStatus.FALHOU
    }

    private fun percentile(ordered: List<Double>, p: Double): Double {
        if (ordered.isEmpty()) return 0.0
        val index = ((ordered.size - 1) * p).toInt().coerceIn(0, ordered.size - 1)
        return ordered[index]
    }
}
