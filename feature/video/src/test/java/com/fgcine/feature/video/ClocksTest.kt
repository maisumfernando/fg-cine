package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Test

class ClocksTest {
    @Test
    fun theCounterGrowsWithTheRecording() {
        assertEquals("0:07", Clocks.counter(7_400))
        assertEquals("12:34", Clocks.counter(754_000))
        assertEquals("1:02:03", Clocks.counter(3_723_000))
        assertEquals("0:00", Clocks.counter(-5))
    }

    @Test
    fun aDurationIsWrittenTheWayItIsSpoken() {
        assertEquals("1 segundo", Clocks.spoken(1_000))
        assertEquals("8 segundos", Clocks.spoken(8_200))
        assertEquals("2 min 5 s", Clocks.spoken(125_000))
        assertEquals("3 min", Clocks.spoken(180_000))
        assertEquals("1 h 20 min", Clocks.spoken(4_800_000))
        assertEquals("2 h", Clocks.spoken(7_200_000))
    }

    @Test
    fun whatStillFitsIsRoundedAsItGrows() {
        assertEquals("menos de 1 min", Clocks.remaining(40))
        assertEquals("48 min", Clocks.remaining(2_900))
        assertEquals("2 h 35 min", Clocks.remaining(9_300))
        assertEquals("14 h", Clocks.remaining(52_000))
    }
}
