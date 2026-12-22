package com.fgcine.feature.video

import com.fgcine.core.ml.PersonMask
import org.junit.Assert.assertEquals
import org.junit.Test

class SightPaceTest {
    private fun run(times: Int, quickMs: Long, fineMs: Long, pace: SightPace = SightPace(), from: Int = PersonMask.QUICK): Int {
        var side = from
        repeat(times) { side = pace.after(side, if (side == PersonMask.QUICK) quickMs else fineMs) }
        return side
    }

    @Test
    fun aFastPhoneGetsTheFineCut() = assertEquals(PersonMask.FINE, run(60, quickMs = 18, fineMs = 42))

    @Test
    fun aSlowerPhoneStaysWithTheQuickOne() = assertEquals(PersonMask.QUICK, run(200, quickMs = 45, fineMs = 110))

    @Test
    fun ifTheFineCutFallsBehindItDoesNotComeBack() {
        // Frio, o celular prometia; quente, o recorte fino passou do limite.
        assertEquals(PersonMask.QUICK, run(400, quickMs = 24, fineMs = 90))
    }
}
