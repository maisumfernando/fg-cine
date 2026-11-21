package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Test

class TimecodeTest {
    @Test
    fun startsAtZero() {
        assertEquals("00:00:00:00", Timecode.format(0, 24))
    }

    @Test
    fun countsFramesWithinTheSecond() {
        assertEquals("00:00:00:12", Timecode.format(500_000_000, 24))
        assertEquals("00:00:01:00", Timecode.format(1_000_000_000, 24))
    }

    @Test
    fun exampleFromTheSpecification() {
        // HUD da seção 7.4: 00:03:12:08 a 24 fps.
        val ns = (3 * 60 + 12) * 1_000_000_000L + 8 * 1_000_000_000L / 24 + 1
        assertEquals("00:03:12:08", Timecode.format(ns, 24))
    }

    @Test
    fun hoursKeepCounting() {
        assertEquals("01:00:00:00", Timecode.format(3_600_000_000_000L, 30))
    }

    @Test
    fun negativeAndUnknownRateAreSafe() {
        assertEquals("00:00:00:00", Timecode.format(-5, 30))
        assertEquals("00:00:02:00", Timecode.format(2_000_000_000, 0))
    }
}
