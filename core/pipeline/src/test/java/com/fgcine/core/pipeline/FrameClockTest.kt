package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameClockTest {
    private val hour = 3_600_000_000_000L

    @Test
    fun aFrameStampedInTheOtherClockIsBroughtToTheCameraClock() {
        // O aparelho dormiu três horas: os dois relógios estão a três horas um do outro.
        val slept = 3 * hour
        val sensor = 10 * hour
        assertEquals(slept, FrameClock.shiftNs(sensor - slept + 16_000_000, sensor, slept))
        assertEquals(-slept, FrameClock.shiftNs(sensor + slept - 8_000_000, sensor, slept))
        assertEquals(0L, FrameClock.shiftNs(sensor - 40_000_000, sensor, slept))
    }

    @Test
    fun withoutAReferenceNothingMoves() {
        assertEquals(0L, FrameClock.shiftNs(5 * hour, 0L, hour))
        // Nunca dormiu: tanto faz o relógio.
        assertEquals(0L, FrameClock.shiftNs(5 * hour, 5 * hour, 3_000L))
    }
}
