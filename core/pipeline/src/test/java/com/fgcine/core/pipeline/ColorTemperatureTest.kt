package com.fgcine.core.pipeline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorTemperatureTest {
    @Test
    fun daylightIsNeutral() {
        val rgb = ColorTemperature.rgb(6_504.0)
        assertEquals(1.0, rgb[0], 0.06)
        assertEquals(1.0, rgb[2], 0.06)
    }

    @Test
    fun aHigherTemperatureWarmsTheImageAndALowerOneCoolsIt() {
        val warm = ColorTemperature.gains(5_500, 7_500)
        assertTrue(warm[0] > warm[1] && warm[1] > warm[2])
        val cool = ColorTemperature.gains(5_500, 4_000)
        assertTrue(cool[2] > cool[1] && cool[1] > cool[0])
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), ColorTemperature.gains(5_500, 5_500), 0f)
    }

    @Test
    fun theBrightnessStaysTheSame() {
        for (kelvin in 2_300..10_000 step 700) {
            val gain = ColorTemperature.gains(5_500, kelvin)
            assertEquals(1f, 0.2126f * gain[0] + 0.7152f * gain[1] + 0.0722f * gain[2], 0.001f)
        }
    }

    @Test
    fun drawingUpsideDownTurnsTheImageOver() {
        val matrix = TextureMath.transform(90, true, 0.8f, 0.6f)
        val flipped = TextureMath.upsideDown(matrix)
        fun at(m: FloatArray, u: Float, v: Float) = floatArrayOf(m[0] * u + m[4] * v + m[12], m[1] * u + m[5] * v + m[13])
        for (u in listOf(0f, 0.3f, 1f)) for (v in listOf(0f, 0.25f, 1f)) assertArrayEquals(at(matrix, u, 1f - v), at(flipped, u, v), 1e-5f)
    }
}
