package com.fgcine.feature.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RateNoticeTest {
    @Test
    fun theRateIsRoundedInsteadOfCut() {
        // Caso real: 24 pedidos, 20 entregues, e a medida vem como 19,99.
        val text = RateNotice.whileRecording(19.99, 4)
        assertTrue(text, "reduziu para 20 quadros" in text)
        assertTrue(text, "A gravação continua" in text)
    }

    @Test
    fun heatIsBlamedOnlyWhenTheCellPhoneIsHot() {
        assertTrue("esquentou" in RateNotice.whileRecording(20.0, 4))
        assertFalse("esquentou" in RateNotice.whileRecording(20.0, 1))
    }
}
