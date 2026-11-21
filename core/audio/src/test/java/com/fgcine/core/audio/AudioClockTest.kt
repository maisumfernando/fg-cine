package com.fgcine.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioClockTest {
    private val rate = 48_000

    @Test
    fun usesTheSystemTimestampWhenThereIsOne() {
        val clock = AudioClock(rate)
        // O frame 48000 foi capturado no instante 10 s; o bloco começa no frame 96000, um segundo depois.
        val pts = clock.ptsUs(10_000_000_000L, 48_000L, 96_000L, 1_024, nowNs = 99_000_000_000L)
        assertEquals(11_000_000L, pts)
    }

    @Test
    fun withoutATimestampTheBlockJustEnded() {
        val clock = AudioClock(rate)
        val pts = clock.ptsUs(null, null, 0L, 480, nowNs = 5_000_000_000L)
        assertEquals(4_990_000L, pts)
    }

    @Test
    fun timeNeverGoesBackward() {
        val clock = AudioClock(rate)
        val first = clock.ptsUs(10_000_000_000L, 0L, 0L, 1_024, 0L)
        val second = clock.ptsUs(9_000_000_000L, 0L, 1_024L, 1_024, 0L)
        assertTrue(second > first)
    }

    @Test
    fun blocksFollowTheSampleRate() {
        val clock = AudioClock(rate)
        val first = clock.ptsUs(1_000_000_000L, 0L, 0L, 1_024, 0L)
        val second = clock.ptsUs(1_000_000_000L, 0L, 1_024L, 1_024, 0L)
        assertEquals(21_333L, second - first)
    }

    @Test
    fun noDriftAfterThirtyMinutes() {
        // Meta da seção 24: erro menor que 1 quadro ao fim de 30 minutos.
        val clock = AudioClock(rate)
        val frames = rate * 60L * 30L
        val pts = clock.ptsUs(0L, 0L, frames, 1_024, 0L)
        assertEquals(1_800_000_000L, pts)
    }
}
