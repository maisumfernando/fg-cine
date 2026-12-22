package com.fgcine.core.monitor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorPlanTest {
    private fun size(plan: MonitorPlan) = plan.width to plan.height

    @Test fun deitadoEncheATv() {
        assertEquals(1920 to 1080, size(MonitorPlan.of(16f / 9, upright = false, cameraFps = 30)))
        assertEquals(1440 to 1080, size(MonitorPlan.of(4f / 3, upright = false, cameraFps = 30)))
        assertEquals(1920 to 804, size(MonitorPlan.of(2.39f, upright = false, cameraFps = 24)))
        assertEquals(1080 to 1080, size(MonitorPlan.of(1f, upright = false, cameraFps = 30)))
    }

    @Test fun emPeAAlturaEhMaior() {
        assertEquals(1080 to 1920, size(MonitorPlan.of(16f / 9, upright = true, cameraFps = 30)))
        assertEquals(608 to 1080, size(MonitorPlan.of(16f / 9, upright = true, cameraFps = 30, tallAllowed = false)))
    }

    @Test fun oRitmoAcompanhaACamera() {
        assertEquals(24, MonitorPlan.of(16f / 9, false, 24).fps)
        assertEquals(30, MonitorPlan.of(16f / 9, false, 60).fps)
        assertEquals(25, MonitorPlan.of(16f / 9, false, 50).fps)
        assertEquals(30, MonitorPlan.of(16f / 9, false, 120).fps)
        assertEquals(30, MonitorPlan.of(16f / 9, false, 0).fps)
    }

    @Test fun aGravacaoPesadaTemPrioridade() {
        val heavy = MonitorPlan.of(16f / 9, false, 60, recordingPixels = 3_840L * 2_160 * 60)
        assertEquals(1280 to 720, size(heavy))
        assertEquals(1920 to 1080, size(MonitorPlan.of(16f / 9, false, 30, recordingPixels = 3_840L * 2_160 * 30)))
        assertTrue(heavy.bitrateBps < 7_000_000)
    }

    /** Cabeçalhos de verdade, conferidos com o ffmpeg: o vídeo decodifica igual e passa a dizer que nada vem fora de ordem. */
    @Test fun oCabecalhoAvisaQueNadaVemForaDeOrdem() {
        fun apply(hex: String) = LowDelaySps.apply(byteArrayOf(0, 0, 0, 1) + hex.unhex() + byteArrayOf(0, 0, 0, 1, 0x68, 1, 2)).hex()
        assertEquals("sem as informações de exibição", "000000016742c028da01e0089f9601e1108d40" + "00000001680102", apply("6742c028da01e0089f95"))
        val main = apply("674d401fda014016ec05a808080a000003000200000300781e306540")
        assertEquals("com elas", main, LowDelaySps.apply(main.unhex()).hex())
    }

    @Test fun oCabecalhoQueNaoSeEntendeVoltaComoVeio() {
        val odd = byteArrayOf(0, 0, 0, 1, 0x67, 1)
        assertArrayEquals(odd, LowDelaySps.apply(odd))
        assertArrayEquals(byteArrayOf(), LowDelaySps.apply(byteArrayOf()))
    }
}
