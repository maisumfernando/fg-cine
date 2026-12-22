package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2

class ZoomGlideTest {
    private val step = 1f / 60

    /** O caminho inteiro, em oitavas, um ponto por quadro da tela. */
    private fun path(glide: ZoomGlide, seconds: Float = 2f): List<Float> = List((seconds / step).toInt()) { log2(glide.advance(step)) }

    @Test
    fun aTapLeavesAndArrivesWithoutJerks() {
        val glide = ZoomGlide(1f)
        glide.go(4f, ZoomMove.GLIDE)
        val p = listOf(0f) + path(glide)
        val speed = p.zipWithNext { a, b -> b - a }
        assertTrue("nunca volta", speed.all { it >= -1e-5f })
        assertEquals(4f, glide.zoom, 1e-4f)
        assertFalse(glide.moving)
        // Sai e chega parado, e de um quadro a outro a velocidade muda pouco.
        assertTrue(speed.first() < 0.002f)
        assertTrue(speed.zipWithNext { a, b -> abs(b - a) }.max() < 0.006f)
        val seconds = speed.count { it > 1e-5f } * step
        assertTrue("levou $seconds s", seconds in 0.8f..1.05f)
    }

    @Test
    fun aNewTapOnTheWayKeepsTheSpeed() {
        val glide = ZoomGlide(1f)
        glide.go(4f, ZoomMove.GLIDE)
        val before = path(glide, 0.5f)
        glide.go(1f, ZoomMove.GLIDE)
        val all = before + path(glide)
        val speed = all.zipWithNext { a, b -> b - a }
        assertTrue(speed.zipWithNext { a, b -> abs(b - a) }.max() < 0.016f)
        assertEquals(1f, glide.zoom, 1e-4f)
    }

    /** Um dedo que puxa [octaves] em [seconds], em passos de tela. @return a maior distância entre ele e o zoom. */
    private fun drag(glide: ZoomGlide, octaves: Float, seconds: Float): Float {
        var worst = 0f
        val steps = (seconds / step).toInt()
        for (i in 1..steps) {
            val finger = octaves * i / steps
            glide.go(Math.pow(2.0, finger.toDouble()).toFloat(), ZoomMove.FOLLOW)
            worst = maxOf(worst, abs(log2(glide.advance(step)) - finger))
        }
        return worst
    }

    @Test
    fun theZoomGoesAsFastAsTheFinger() {
        val slow = ZoomGlide(1f)
        assertTrue(drag(slow, 1f, 3f) < 0.04f)
        val fast = ZoomGlide(1f)
        val behind = drag(fast, 3f, 0.6f)
        // Cinco oitavas por segundo: mesmo assim ele fica menos de um décimo de segundo atrás.
        assertTrue("ficou $behind oitavas atrás", behind < 0.5f)
        path(fast, 0.4f)
        assertEquals(8f, fast.zoom, 0.02f)
    }

    @Test
    fun openingAsksTheCameraAhead() {
        val glide = ZoomGlide(4f)
        glide.go(1f, ZoomMove.GLIDE)
        path(glide, 0.4f)
        assertTrue(glide.lowestWithin(0.2f) < glide.zoom * 0.85f)
        val closing = ZoomGlide(1f)
        closing.go(4f, ZoomMove.GLIDE)
        path(closing, 0.4f)
        assertEquals(closing.zoom, closing.lowestWithin(0.2f), 0.001f)
        // Parado, a câmera faz o zoom inteiro e nada se perde num recorte.
        path(closing, 2f)
        assertEquals(4f, closing.lowestWithin(0.2f), 1e-4f)
    }

    @Test
    fun theImageWaitsForTheWiderLensAndCatchesUp() {
        val glide = ZoomGlide()
        val leash = ZoomLeash()
        glide.go(1f, ZoomMove.JUMP)
        glide.go(0.65f, ZoomMove.GLIDE)
        val shown = ArrayList<Float>()
        val step = 1f / 60
        var now = 1L
        // A lente leva meio segundo e meio de nada para abrir.
        repeat(36) {
            glide.advance(step)
            now += 16_666_667
            shown += leash.held(glide.zoom, 1f)
        }
        assertTrue("abriu além do que a imagem mostra: ${shown.min()}", shown.min() > 0.95f)
        assertTrue("a imagem não respondeu ao toque: ${shown.last()}", shown.last() < 0.975f)
        repeat(45) {
            glide.advance(step)
            now += 16_666_667
            shown += leash.free(glide.zoom, now)
        }
        assertEquals(0.65f, shown.last(), 0.001f)
        val steps = shown.zipWithNext { a, b -> a - b }
        assertTrue("andou para trás: ${steps.min()}", steps.min() > -0.0005f)
        assertTrue("um salto: ${steps.max()}", steps.max() < 0.022f)
    }

    @Test
    fun zoomingInNeverWaits() {
        val leash = ZoomLeash()
        assertEquals(1.4f, leash.held(1.4f, 1f), 0f)
        assertEquals(1.5f, leash.free(1.5f, 5L), 0f)
    }

    @Test
    fun openingWithASlowCameraHasNoJump() {
        val glide = ZoomGlide()
        val lag = ZoomLag()
        glide.go(3f, ZoomMove.JUMP)
        glide.go(1f, ZoomMove.GLIDE)
        val asked = ArrayDeque(List(5) { 3f })
        var frame = 3f
        val shown = arrayListOf(3f)
        var now = 1L
        repeat(120) { tick ->
            glide.advance(1f / 60)
            now += 16_666_667
            // A câmera entrega um quadro a cada duas passadas da tela, com o pedido de cinco quadros antes.
            if (tick % 2 == 0) {
                asked.addLast(glide.lowestWithin(0.18f).coerceAtLeast(1f))
                frame = asked.removeFirst()
            }
            val seen = lag.shown(glide.zoom, frame, now)
            assertTrue("mostrou mais do que o quadro tem", seen >= frame * 0.999f)
            shown += seen
        }
        assertEquals(1f, shown.last(), 0.002f)
        assertFalse(lag.catching)
        val steps = shown.zipWithNext { a, b -> log2(a / b) }
        assertTrue("andou para trás: ${steps.min()}", steps.min() > -0.001f)
        // No meio da curva, o próprio zoom anda perto de 0,06 oitava por passada da tela.
        assertTrue("um salto: ${steps.max()}", steps.max() < 0.075f)
    }
}
