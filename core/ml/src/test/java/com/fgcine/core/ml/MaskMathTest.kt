package com.fgcine.core.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskMathTest {
    private val n = 256

    private fun box(left: Int, top: Int, right: Int, bottom: Int, into: FloatArray = FloatArray(n * n), value: Float = 1f) = into.also {
        for (y in top until bottom) for (x in left until right) it[y * n + x] = value
    }

    @Test
    fun aHoleInTheMiddleOfTheBodyIsFilled() {
        val body = box(60, 60, 200, 256)
        val fine = box(60, 60, 200, 256)
        box(120, 150, 145, 175, fine, 0.2f)
        MaskMath.fillBody(fine, n, body, n)
        assertTrue(fine[162 * n + 132] > 0.9f)
    }

    @Test
    fun theFineEdgeIsKept() {
        // O recorte viu um vão entre o braço e o corpo que a outra rede não separa: perto da borda, ele manda.
        val body = box(60, 60, 200, 256)
        val fine = box(60, 60, 200, 256)
        box(60, 60, 66, 256, fine, 0f)
        MaskMath.fillBody(fine, n, body, n)
        assertEquals(0f, fine[150 * n + 62], 0f)
    }

    @Test
    fun someoneInTheBackgroundStaysThere() {
        val body = box(20, 100, 80, 256, box(120, 40, 230, 256))
        val fine = box(120, 40, 230, 256)
        MaskMath.fillBody(fine, n, body, n)
        assertEquals(0f, fine[200 * n + 45], 0.02f)
    }
}
