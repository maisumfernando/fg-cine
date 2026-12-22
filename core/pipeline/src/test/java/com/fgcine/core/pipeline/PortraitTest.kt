package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class PortraitTest {
    private val side = PortraitTracker.GRAY_SIDE

    /** Uma cena com desenho em toda parte, vista a partir de um ponto. */
    private fun scene(x: Float, y: Float): Float = 128f + 50f * sin(x * 0.31f) * sin(y * 0.23f) + 40f * sin(x * 0.11f + y * 0.17f) + 25f * sin(x * 0.7f - y * 0.5f)

    private fun frame(dx: Float, dy: Float): IntArray = IntArray(side * side) { scene(it % side + dx, it / side + dy).toInt().coerceIn(0, 255) }

    @Test
    fun theFieldFindsHowFarTheImageMoved() {
        val field = MotionField(side, side).between(frame(0f, 0f), frame(-5f, 3f))
        // O ponto que agora está em x estava em x + 5 (e y - 3) na imagem de antes.
        val dx = field.filterIndexed { i, _ -> i % 2 == 0 }.map { it * side }.sorted()
        val dy = field.filterIndexed { i, _ -> i % 2 == 1 }.map { it * side }.sorted()
        assertEquals(5f, dx[dx.size / 2], 0.35f)
        assertEquals(-3f, dy[dy.size / 2], 0.35f)
    }

    @Test
    fun aStillSceneDoesNotMoveEvenWithNoise() {
        val noise = Random(4)
        fun noisy() = frame(0f, 0f).map { (it + noise.nextInt(-5, 6)).coerceIn(0, 255) }.toIntArray()
        val field = MotionField(side, side).between(noisy(), noisy())
        assertTrue(field.maxOf { abs(it) } * side < 0.6f)
    }

    /** Uma pessoa redonda no meio do recorte, em [mask] de lado. */
    private fun disc(mask: Int, cx: Float, cy: Float, r: Float) = FloatArray(mask * mask) {
        (0.5f + (r - hypot(it % mask + 0.5f - cx * mask, it / mask + 0.5f - cy * mask)) / 3f).coerceIn(0f, 1f)
    }

    @Test
    fun theMaskGoesWhereThePersonWent() {
        val n = 256
        val field = MotionField(side, side).between(frame(0f, 0f), frame(-6f, 0f))
        // A imagem andou 6 pontos em 128 para a esquerda desde o recorte.
        val carried = Fields.carry(disc(n, 0.5f, 0.5f, 60f), n, field)
        val expected = disc(n, 0.5f - 6f / side, 0.5f, 60f)
        val late = disc(n, 0.5f, 0.5f, 60f)
        fun error(a: FloatArray) = a.indices.sumOf { abs(a[it] - expected[it]).toDouble() } / a.size
        assertTrue("levado ${error(carried)}, parado ${error(late)}", error(carried) < error(late) * 0.15)
    }

    @Test
    fun theFloorBlursLessNearThePersonAndMoreFarAway() {
        val d = SubjectMask.DEPTH_SIDE
        // O chão vem do fim da cena (em cima) até perto (embaixo); a pessoa está em pé, à distância do chão a 80% da altura.
        val person = disc(256, 0.5f, 0.5f, 40f)
        val depth = FloatArray(d * d) { i -> if (person[i] > 0.5f) 0.8f else (i / d) / d.toFloat() }
        val spread = SpreadMap.of(SubjectMask(256, person, true, depth))
        val s = SpreadMap.SIDE
        val top = spread[(s * 0.08f).toInt() * s + s / 8]
        val middle = spread[(s * 0.5f).toInt() * s + s / 8]
        val beside = spread[(s * 0.8f).toInt() * s + s / 8]
        assertTrue("longe $top, no meio $middle, ao lado $beside", top > 0.95f && middle in 0.5f..0.9f && beside < 0.4f && beside > 0.2f)
        // Atrás da pessoa vale o que há em volta dela, e não a distância dela.
        assertTrue(spread[s / 2 * s + s / 2] > 0.5f)
    }

    @Test
    fun withoutDistancesEverythingBlursTheSame() {
        assertTrue(SpreadMap.of(SubjectMask(256, disc(256, 0.5f, 0.5f, 60f), true)).all { it == 1f })
    }

    @Test
    fun aStillEdgeStopsShakingAndAMovingOneIsNotHeldBack() {
        val tracker = PortraitTracker()
        val gray = frame(0f, 0f)
        val noise = Random(2)
        fun shaky() = disc(256, 0.5f + (noise.nextFloat() - 0.5f) * 0.012f, 0.5f, 60f)
        val raw = List(12) { shaky() }
        val held = raw.map { tracker.add(SubjectMask(256, it, true), gray).values }
        fun shake(list: List<FloatArray>) = list.drop(4).zipWithNext { a, b -> a.indices.sumOf { abs(a[it] - b[it]).toDouble() } }.average()
        assertTrue("antes ${shake(raw)}, depois ${shake(held)}", shake(held) < shake(raw) * 0.8)

        // A pessoa anda junto com a imagem: o recorte novo não pode ficar com um rastro do antigo.
        val moved = tracker.add(SubjectMask(256, disc(256, 0.5f - 6f / side, 0.5f, 60f), true), frame(6f, 0f)).values
        val truth = disc(256, 0.5f - 6f / side, 0.5f, 60f)
        assertTrue(truth.indices.count { abs(truth[it] - moved[it]) > 0.35f } < 200)
    }

    @Test
    fun theTurnGoesAndComesBack() {
        val values = FloatArray(16) { it.toFloat() }
        // Um quarto para a direita: a primeira linha vira a última coluna.
        assertEquals(listOf(12f, 8f, 4f, 0f), Fields.turn(values, 4, 1).take(4))
        for (q in 0..3) assertTrue(Fields.turn(Fields.turn(values, 4, q), 4, -q).contentEquals(values))
        val pixels = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder())
        for (i in 0 until 16) pixels.putInt(i * 4, i)
        val turned = LivePortrait.turnPixels(pixels, 4, 1)
        assertEquals(listOf(12, 8, 4, 0), List(4) { turned.getInt(it * 4) })
    }

    @Test
    fun theGpuGetsTheSmallestAndTheLargestAround() {
        val values = FloatArray(25).also { it[12] = 1f }
        val packed = PortraitTracker.pack(values, 5)
        assertEquals(listOf(255, 0, 255), List(3) { packed.get(12 * 3 + it).toInt() and 0xFF })
        assertEquals(listOf(0, 0, 255), List(3) { packed.get(6 * 3 + it).toInt() and 0xFF })
        assertEquals(listOf(0, 0, 0), List(3) { packed.get(it).toInt() and 0xFF })
    }
}
