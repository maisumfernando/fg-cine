package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProScalesTest {
    private val sensor = 25_000L..500_000_000L

    @Test
    fun isoStaysInsideWhatTheSensorHas() {
        val scale = ProScales.iso(50..6_400)
        assertEquals("50", scale.label(0))
        assertEquals("6400", scale.label(scale.size - 1))
        assertEquals("800", scale.marks[scale.values.indexOf(800)])
        assertNull(scale.marks[scale.values.indexOf(640)])
    }

    @Test
    fun theShutterOfAVideoNeverPassesOneFrame() {
        val scale = ProScales.shutter(sensor, fps = 24)
        assertEquals("1/24", scale.label(scale.size - 1))
        assertEquals("180°", scale.marks[scale.values.indexOf(1_000_000_000L / 48)])
        assertTrue(scale.values.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun atSixtyFramesTheCinemaShutterIsOneOverOneHundredAndTwenty() {
        val scale = ProScales.shutter(sensor, fps = 60)
        assertEquals("1/60", scale.label(scale.size - 1))
        assertTrue("180°" in scale.marks.values)
        assertEquals("1/120", scale.label(scale.marks.entries.first { it.value == "180°" }.key))
    }

    @Test
    fun aPhotoCanUseAllTheTimeTheSensorAllows() {
        val scale = ProScales.shutter(sensor, fps = null)
        assertEquals("0,5 s", scale.label(scale.size - 1))
        assertFalse("180°" in scale.marks.values)
        assertEquals("1/4", ProScales.shutterLabel(250_000_000L))
        assertEquals("0,3 s", ProScales.shutterLabel(300_000_000L))
        assertEquals("2 s", ProScales.shutterLabel(2_000_000_000L))
    }

    @Test
    fun exposureIsWrittenTheWayPhotographersReadIt() {
        val scale = ProScales.ev(-12..12, 1f / 3f)
        assertEquals("+0,7", ProScales.evLabel(2, 1f / 3f))
        assertEquals("−1", ProScales.evLabel(-3, 1f / 3f))
        assertEquals("0", scale.label(12))
        assertEquals("-4", scale.marks[0])
        assertEquals("+1", scale.marks[15])
    }

    @Test
    fun focusGoesFromInfinityToTheNearestDistance() {
        val scale = ProScales.focus(10f)
        assertEquals("∞", scale.label(0))
        assertEquals("10 cm", scale.label(scale.size - 1))
        val marks = scale.marks.keys.sorted()
        assertTrue(marks.zipWithNext().all { (a, b) -> b - a >= 5 })
    }

    @Test
    fun theRulerStartsFromWhatTheCameraIsUsing() {
        val iso = ProScales.iso(50..6_400)
        assertEquals("400", iso.label(ProScales.nearestIso(iso, 412)))
        val shutter = ProScales.shutter(sensor, fps = 30)
        assertEquals("1/100", shutter.label(ProScales.nearest(shutter, 9_900_000L)))
    }
}
