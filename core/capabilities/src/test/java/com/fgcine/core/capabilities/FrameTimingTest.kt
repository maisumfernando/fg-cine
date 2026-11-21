package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.probe.FrameTiming
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameTimingTest {
    private fun steady(fps: Int, seconds: Int): LongArray {
        val step = 1_000_000_000L / fps
        return LongArray(fps * seconds) { it * step }
    }

    @Test
    fun steadyStreamMeasuresTheRealRate() {
        val stats = FrameTiming.analyze(steady(30, 3), 30.0)
        assertEquals(30.0, stats.measuredFps, 0.2)
        assertEquals(0, stats.gaps)
        assertEquals(33.3, stats.medianIntervalMs, 0.5)
    }

    @Test
    fun droppedFramesLowerTheRateAndCountAsGaps() {
        val timestamps = steady(30, 3).filterIndexed { i, _ -> i % 10 != 5 }.toLongArray()
        val stats = FrameTiming.analyze(timestamps, 30.0)
        assertEquals(27.0, stats.measuredFps, 0.5)
        assertEquals(8, stats.gaps)
        assertEquals(66.6, stats.maxIntervalMs, 0.5)
    }

    @Test
    fun firstFramesAreIgnored() {
        // Começo lento (ISP estabilizando) não pode contaminar a medida.
        val slowStart = longArrayOf(0, 100_000_000, 200_000_000)
        val rest = LongArray(90) { 300_000_000L + it * 33_333_333L }
        val stats = FrameTiming.analyze(slowStart + rest, 30.0)
        assertEquals(30.0, stats.measuredFps, 0.3)
    }

    @Test
    fun duplicateAndUnorderedTimestampsAreHandled() {
        val shuffled = steady(30, 2).toMutableList().apply { reverse(); addAll(take(5)) }.toLongArray()
        assertEquals(30.0, FrameTiming.analyze(shuffled, 30.0).measuredFps, 0.3)
    }

    @Test
    fun noFramesIsZeroNotACrash() {
        val stats = FrameTiming.analyze(LongArray(0), 30.0)
        assertEquals(0, stats.frames)
        assertEquals(0.0, stats.measuredFps, 0.0)
    }

    @Test
    fun coverageShowsAnEncoderThatFellBehind() {
        // Caso real do emulador: 43 quadros capturados, só 20 codificados.
        assertEquals(20.0 / 43.0, FrameTiming.coverage(43, 20), 1e-9)
        assertEquals(1.0, FrameTiming.coverage(90, 91), 0.0)
        assertEquals(0.0, FrameTiming.coverage(0, 0), 0.0)
    }

    @Test
    fun medianAndPercentile() {
        assertEquals(30L, FrameTiming.median(listOf(10L, 30L, 50L)))
        assertEquals(null, FrameTiming.median(emptyList()))
        assertEquals(95.0, FrameTiming.percentile95(List(101) { it.toDouble() }), 0.0)
    }

    @Test
    fun classificationBands() {
        assertEquals(TestStatus.OK, FrameTiming.classify(29.5, 30.0))
        assertEquals(TestStatus.LIMITADO, FrameTiming.classify(26.0, 30.0))
        // Caso real: 24 fps regulares pedindo 30, por calor. Limitado, não uma falha.
        assertEquals(TestStatus.LIMITADO, FrameTiming.classify(23.7, 30.0))
        assertEquals(TestStatus.FALHOU, FrameTiming.classify(10.0, 30.0))
        assertEquals(TestStatus.FALHOU, FrameTiming.classify(0.0, 30.0))
    }
}
