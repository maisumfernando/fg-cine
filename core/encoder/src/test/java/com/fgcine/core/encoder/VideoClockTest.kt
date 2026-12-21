package com.fgcine.core.encoder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoClockTest {
    private val sleepNs = 7_200_000_000_000L // o aparelho já dormiu 2 h desde que ligou
    private val frames = LongArray(8) { 90_000_000_000_000L + it * 33_333_333L }

    @Test
    fun `quadro com o mesmo carimbo do sensor nao mexe no som`() {
        val first = frames[2] / 1_000
        assertEquals(0L, VideoClock.audioShiftUs(first, frames, sleepNs, frames.last() + 50_000_000L, true))
    }

    @Test
    fun `quadro convertido para o relogio que nao conta o sono puxa o som junto`() {
        val first = (frames[2] - sleepNs) / 1_000
        assertEquals(-sleepNs / 1_000, VideoClock.audioShiftUs(first, frames, sleepNs, frames.last() + 50_000_000L, true))
    }

    @Test
    fun `sem carimbos do sensor decide pela hora de chegada`() {
        val now = frames.last() + 80_000_000L
        val converted = (frames.last() - sleepNs) / 1_000
        assertEquals(-sleepNs / 1_000, VideoClock.audioShiftUs(converted, LongArray(0), sleepNs, now, true))
        assertEquals(0L, VideoClock.audioShiftUs(frames.last() / 1_000, LongArray(0), sleepNs, now, true))
    }

    @Test
    fun `relogios iguais ou sensor no outro relogio nao mexem em nada`() {
        assertEquals(0L, VideoClock.audioShiftUs(frames[0] / 1_000, frames, 0L, frames.last(), true))
        assertEquals(0L, VideoClock.audioShiftUs((frames[0] - sleepNs) / 1_000, frames, sleepNs, frames.last(), false))
    }

    @Test
    fun `clipe certo passa na conferencia`() {
        assertNull(VideoClock.problem(VideoClock.Spans(60_000_000, 60_000_000, 60_030_000, 12_000, 59_950_000, true)))
        assertNull(VideoClock.problem(VideoClock.Spans(60_000_000, 60_000_000, 60_030_000, -1, -1, false)))
        // Clipe curto demais para medir.
        assertNull(VideoClock.problem(VideoClock.Spans(900_000, 900_000, 2_000_000, -1, -1, true)))
    }

    @Test
    fun `imagem acelerada e som deslocado sao avisados`() {
        val fast = VideoClock.problem(VideoClock.Spans(48_000_000, 48_000_000, 60_000_000, 10_000, 59_900_000, true))
        assertNotNull(fast)
        assertTrue(fast!!.contains("20,0% mais rápida"))
        assertTrue(VideoClock.problem(VideoClock.Spans(60_000_000, 60_000_000, 60_000_000, 1_500_000, 60_000_000, true))!!.contains("começa 1,5 s depois"))
        assertTrue(VideoClock.problem(VideoClock.Spans(60_000_000, 60_000_000, 60_000_000, 0, 62_000_000, true))!!.contains("termina 2,0 s depois"))
        assertTrue(VideoClock.problem(VideoClock.Spans(60_000_000, 60_000_000, 60_000_000, -1, -1, true))!!.contains("sem som"))
    }

    @Test
    fun `o relogio da camera e o que ela usa e nao o que ela declara`() {
        val mono = 50_000_000_000L
        val boot = mono + 20_000_000_000L
        // Declara o que conta o sono, mas carimba no outro.
        assertEquals(false, VideoClock.isBootTime(mono - 40_000_000L, boot, mono, declared = true))
        assertEquals(true, VideoClock.isBootTime(boot - 40_000_000L, boot, mono, declared = false))
        // Sem quadros, ou com os dois relógios juntos, vale a declaração.
        assertEquals(true, VideoClock.isBootTime(0L, boot, mono, declared = true))
        assertEquals(false, VideoClock.isBootTime(mono - 40_000_000L, mono + 5_000_000L, mono, declared = false))
        // Um carimbo que não bate com nenhum não muda nada.
        assertEquals(true, VideoClock.isBootTime(5L, boot, mono, declared = true))
    }
}
