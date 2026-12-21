package com.fgcine.feature.video

import com.fgcine.designsystem.Segments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentsTest {
    @Test
    fun `nomes curtos dividem o trilho em partes iguais`() {
        val parts = Segments.split(listOf(40f, 52f, 44f, 38f), room = 320f)
        assertEquals(listOf(80f, 80f, 80f, 80f), parts.widths)
        assertEquals(1f, parts.textScale, 0f)
    }

    @Test
    fun `um nome comprido ganha o lugar que os curtos nao usam`() {
        val wanted = listOf(40f, 92f, 89f, 66f)
        val parts = Segments.split(wanted, room = 320f)
        assertEquals(320f, parts.widths.sum(), 0.01f)
        assertTrue(parts.widths.zip(wanted).all { (given, needed) -> given >= needed })
        assertEquals(1f, parts.textScale, 0f)
    }

    @Test
    fun `quando nem assim cabe a letra encolhe e nada passa do trilho`() {
        val parts = Segments.split(listOf(120f, 130f, 110f, 90f), room = 320f)
        assertEquals(320f, parts.widths.sum(), 0.01f)
        assertTrue(parts.textScale in 0.8f..0.99f)
    }
}
