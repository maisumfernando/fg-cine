package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSelectorTest {
    private val skip = FrameSelector.SKIP

    @Test
    fun halfTheFramesKeepTheirOwnTime() {
        val half = FrameSelector.oneIn(2)
        val taken = (0 until 12L).map { half.stampFor(it * 8_333_333) }.filter { it != skip }
        assertEquals((0 until 6L).map { it * 2 * 8_333_333 }, taken)
    }

    @Test
    fun timeLapseTakesOneFramePerIntervalAndPlaysAtTheChosenRate() {
        val lapse = FrameSelector.timeLapse(1_000_000_000L, 30)
        val taken = (0 until 300L).map { 5_000_000_000L + it * 33_366_700 }.map { lapse.stampFor(it) }.filter { it != skip }
        // Dez segundos de cena viram dez quadros, um terço de segundo de vídeo.
        assertTrue("${taken.size}", taken.size in 10..11)
        taken.zipWithNext().forEach { (a, b) -> assertEquals(1_000_000_000.0 / 30, (b - a).toDouble(), 1.0) }
    }

    @Test
    fun aSlowCameraDoesNotMakeTheLapseSlip() {
        val lapse = FrameSelector.timeLapse(100_000_000L, 30)
        // A câmera ficou 1 s sem entregar: a grade continua de onde estaria.
        val stamps = (0 until 30L).map { it * 33_333_333 } + (0 until 30L).map { 2_000_000_000L + it * 33_333_333 }
        val taken = stamps.count { lapse.stampFor(it) != skip }
        assertTrue("$taken", taken in 19..21)
    }
}
