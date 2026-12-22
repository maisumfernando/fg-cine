package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class FrameAlignerTest {
    private val width = 320
    private val height = 240

    /** Uma cena com detalhes de vários tamanhos, contínua: dá para lê-la em qualquer ponto. */
    private fun scene(x: Double, y: Double): Double =
        120 + 40 * sin(x * 0.11) * cos(y * 0.07) + 30 * sin(x * 0.031 + y * 0.052) + 22 * cos(x * 0.23 - y * 0.19) + 15 * sin((x * x + y * y) * 0.0006)

    private fun photo(dx: Double, dy: Double, turn: Double, noise: Double = 0.0, seed: Int = 1): GrayImage {
        val random = Random(seed)
        return GrayImage(width, height, FloatArray(width * height) { i ->
            // O quadro novo no ponto q mostra o que a referência mostra em p, com q = giro(p) + deslocamento.
            val qx = i % width - width / 2.0 - dx
            val qy = i / width - height / 2.0 - dy
            val px = qx * cos(turn) + qy * sin(turn)
            val py = -qx * sin(turn) + qy * cos(turn)
            (scene(px, py) + (random.nextDouble() - 0.5) * noise).toFloat()
        })
    }

    private fun check(dx: Double, dy: Double, turn: Double, noise: Double, tolerance: Double) {
        val shift = FrameAligner(photo(0.0, 0.0, 0.0, noise, seed = 7)).shiftOf(photo(dx, dy, turn, noise, seed = 8))
        assertEquals("dx", dx, (shift.dx * width).toDouble(), tolerance)
        assertEquals("dy", dy, (shift.dy * height).toDouble(), tolerance)
        assertEquals("giro", turn, shift.turn.toDouble(), 0.002)
        assertTrue("concordância ${shift.agreement}", shift.agreement > 0.6f)
    }

    @Test
    fun aStillHandGivesNoShift() = check(0.0, 0.0, 0.0, 0.0, 0.05)

    @Test
    fun smallAndLargeTremorsAreFound() {
        check(1.4, -2.7, 0.0, 0.0, 0.15)
        check(-9.3, 6.6, 0.0, 0.0, 0.2)
        check(17.0, -11.5, 0.0, 0.0, 0.25)
    }

    @Test
    fun theTurnOfTheWristIsFoundToo() = check(3.2, 1.1, 0.012, 0.0, 0.3)

    @Test
    fun noiseDoesNotFoolIt() = check(4.6, -3.3, 0.004, 14.0, 0.3)

    @Test
    fun aBlankWallMovesNothing() {
        val wall = GrayImage(width, height, FloatArray(width * height) { 90f })
        val shift = FrameAligner(wall).shiftOf(wall)
        assertEquals(0f, shift.turn, 0f)
    }
}
