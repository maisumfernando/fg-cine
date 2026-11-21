package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateTimelineTest {
    private fun timeline(vararg rates: Int): RateTimeline {
        val out = RateTimeline()
        var frames = 0
        rates.forEachIndexed { index, rate ->
            frames += rate * 15
            out.add((index + 1) * 15, frames, 2, 40.0)
        }
        return out
    }

    @Test
    fun steadyClipHasNoChange() {
        assertTrue(timeline(24, 24, 24, 24).rateChanges().isEmpty())
    }

    @Test
    fun theDropMeasuredOnTheDeviceIsFound() {
        // Do relatório real: de 24 para 20 fps no meio da gravação.
        val changes = timeline(24, 24, 24, 20, 20, 20).rateChanges()
        assertEquals(listOf(RateChange(60, 24, 20)), changes)
    }

    @Test
    fun everyStepOfTheLadderIsFound() {
        val changes = timeline(30, 30, 27, 27, 24, 24, 20, 20).rateChanges()
        assertEquals(listOf(30 to 27, 27 to 24, 24 to 20), changes.map { it.fromFps to it.toFps })
    }

    @Test
    fun aSingleBadSampleIsNotAChange() {
        assertTrue(timeline(24, 24, 20, 24, 24).rateChanges().isEmpty())
    }

    @Test
    fun pointsCarryTheRateOfEachInterval() {
        val points = timeline(24, 20).points
        assertEquals(24.0, points[0].fps, 0.01)
        assertEquals(20.0, points[1].fps, 0.01)
        assertEquals(30, points[1].seconds)
    }

    @Test
    fun emptyIsSafe() {
        assertTrue(RateTimeline().rateChanges().isEmpty())
    }
}
