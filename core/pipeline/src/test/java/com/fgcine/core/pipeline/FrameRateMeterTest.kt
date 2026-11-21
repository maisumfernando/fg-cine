package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateMeterTest {
    private val step = 1_000_000_000L / 30

    @Test
    fun measuresSteadyRate() {
        val meter = FrameRateMeter()
        repeat(90) { meter.add(it * step, 30) }
        assertEquals(30.0, meter.recentFps(), 0.5)
        assertEquals(30.0, meter.averageFps(), 0.1)
        assertEquals(90, meter.frames)
        assertEquals(0, meter.gaps)
    }

    @Test
    fun theFrameRateDropMeasuredOnTheDeviceIsVisible() {
        // No Pura 80 Pro os quadros passaram a vir a cada 37 ms: 27 fps, sem saltos.
        val meter = FrameRateMeter()
        repeat(60) { meter.add(it * 37_037_037L, 30) }
        assertEquals(27.0, meter.recentFps(), 0.3)
        assertEquals(0, meter.gaps)
    }

    @Test
    fun missingFramesCountAsGaps() {
        val meter = FrameRateMeter()
        repeat(30) { if (it != 15) meter.add(it * step, 30) }
        assertEquals(1, meter.gaps)
        assertEquals(29, meter.frames)
    }

    @Test
    fun aSteadyLowerRateIsNotAGap() {
        // Caso real: 30 fps pedidos, 20 entregues pelo aparelho quente. Nenhum quadro se perdeu.
        val meter = FrameRateMeter()
        repeat(600) { meter.add(it * 50_000_000L, 30) }
        assertEquals(0, meter.gaps)
        assertEquals(20.0, meter.averageFps(), 0.1)
    }

    @Test
    fun aRateChangeInTheMiddleIsNotAGapButALostFrameStillIs() {
        val meter = FrameRateMeter()
        var t = 0L
        repeat(240) {
            meter.add(t, 24)
            t += 41_666_667L
        }
        repeat(200) {
            meter.add(t, 24)
            t += 50_000_000L
        }
        assertEquals(0, meter.gaps)
        t += 100_000_000L
        meter.add(t, 24)
        assertEquals(1, meter.gaps)
    }

    @Test
    fun repeatedOrOlderTimestampsAreIgnored() {
        val meter = FrameRateMeter()
        meter.add(1_000, 30)
        meter.add(1_000, 30)
        meter.add(500, 30)
        assertEquals(1, meter.frames)
    }

    @Test
    fun recentRateFollowsAChangeWhileTheAverageRemembers() {
        val meter = FrameRateMeter(windowNs = 1_000_000_000L)
        var t = 0L
        repeat(120) {
            meter.add(t, 30)
            t += step
        }
        repeat(60) {
            meter.add(t, 30)
            t += 37_037_037L
        }
        assertEquals(27.0, meter.recentFps(), 0.5)
        assertEquals(29.0, meter.averageFps(), 1.0)
    }

    @Test
    fun emptyIsZeroAndResetClears() {
        val meter = FrameRateMeter()
        assertEquals(0.0, meter.recentFps(), 0.0)
        meter.add(0, 30)
        meter.add(step, 30)
        meter.reset()
        assertEquals(0, meter.frames)
        assertEquals(0.0, meter.averageFps(), 0.0)
    }
}
