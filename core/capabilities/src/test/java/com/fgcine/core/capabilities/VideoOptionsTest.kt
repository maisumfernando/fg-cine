package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.QualityPreset
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** As opções da tela, calculadas sobre o perfil medido no Pura 80 Pro. */
class VideoOptionsTest {
    private val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
    private val profile: DeviceProfile = json.decodeFromString(
        checkNotNull(javaClass.getResourceAsStream("/perfil_pura80pro.json")).bufferedReader().use { it.readText() },
    )

    @Test
    fun bothCodecsAreOfferedInHardware() {
        assertEquals(listOf(Mime.HEVC, Mime.AVC), VideoOptions.codecs(profile).map { it.mime })
    }

    @Test
    fun bitrateNeverPassesTheRealLimitOfTheEncoder() {
        val max = VideoOptions.maxBitrateBps(profile, Mime.HEVC)
        assertEquals(100_000_000, max)
        val best = VideoSettings(quality = QualityPreset.MAXIMA, fps = 30)
        assertEquals(99_532_800, VideoOptions.bitrateBps(best, max))
        assertEquals(100_000_000, VideoOptions.bitrateBps(best.copy(mime = Mime.AVC), max))
    }

    @Test
    fun presetsStayDifferentWhenTheBestOnePassesTheEncoderLimit() {
        val max = 100_000_000
        // 4K em H.264 e 4K a 60 em HEVC: a Alta e a Máxima pediriam mais que o limite e ficavam iguais.
        for (base in listOf(VideoSettings(fps = 30, mime = Mime.AVC), VideoSettings(fps = 60), VideoSettings(fps = 60, mime = Mime.AVC))) {
            val rates = QualityPreset.entries.map { VideoOptions.bitrateBps(base.copy(quality = it), max) }
            assertEquals(listOf(50_000_000, 80_000_000, 100_000_000), rates)
            assertTrue(VideoOptions.qualityIsCapped(base, max))
        }
        assertTrue(!VideoOptions.qualityIsCapped(VideoSettings(fps = 30), max))
    }

    @Test
    fun presetsGrowAndTwentyFourKeepsThePerFrameQuality() {
        val max = 100_000_000
        val standard = VideoOptions.bitrateBps(VideoSettings(quality = QualityPreset.PADRAO, fps = 30), max)
        val high = VideoOptions.bitrateBps(VideoSettings(quality = QualityPreset.ALTA, fps = 30), max)
        assertTrue(standard < high)
        assertEquals(high, VideoOptions.bitrateBps(VideoSettings(quality = QualityPreset.ALTA, fps = 24), max))
    }

    @Test
    fun smallSizesKeepAUsableBitrate() {
        val low = VideoOptions.bitrateBps(VideoSettings(width = 320, height = 240, quality = QualityPreset.PADRAO), 100_000_000)
        assertEquals(2_000_000, low)
    }

    @Test
    fun lensPillsLookLikeTheNativeApp() {
        // No teste de zoom, a câmera 0 passou da lente 2 para a 5 entre 3,5× e 5×: sem ajuste, a tele fica em 5×.
        val lenses = VideoOptions.backLenses(profile)
        assertEquals(listOf("0.6×", "1×", "2×", "5×", "10×"), lenses.map { it.label })
        assertEquals("4", lenses[0].cameraId)
        assertEquals("0", lenses[1].cameraId)
        assertTrue(lenses[2].digital)
        assertEquals(5f, lenses[3].zoomRatio, 0f)
        assertTrue(lenses[4].digital)
        // O app nativo chama a tele de 4×; a calibração feita no aparelho vale mais que tudo.
        assertEquals(listOf("0.6×", "1×", "2×", "4×", "10×"), VideoOptions.backLenses(profile, 4f).map { it.label })
        assertEquals("4.2×", VideoOptions.backLenses(profile, 4f, calibratedTele = 4.2f)[3].label)
    }

    @Test
    fun theMacroLensIsTheOneThatFocusesClosest() {
        val macro = checkNotNull(VideoOptions.macroLens(profile))
        assertEquals("4", macro.cameraId)
        assertTrue(macro.macro)
        assertTrue(macro.zoomRatio in 1.4f..1.7f)
    }

    @Test
    fun withoutMeasurementTheOverrideDefinesTheTele() {
        val declared = profile.copy(cameras = profile.cameras.map { it.copy(tests = com.fgcine.core.capabilities.model.CameraTests()) })
        assertEquals(listOf("0.6×", "1×", "2×", "5×", "10×"), VideoOptions.backLenses(declared, teleZoomFromOverride = 5f).map { it.label })
        // Sem medição e sem ajuste: um zoom digital honesto, sem fingir que há tele.
        assertEquals(listOf("0.6×", "1×", "2×"), VideoOptions.backLenses(declared).map { it.label })
    }

    @Test
    fun deviceFileForThePura80ProIsValid() {
        val text = java.io.File("../../device_overrides/huawei_lmr-lx9.json").readText()
        val overrides = json.decodeFromString<DeviceOverrides>(text)
        assertEquals(4f, overrides.teleZoomRatio)
        assertTrue(checkNotNull(overrides.videoFpsTag).endsWith("hw-video-fps"))
        assertEquals(listOf(60), overrides.measuredRates["0"]?.get("3840x2160"))
        // 4K a 60 na frontal, medido no aparelho em 22/12/2026: já vem pronto, com o pedido que funcionou.
        assertEquals(listOf(30, 60), overrides.measuredRates["1"]?.get("3840x2160"))
        assertEquals("video_pro_grande", overrides.measuredRecipes["1"]?.get("3840x2160@60"))
        // A cena 28 da Huawei corrompe a imagem do 4K60 neste aparelho: não pode voltar ao arquivo.
        assertTrue(overrides.directSessionTags.isEmpty())
    }

    @Test
    fun emptyProfileOffersNothingInsteadOfCrashing() {
        val empty = DeviceProfile()
        assertTrue(VideoOptions.backLenses(empty).isEmpty())
        assertTrue(VideoOptions.codecs(empty).isEmpty())
    }
}
