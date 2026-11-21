package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.FeatureCatalog
import com.fgcine.core.capabilities.model.FpsRange
import com.fgcine.core.capabilities.model.HighSpeedEntry
import com.fgcine.core.capabilities.model.SizeEntry
import com.fgcine.core.capabilities.probe.SessionMode
import com.fgcine.core.capabilities.probe.VideoCombos
import com.fgcine.core.capabilities.probe.VideoRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCombosTest {
    private val uhd = SizeEntry(3840, 2160, 60.0)
    private val fhd = SizeEntry(1920, 1080, 60.0)

    private fun camera(
        sizes: List<SizeEntry> = listOf(uhd, fhd),
        ranges: List<FpsRange> = listOf(FpsRange(30, 30), FpsRange(60, 60)),
        highSpeed: List<HighSpeedEntry> = emptyList(),
        capabilities: Set<String> = setOf("BACKWARD_COMPATIBLE"),
        aeModes: List<String> = listOf("ON"),
    ) = CameraFacts(id = "0", videoSizes = sizes, fpsRanges = ranges, highSpeed = highSpeed, capabilities = capabilities, aeModes = aeModes)

    @Test
    fun mostImportantComboComesFirst() {
        assertEquals(FeatureCatalog.LABEL_4K30, VideoCombos.plan(camera()).first().label)
    }

    @Test
    fun fourK60IsLeftOutWhenTheSizeCannotReachIt() {
        val slow = camera(sizes = listOf(SizeEntry(3840, 2160, 30.0), fhd))
        assertFalse(VideoCombos.plan(slow).any { it.label == FeatureCatalog.LABEL_4K60 })
    }

    @Test
    fun cameraWithout4KStillGetsABaselineTest() {
        val front = camera(sizes = listOf(fhd, SizeEntry(1280, 720, 60.0)))
        val combos = VideoCombos.plan(front)
        assertEquals(FeatureCatalog.LABEL_1080P30, combos.first().label)
        assertFalse(combos.any { it.width == 3840 })
    }

    @Test
    fun fixed24IsUsedWhenItExists() {
        val combo = VideoCombos.plan(camera(ranges = listOf(FpsRange(24, 24), FpsRange(30, 30)))).first { it.fps == 24 }
        assertEquals(SessionMode.NORMAL, combo.mode)
        assertEquals(FeatureCatalog.LABEL_4K24, combo.label)
    }

    @Test
    fun manualFrameDurationIsTriedWhenThereIsNoFixed24() {
        val manual = camera(capabilities = setOf("BACKWARD_COMPATIBLE", "MANUAL_SENSOR"), aeModes = listOf("OFF", "ON"))
        val combo = VideoCombos.plan(manual).first { it.fps == 24 }
        assertEquals(SessionMode.DURACAO_MANUAL, combo.mode)
    }

    @Test
    fun no24AtAllWithoutManualControl() {
        assertFalse(VideoCombos.plan(camera()).any { it.fps == 24 })
    }

    @Test
    fun highSpeedPrefersConstrainedSessionAt1080p() {
        val cam = camera(highSpeed = listOf(HighSpeedEntry(1920, 1080, 30, 120), HighSpeedEntry(1920, 1080, 120, 120)))
        val combo = VideoCombos.planHighSpeed(cam).first { it.fps == 120 }
        assertEquals(SessionMode.ALTA_VELOCIDADE, combo.mode)
        assertEquals(FeatureCatalog.LABEL_1080P120, combo.label)
        assertEquals(FpsRange(120, 120), combo.fpsRange)
        // Sem prévia, o teste de alta velocidade derrubou a câmera do sistema no Pura 80 Pro.
        assertEquals(VideoRoute.PREVIA_E_CODIFICADOR, combo.route)
    }

    @Test
    fun highSpeedFallsBackToTheLargestAvailableSize() {
        val cam = camera(highSpeed = listOf(HighSpeedEntry(1280, 720, 240, 240), HighSpeedEntry(640, 480, 240, 240)))
        val combo = VideoCombos.planHighSpeed(cam).first { it.fps == 240 }
        assertEquals("720p240", combo.label)
        assertEquals(1280, combo.width)
    }

    @Test
    fun highSpeedNeverRunsInTheSafePass() {
        val cam = camera(highSpeed = listOf(HighSpeedEntry(1920, 1080, 120, 120), HighSpeedEntry(1920, 1080, 240, 240)))
        assertFalse(VideoCombos.plan(cam, includeGpu = true).any { it.mode == SessionMode.ALTA_VELOCIDADE })
    }

    @Test
    fun gpuRouteIsPlannedOnlyWhenAsked() {
        assertFalse(VideoCombos.plan(camera()).any { it.route == VideoRoute.GPU })
        val gpu = VideoCombos.plan(camera(), includeGpu = true).first { it.route == VideoRoute.GPU }
        assertEquals(FeatureCatalog.LABEL_4K30_GPU, gpu.label)
    }

    @Test
    fun cameraWithoutFourKAlsoTestsItsLargestWideSize() {
        val front = camera(sizes = listOf(SizeEntry(3584, 2688, 30.0), SizeEntry(2720, 1536, 30.0), SizeEntry(1920, 1080, 30.0)), ranges = listOf(FpsRange(30, 30)))
        val combos = VideoCombos.plan(front)
        assertEquals(FeatureCatalog.LABEL_1080P30, combos.first().label)
        assertTrue(combos.any { it.width == 2720 && it.height == 1536 })
    }

    @Test
    fun sixtyFpsAtFullHdWhenFourKStopsAtThirty() {
        // Caso real do Pura 80 Pro: [60,60] está na lista, mas 4K vai só até 30 fps.
        val cam = camera(sizes = listOf(SizeEntry(3840, 2160, 30.0), SizeEntry(1920, 1080, 60.0)))
        val combos = VideoCombos.plan(cam, includeGpu = true)
        assertFalse(combos.any { it.label == FeatureCatalog.LABEL_4K60 })
        assertTrue(combos.any { it.label == FeatureCatalog.LABEL_1080P60 })
    }

    @Test
    fun diagnosisTriesRangesUpToSixtyAndAFullHdComparison() {
        val cam = camera(ranges = listOf(FpsRange(14, 30), FpsRange(15, 60), FpsRange(30, 60), FpsRange(60, 60), FpsRange(30, 30)))
        val labels = VideoCombos.planThirtyFpsDiagnosis(cam).map { it.label }
        assertEquals(listOf("4K faixa 15-60", "4K faixa 30-60", "4K faixa 60-60", "1080p30 de comparação"), labels)
        assertTrue(VideoCombos.planThirtyFpsDiagnosis(camera(sizes = emptyList())).isEmpty())
        val withQhd = camera(sizes = listOf(SizeEntry(2720, 1536, 30.0)), ranges = listOf(FpsRange(30, 30)))
        assertEquals(listOf("2.7K30 de comparação"), VideoCombos.planThirtyFpsDiagnosis(withQhd).map { it.label })
    }

    @Test
    fun variableRangeIsAcceptedWhenThereIsNoFixedOne() {
        val cam = camera(ranges = listOf(FpsRange(15, 30), FpsRange(24, 30)))
        val combo = VideoCombos.plan(cam).first { it.label == FeatureCatalog.LABEL_4K30 }
        assertEquals(FpsRange(24, 30), combo.fpsRange)
    }

    @Test
    fun cameraWithoutVideoSizesPlansNothing() {
        assertTrue(VideoCombos.plan(camera(sizes = emptyList())).isEmpty())
    }

    @Test
    fun bitrateStaysWithinAGenerousRange() {
        assertEquals(99_532_800, VideoCombos.bitrateBps(3840, 2160, 30))
        assertEquals(150_000_000, VideoCombos.bitrateBps(3840, 2160, 60))
        assertEquals(8_000_000, VideoCombos.bitrateBps(640, 480, 30))
    }
}
