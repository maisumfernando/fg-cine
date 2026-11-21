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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** As opções da tela, calculadas sobre o perfil medido no Pura 80 Pro. */
class VideoOptionsTest {
    private val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
    private val profile: DeviceProfile = json.decodeFromString(
        checkNotNull(javaClass.getResourceAsStream("/perfil_pura80pro.json")).bufferedReader().use { it.readText() },
    )
    private val main: CameraFacts get() = checkNotNull(profile.mainBack)
    private val front: CameraFacts get() = checkNotNull(profile.mainFront)

    @Test
    fun mainCameraOffersTheRealResolutions() {
        assertEquals(listOf("4K", "2.7K", "1080p", "720p"), VideoOptions.resolutions(profile, main).map { it.label })
    }

    @Test
    fun frontCameraHasNoFourK() {
        val labels = VideoOptions.resolutions(profile, front).map { it.label }
        assertFalse("4K" in labels)
        assertTrue("2.7K" in labels)
    }

    /** A frontal não anuncia 4K, mas o autodiagnóstico gravou 4K a 30 nela: vira opção só nessa taxa, pelo caminho direto. */
    @Test
    fun frontCameraOffersFourKOnlyAtTheMeasuredRate() {
        val measured = mapOf("3840x2160" to listOf(30))
        assertTrue("4K" in VideoOptions.resolutions(profile, front, measured).map { it.label })
        assertEquals(listOf(30), VideoOptions.frameRates(front, 3840, 2160, measured = measured).map { it.fps })
        assertTrue(VideoOptions.frameRates(front, 3840, 2160).isEmpty())
        val chosen = VideoOptions.coerce(VideoSettings(fps = 60), profile, front, measured)
        assertEquals(3840, chosen.width)
        assertEquals(30, chosen.fps)
        assertTrue(VideoOptions.usesDirectPath(chosen, measured))
        // Sem a medição (outra proporção ou log), volta ao maior tamanho anunciado.
        assertEquals(2720, VideoOptions.coerce(VideoSettings(fps = 60), profile, front).width)
    }

    @Test
    fun fourKOffersUpToThirtyAndFullHdUpToSixty() {
        assertEquals(listOf(24, 25, 30), VideoOptions.frameRates(main, 3840, 2160).map { it.fps })
        assertEquals(listOf(24, 25, 30, 60), VideoOptions.frameRates(main, 1920, 1080).map { it.fps })
        val measured = mapOf("3840x2160" to listOf(60))
        assertEquals(listOf(24, 25, 30, 60), VideoOptions.frameRates(main, 3840, 2160, measured = measured).map { it.fps })
        assertEquals(60, VideoOptions.coerce(VideoSettings(fps = 60), profile, main, measured).fps)
        assertEquals(30, VideoOptions.coerce(VideoSettings(fps = 60), profile, main).fps)
        assertTrue(VideoOptions.usesDirectPath(VideoSettings(fps = 60), measured))
        assertFalse(VideoOptions.usesDirectPath(VideoSettings(fps = 30), measured))
        assertFalse(VideoOptions.usesDirectPath(VideoSettings(width = 1920, height = 1080, fps = 60), measured))
    }

    @Test
    fun frameRateWarningsComeFromTheDeviceFile() {
        val rates = VideoOptions.frameRates(main, 3840, 2160, mapOf(30 to "cai para 27"))
        assertEquals("cai para 27", rates.first { it.fps == 30 }.warning)
        assertEquals(null, rates.first { it.fps == 24 }.warning)
    }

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
    fun switchingToTheFrontCameraOnlyLowersTheChoice() {
        val coerced = VideoOptions.coerce(VideoSettings(width = 3840, height = 2160, fps = 30), profile, front)
        assertEquals(2720, coerced.width)
        assertEquals(1536, coerced.height)
        assertEquals(30, coerced.fps)
    }

    @Test
    fun rateThatTheSizeCannotReachIsLowered() {
        val coerced = VideoOptions.coerce(VideoSettings(width = 3840, height = 2160, fps = 60), profile, main)
        assertEquals(30, coerced.fps)
    }

    @Test
    fun validChoiceStaysUntouched() {
        val settings = VideoSettings(width = 1920, height = 1080, fps = 60, mime = Mime.AVC)
        assertEquals(settings, VideoOptions.coerce(settings, profile, main))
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
