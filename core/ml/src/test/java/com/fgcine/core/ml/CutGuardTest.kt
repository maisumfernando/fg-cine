package com.fgcine.core.ml

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot

class CutGuardTest {
    private val n = 256

    private fun map(inside: (Int, Int) -> Boolean) = FloatArray(n * n) { if (inside(it % n, it / n)) 1f else 0f }

    /** Cabeça redonda em cima de um corpo. */
    private fun person(x: Int, y: Int, headX: Int = 128, headY: Int = 80, head: Int = 34) =
        hypot((x - headX).toFloat(), (y - headY) * 0.8f) < head || (abs(x - headX) < head * 2 && y > headY + head * 1.4f)

    private fun face(x: Int = 128, y: Int = 80, half: Int = 20) = FoundFace(
        (x - half) / 256f, (y - half) / 256f, (x + half) / 256f, (y + half) / 256f,
        (x - half * 0.4f) / 256f, (y - half * 0.3f) / 256f, (x + half * 0.4f) / 256f, (y - half * 0.3f) / 256f, x / 256f, (y + half * 0.5f) / 256f,
    )

    private fun picture(noise: Float): ByteArray {
        val random = Random(4)
        return ByteArray(n * n * 4) { i ->
            if (i % 4 == 3) -1 else ((if (i / 4 % n < n / 2) 60 else 170) + random.nextGaussian() * noise).toInt().coerceIn(0, 255).toByte()
        }
    }

    @Test
    fun theNoiseIsMeasured() {
        assertEquals(0f, CutGuard.noise(picture(0f), n), 0.05f)
        assertEquals(6f, CutGuard.noise(picture(10f), n), 2f)
    }

    @Test
    fun theNoiseGoesAndTheEdgeStays() {
        val calmed = picture(8f)
        CutGuard.calm(calmed, n, CutGuard.noise(calmed, n))
        assertTrue("ainda chuviscado: ${CutGuard.noise(calmed, n)}", CutGuard.noise(calmed, n) < 2.5f)
        fun column(x: Int) = (20 until 230).map { calmed[(it * n + x) * 4].toInt() and 0xFF }.average()
        assertEquals(60.0, column(n / 2 - 1), 6.0)
        assertEquals(170.0, column(n / 2), 6.0)
        val clean = picture(0f)
        assertArrayEquals(clean, clean.copyOf().also { CutGuard.calm(it, n, 0.4f) })
    }

    @Test
    fun theHeadComesBackWhole() {
        val body = map { x, y -> person(x, y) }
        // O recorte perdeu a testa e um olho, como acontece com pouca luz.
        val fine = map { x, y -> person(x, y) && !(y < 78 && x < 150) }
        CutGuard.keepHeads(fine, n, body, listOf(face()))
        assertTrue("o olho ficou de fora", fine[74 * n + 120] > 0.95f)
        assertTrue("a testa ficou de fora", fine[56 * n + 128] > 0.95f)
        assertEquals("o fundo entrou", 0f, fine[60 * n + 60], 0.01f)
    }

    @Test
    fun aGoodCutIsNotTouched() {
        val body = map { x, y -> person(x, y, head = 37) }
        val fine = map { x, y -> person(x, y) }
        val before = fine.copyOf()
        CutGuard.keepHeads(fine, n, body, listOf(face()))
        CutGuard.keepBody(fine, n, body, listOf(face()), 0.5f)
        assertArrayEquals(before, fine, 0.02f)
    }

    @Test
    fun aFaceInTheBackgroundStaysThere() {
        val body = map { x, y -> person(x, y) || person(x, y, headX = 215, headY = 60, head = 12) }
        val fine = map { x, y -> person(x, y) }
        CutGuard.keepHeads(fine, n, body, listOf(face(), face(215, 60, 8)))
        CutGuard.keepBody(fine, n, body, listOf(face(), face(215, 60, 8)), 4f)
        assertEquals(0f, fine[60 * n + 215], 0.05f)
    }

    @Test
    fun inTheDarkHalfABodyIsCompleted() {
        val body = map { x, y -> person(x, y) }
        val fine = map { x, y -> person(x, y) && x > 128 || x < 20 }
        CutGuard.keepBody(fine, n, body, listOf(face()), 4f)
        assertTrue("o ombro ficou de fora", fine[200 * n + 90] > 0.95f)
        assertEquals("inventou gente no canto", 0f, fine[200 * n + 8], 0.05f)
    }
}
