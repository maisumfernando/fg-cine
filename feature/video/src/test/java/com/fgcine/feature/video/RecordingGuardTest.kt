package com.fgcine.feature.video

import com.fgcine.feature.video.RecordingGuard.Order
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingGuardTest {
    private val guard = RecordingGuard()
    private fun at(second: Int, recording: Boolean = true, low: Boolean = false, sensorLow: Boolean = false, direct: Boolean = false, sending: Boolean = true) =
        guard.step(second * 1_000L, recording, low, sensorLow, direct, sending)

    @Test
    fun heatIsNotTheTvsFault() {
        // 30 quadros pedidos e 24 entregues pela câmera quente, como no Pura 80 Pro: a TV continua com a imagem.
        for (second in 0..120) assertEquals(Order.NONE, at(second, low = true, sensorLow = true))
    }

    @Test
    fun theTvStopsWhenItIsTheOneSlowingThingsDown() {
        assertEquals(Order.NONE, at(0))
        assertEquals(Order.HOLD, at(1, low = true))
        // Sem ela, a taxa volta: fica parada até o fim da gravação.
        for (second in 2..60) assertEquals(Order.NONE, at(second, sending = false))
        assertEquals(Order.RESUME, at(61, recording = false, sending = false))
    }

    @Test
    fun wronglyBlamedOnceItIsNotBlamedAgainSoon() {
        assertEquals(Order.HOLD, at(1, low = true, sensorLow = true, direct = true))
        assertEquals(Order.NONE, at(4, low = true, direct = true, sending = false))
        assertEquals(Order.RESUME, at(7, low = true, direct = true, sending = false))
        assertEquals(Order.NONE, at(8, low = true, direct = true))
        // Nem na gravação seguinte.
        assertEquals(Order.NONE, at(30, recording = false))
        assertEquals(Order.NONE, at(40, low = true, direct = true))
        assertEquals(Order.HOLD, at(700, low = true, direct = true))
    }

    @Test
    fun withoutPictureOnTheTvThereIsNobodyToBlame() {
        assertEquals(Order.NONE, at(1, low = true, sending = false))
    }
}
