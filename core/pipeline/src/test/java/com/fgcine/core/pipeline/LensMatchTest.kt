package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.random.Random

class LensMatchTest {
    private val w = 160
    private val h = 120

    private fun scene(x: Float, y: Float): Float =
        120f + 45f * sin(x * 7f + 1f) * sin(y * 9f) + 35f * sin(x * 21f + y * 13f) + 25f * sin(y * 31f - x * 17f + 2f) + (if (x > 0.1f && y > -0.1f && x < 0.25f) 40f else 0f)

    /** A cena vista por uma lente com outro ângulo, em outro lugar, girada e com outro brilho. */
    private fun view(scale: Float = 1f, dx: Float = 0f, dy: Float = 0f, turn: Float = 0f, light: Float = 1f, seed: Int = 1): GrayImage {
        val noise = Random(seed)
        val a = w.toFloat() / h
        return GrayImage(w, h, FloatArray(w * h) {
            val u = ((it % w + 0.5f) / w - 0.5f - dx) / scale * a
            val v = ((it / w + 0.5f) / h - 0.5f - dy) / scale
            ((scene(u + turn * v, v - turn * u)) * light + noise.nextInt(-4, 5)).coerceIn(0f, 255f)
        })
    }

    @Test
    fun theOtherLensIsFoundWhereItIs() {
        // Na lente nova tudo aparece 5% maior: para encaixar, o recorte dela abre 5%.
        val fit = LensMatch.fit(view(), view(scale = 1.05f, dx = 0.03f, dy = -0.02f, turn = 0.012f, light = 0.8f, seed = 9))
        assertEquals(1.05f, fit.scale, 0.012f)
        assertTrue("$fit", fit.trusted)
        assertEquals(0.03f, fit.dx * fit.scale, 0.008f)
        assertEquals(-0.02f, fit.dy * fit.scale, 0.008f)
    }

    @Test
    fun everySizeAndPlaceIsFound() {
        for ((scale, dx, dy) in listOf(Triple(0.92f, -0.05f, 0.02f), Triple(1f, 0f, 0f), Triple(1.03f, 0.06f, 0.03f), Triple(1.09f, -0.02f, -0.04f), Triple(0.97f, 0.01f, -0.06f))) {
            val fit = LensMatch.fit(view(), view(scale = scale, dx = dx, dy = dy, turn = -0.01f, light = 1.2f, seed = 4))
            assertTrue("$scale $dx $dy: $fit", fit.trusted)
            assertEquals("tamanho em $scale $dx $dy: $fit", scale.toDouble(), fit.scale.toDouble(), 0.006)
            assertEquals("lugar em $scale $dx $dy: $fit", dx.toDouble(), (fit.dx * fit.scale).toDouble(), 0.006)
            assertEquals("altura em $scale $dx $dy: $fit", dy.toDouble(), (fit.dy * fit.scale).toDouble(), 0.008)
        }
    }

    @Test
    fun anotherSceneIsNotForcedToFit() {
        val noise = Random(3)
        val other = GrayImage(w, h, FloatArray(w * h) { noise.nextInt(0, 255).toFloat() })
        assertFalse(LensMatch.fit(view(), other).trusted)
    }

    @Test
    fun theColorsAreBroughtTogether() {
        val g = LensMatch.gains(floatArrayOf(100f, 100f, 100f), floatArrayOf(100f, 80f, 130f))
        assertEquals(1f, g[0], 0.001f)
        assertTrue(g[1] > 1.4f && g[2] < 0.7f)
    }
}
