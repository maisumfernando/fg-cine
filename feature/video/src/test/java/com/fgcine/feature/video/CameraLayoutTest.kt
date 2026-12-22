package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraLayoutTest {
    private val wide = 16f / 9f
    private val classic = 4f / 3f

    /** O Pura 80 Pro: 1276 por 2848 pixels a 480 por polegada, com o furo da câmera no meio do alto. */
    private fun pura(aspect: Float, strip: Boolean = false, nav: Float = 24f) = CameraLayout.of(425.3f, 949.3f, nav, 46f, aspect, strip)

    @Test
    fun aVideoFillsTheWidthAndEndsBeforeTheControls() {
        val frames = pura(wide)
        assertEquals(425.3f, frames.image.width, 0.1f)
        assertEquals(0f, frames.image.top, 0f)
        assertTrue("${frames.image.bottom} e ${frames.carouselTop}", frames.image.bottom <= frames.carouselTop + 0.1f)
        assertTrue(frames.zoomOnImage)
        assertTrue(frames.zoomTop + CameraLayout.ZOOM < frames.image.bottom)
    }

    @Test
    fun aPhotoHasNothingOverIt() {
        for (strip in listOf(false, true)) {
            val frames = pura(classic, strip)
            assertTrue(frames.image.top >= frames.band)
            assertFalse(frames.zoomOnImage)
            assertTrue(frames.zoomTop >= frames.image.bottom)
            assertTrue(frames.zoomTop + CameraLayout.ZOOM <= if (strip) frames.stripTop else frames.carouselTop)
        }
    }

    @Test
    fun theImageAndTheControlsStayPutBetweenModes() {
        assertEquals(pura(classic, strip = false).image, pura(classic, strip = true).image)
        val all = listOf(wide, classic, 1f, 21f / 9f, 1.5f).map { pura(it) }
        assertEquals(1, all.map { it.carouselTop }.distinct().size)
        assertEquals(1, all.map { it.shutterTop }.distinct().size)
    }

    @Test
    fun aVeryLongFrameShrinksInsteadOfBeingCovered() {
        val frames = pura(21f / 9f)
        assertTrue(frames.image.width < 425f)
        assertEquals(21f / 9f, frames.image.height / frames.image.width, 0.01f)
        assertEquals((425.3f - frames.image.width) / 2, frames.image.left, 0.1f)
        assertTrue(frames.image.top >= frames.band)
        assertTrue(frames.image.bottom <= frames.carouselTop + 0.1f)
    }

    @Test
    fun nothingEverLeavesTheScreen() {
        val phones = listOf(360f to 640f, 360f to 780f, 393f to 873f, 411f to 914f, 425.3f to 949.3f, 448f to 998f, 600f to 960f)
        for ((w, h) in phones) for (nav in listOf(0f, 24f, 48f)) for (aspect in listOf(1f, classic, 1.5f, wide, 21f / 9f)) for (strip in listOf(false, true)) {
            val f = CameraLayout.of(w, h, nav, 30f, aspect, strip)
            val name = "$w x $h, barra $nav, proporção $aspect: $f"
            assertTrue(name, f.image.left >= -0.01f && f.image.right <= w + 0.01f && f.image.top >= 0f)
            assertEquals(name, aspect, f.image.height / f.image.width, 0.02f)
            assertTrue(name, f.shutterTop + f.shutterHeight + nav <= h + 0.1f)
            assertTrue(name, f.image.bottom - f.carouselTop <= 64.1f)
            assertTrue(name, f.zoomTop + CameraLayout.ZOOM <= (if (strip) f.stripTop else f.carouselTop) + 0.1f)
            assertTrue(name, f.zoomTop > f.band)
        }
    }
}
