package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class HalfAutoExposureTest {
    private val loop = HalfAutoExposure(50..6_400, 10_000L..1_000_000_000L)

    /** Uma cena: quanto de luz ela tem, e o brilho que sai com um ISO e um obturador. */
    private fun brightness(scene: Double, iso: Int, exposureNs: Long) = (scene * iso * exposureNs / 1e9).coerceIn(0.0, 1.0).pow(1 / 2.2).toFloat()

    @Test
    fun theIsoSettlesOnTheBrightnessTheCameraHadChosen() {
        loop.startFrom(0.4f)
        var iso = 100
        repeat(30) { loop.nextIso(brightness(0.05, iso, 20_000_000), iso, 0f)?.let { iso = it } }
        assertEquals(0.4f, brightness(0.05, iso, 20_000_000), 0.02f)
        assertNull(loop.nextIso(brightness(0.05, iso, 20_000_000), iso, 0f))
    }

    @Test
    fun exposureCompensationMovesTheTarget() {
        loop.startFrom(0.4f)
        var iso = 400
        repeat(40) { loop.nextIso(brightness(0.05, iso, 20_000_000), iso, 1f)?.let { iso = it } }
        assertTrue(brightness(0.05, iso, 20_000_000) > 0.5f)
    }

    @Test
    fun theShutterNeverOutlastsTheFrame() {
        loop.startFrom(0.42f)
        var exposure = 5_000_000L
        repeat(40) { loop.nextExposure(brightness(0.0001, 100, exposure), exposure, 0f, 33_333_333L)?.let { exposure = it } }
        assertTrue("$exposure", exposure in 32_000_000L..33_333_333L)
    }
}
