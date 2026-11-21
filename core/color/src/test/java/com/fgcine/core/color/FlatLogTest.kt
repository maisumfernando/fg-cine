package com.fgcine.core.color

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlatLogTest {
    @Test
    fun theRestoreLutUndoesTheFlatCurve() {
        for (r in listOf(0.02f, 0.2f, 0.5f, 0.8f, 0.97f)) for (g in listOf(0.1f, 0.6f)) {
            val flat = FlatLog.encode(r, g, 0.4f)
            val back = FlatLog.decode(flat[0], flat[1], flat[2])
            assertEquals(r, back[0], 0.01f)
            assertEquals(g, back[1], 0.01f)
            assertEquals(0.4f, back[2], 0.01f)
        }
    }

    @Test
    fun shadowsGoUpAndHighlightsGoDown() {
        assertTrue(FlatLog.encodeChannel(0.1f) > 0.25f)
        assertTrue(FlatLog.encodeChannel(1f) < 0.95f)
        assertTrue(FlatLog.encodeChannel(0f) > 0.05f)
    }

    @Test
    fun theCubeFileIsValid() {
        val text = CubeFile.write(FlatLog.restoreLut(17), "FG Flat para Rec.709")
        val parsed = CubeFile.parse(text)
        assertEquals(17, parsed.size)
    }
}
