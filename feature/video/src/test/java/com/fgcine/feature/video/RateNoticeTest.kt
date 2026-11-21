package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RateNoticeTest {
    @Test
    fun beforeRecordingSaysWhatTheFileWouldGetAndThatHeatIsTheCause() {
        // Caso real: 24 fps pedidos, 20 entregues no nível 4. A medida vem como 19,99.
        val text = RateNotice.beforeRecording(19.99, 24, 4)
        assertTrue(text, "20 fps em vez de 24" in text)
        assertTrue(text, "nível 4 de 6" in text)
        assertTrue(text, "Se gravar agora" in text)
    }

    @Test
    fun heatIsNotBlamedWhenTheLevelIsLow() {
        assertFalse(RateNotice.beforeRecording(20.0, 24, 1).contains("calor"))
        assertFalse(RateNotice.whileRecording(20.0, 1).contains("quente"))
    }

    @Test
    fun aClipThatStartedLowSaysWhatWasAskedFor() {
        // Caso real: clipe inteiro a 20 fps com 30 pedidos. Sem mudança de taxa, nada mais explicaria.
        assertEquals("A câmera ficou abaixo dos 30 fps pedidos (calor: nível 4 de 6).", RateNotice.belowTarget(30, 4))
        assertEquals("A câmera ficou abaixo dos 30 fps pedidos.", RateNotice.belowTarget(30, 0))
    }

    @Test
    fun whileRecordingRoundsTheRateInsteadOfCuttingIt() {
        val text = RateNotice.whileRecording(19.99, 4)
        assertTrue(text, "reduziu para 20 fps" in text)
        assertTrue(text, "A gravação continua" in text)
    }
}
