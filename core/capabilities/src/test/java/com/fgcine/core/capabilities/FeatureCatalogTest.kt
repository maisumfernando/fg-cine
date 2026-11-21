package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.model.AudioFacts
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.CameraTests
import com.fgcine.core.capabilities.model.CaptureAttempt
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.EncoderFacts
import com.fgcine.core.capabilities.model.EncoderStressResult
import com.fgcine.core.capabilities.model.EncoderStressSpec
import com.fgcine.core.capabilities.model.FeatureCatalog
import com.fgcine.core.capabilities.model.FeatureLevel
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.model.FpsRange
import com.fgcine.core.capabilities.model.HighSpeedEntry
import com.fgcine.core.capabilities.model.IspTest
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.model.PhysicalStreamTest
import com.fgcine.core.capabilities.model.ServiceDrop
import com.fgcine.core.capabilities.model.SizeEntry
import com.fgcine.core.capabilities.model.StressLabels
import com.fgcine.core.capabilities.model.SystemFacts
import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.model.VideoTest
import com.fgcine.core.capabilities.report.ReportText
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureCatalogTest {
    private val hevc = EncoderFacts(
        name = "c2.vendor.hevc.encoder",
        mime = Mime.HEVC,
        hardware = true,
        softwareOnly = false,
        vendor = true,
        maxInstances = 4,
        minBitrateBps = 1_000,
        maxBitrateBps = 200_000_000,
        maxWidth = 7680,
        maxHeight = 4320,
        profiles = listOf("Main", "Main10"),
        bitrateModes = listOf("VBR", "CBR"),
    )
    private val avc = hevc.copy(name = "c2.vendor.avc.encoder", mime = Mime.AVC, profiles = listOf("High"))

    private val goodSystem = SystemFacts(
        manufacturer = "Fabricante",
        model = "Modelo",
        sdkInt = 34,
        glEsMajor = 3,
        glEsMinor = 2,
        glFloatColorBuffer = true,
        gyroscopeName = "giroscópio",
        gyroscopeMeasuredHz = 400.0,
        accelerometerPresent = true,
        cutoutRects = listOf("(520,0-680,120)"),
        thermalStatusAvailable = true,
        thermalHeadroomAvailable = true,
        usbHost = true,
    )

    private val honored = IspTest(TestStatus.OK, honored = true, detail = "medido")
    private val ignored = IspTest(TestStatus.OK, honored = false, detail = "imagens iguais")

    private val richCamera = CameraFacts(
        id = "0",
        facing = CameraFacts.FACING_BACK,
        hardwareLevel = "LEVEL_3",
        capabilities = setOf("BACKWARD_COMPATIBLE", "MANUAL_SENSOR", "MANUAL_POST_PROCESSING", "RAW", "LOGICAL_MULTI_CAMERA"),
        isLogical = true,
        physicalIds = listOf("2", "3"),
        fpsRanges = listOf(FpsRange(24, 24), FpsRange(30, 30), FpsRange(60, 60)),
        videoSizes = listOf(SizeEntry(3840, 2160, 60.0), SizeEntry(3840, 2880, 30.0), SizeEntry(1920, 1080, 60.0)),
        highSpeed = listOf(HighSpeedEntry(1920, 1080, 120, 120), HighSpeedEntry(1920, 1080, 240, 240)),
        formats = mapOf(
            "JPEG" to listOf(SizeEntry(8160, 6120)),
            "YUV_420_888" to listOf(SizeEntry(1920, 1080)),
            "HEIC" to listOf(SizeEntry(4000, 3000)),
            "RAW_SENSOR" to listOf(SizeEntry(8160, 6120)),
            "JPEG_R" to listOf(SizeEntry(4000, 3000)),
        ),
        dynamicRangeProfiles = listOf("STANDARD", "HLG10"),
        tonemapModes = listOf("CONTRAST_CURVE", "FAST"),
        edgeModes = listOf("OFF", "FAST"),
        noiseReductionModes = listOf("OFF", "FAST"),
        awbModes = listOf("OFF", "AUTO", "DAYLIGHT", "CLOUDY_DAYLIGHT"),
        afModes = listOf("OFF", "AUTO", "CONTINUOUS_VIDEO"),
        aeModes = listOf("OFF", "ON"),
        antibandingModes = listOf("AUTO", "60HZ"),
        faceDetectModes = listOf("OFF", "SIMPLE"),
        opticalStabilization = listOf("OFF", "ON"),
        videoStabilization = listOf("OFF", "ON"),
        oisDataModes = listOf("OFF", "ON"),
        minFocusDistanceDiopters = 10f,
        maxRegionsAe = 1,
        maxRegionsAf = 1,
        aeLockAvailable = true,
        awbLockAvailable = true,
        extensions = listOf("BOKEH", "HDR", "NIGHT"),
        tests = CameraTests(
            video = listOf(
                VideoTest(FeatureCatalog.LABEL_4K30, 3840, 2160, 30, "NORMAL", TestStatus.OK, captureFps = 29.9, encodedFps = 29.9),
                VideoTest(FeatureCatalog.LABEL_4K60, 3840, 2160, 60, "NORMAL", TestStatus.OK, captureFps = 59.8, encodedFps = 59.8),
                VideoTest(FeatureCatalog.LABEL_4K24, 3840, 2160, 24, "NORMAL", TestStatus.OK, captureFps = 24.0, encodedFps = 24.0),
                VideoTest(FeatureCatalog.LABEL_1080P120, 1920, 1080, 120, "ALTA_VELOCIDADE", TestStatus.OK, captureFps = 119.5, encodedFps = 119.5),
                VideoTest(FeatureCatalog.LABEL_1080P240, 1920, 1080, 240, "ALTA_VELOCIDADE", TestStatus.OK, captureFps = 238.0, encodedFps = 238.0),
            ),
            tonemapCurve = honored,
            edgeOff = honored,
            noiseReductionOff = honored,
            manualWhiteBalance = honored,
            manualExposure = honored,
            tenBit = honored,
        ),
    )

    private val audio = AudioFacts(
        permissionGranted = true,
        unprocessedProperty = true,
        preferredDirectionAccepted = true,
        captures = listOf(
            CaptureAttempt("mic", "MIC", 48_000, 2, "PCM_16", true, 4096, 0.1),
            CaptureAttempt("cru", "UNPROCESSED", 48_000, 2, "PCM_16", true, 4096, 0.1),
            CaptureAttempt("24", "MIC", 48_000, 1, "PCM_24", true, 4096),
        ),
    )

    private val stressOk = listOf(
        EncoderStressResult(
            StressLabels.SINGLE,
            TestStatus.OK,
            encoders = listOf(EncoderStressSpec(Mime.HEVC, hevc.name, 3840, 2160, 30, true, 150.0, 150.0)),
            detail = "300/300 quadros",
        ),
        EncoderStressResult(StressLabels.DUAL, TestStatus.OK, detail = "ok"),
    )

    private val richProfile = DeviceProfile(
        cameraPermission = true,
        system = goodSystem,
        cameras = listOf(richCamera, CameraFacts(id = "1", facing = CameraFacts.FACING_FRONT, hardwareLevel = "FULL", capabilities = setOf("BACKWARD_COMPATIBLE"))),
        concurrentCameraSets = listOf(listOf("0", "1")),
        encoders = listOf(hevc, avc),
        stress = stressOk,
        audio = audio,
    )

    private fun level(profile: DeviceProfile, id: String): FeatureLevel =
        FeatureCatalog.evaluate(profile).first { it.id == id }.level

    private fun reason(profile: DeviceProfile, id: String): String =
        FeatureCatalog.evaluate(profile).first { it.id == id }.reason

    private fun DeviceProfile.withMain(transform: (CameraFacts) -> CameraFacts) =
        copy(cameras = cameras.map { if (it.id == "0") transform(it) else it })

    @Test
    fun profileSurvivesJsonRoundTrip() {
        // Guardado depois pelo app: é assim que as próximas fases vão ler o que o aparelho libera.
        val json = Json { allowSpecialFloatingPointValues = true }
        val text = json.encodeToString(DeviceProfile.serializer(), richProfile)
        val decoded = json.decodeFromString(DeviceProfile.serializer(), text)
        assertEquals(richProfile, decoded)
        assertEquals("0", decoded.mainBack?.id)
        assertEquals("1", decoded.mainFront?.id)
    }

    @Test
    fun verdictsAreSerializable() {
        val verdicts = FeatureCatalog.evaluate(richProfile)
        val text = Json.encodeToString(ListSerializer(FeatureVerdict.serializer()), verdicts)
        assertTrue(text.contains("mode.pro_video"))
    }

    // ---------- Casos vindos do primeiro relatório do Pura 80 Pro ----------

    @Test
    fun cameraServiceDropIsNotReportedAsMissingSupport() {
        val fallen = VideoTest(FeatureCatalog.LABEL_1080P120, 1920, 1080, 120, "ALTA_VELOCIDADE", TestStatus.CAMERA_CAIU, detail = "caiu")
        val profile = richProfile.withMain {
            val others = it.tests.video.filter { v -> v.label != FeatureCatalog.LABEL_1080P120 }
            it.copy(tests = it.tests.copy(video = others + fallen))
        }
        assertEquals(FeatureLevel.LIMITADO, level(profile, "video.1080p120"))
        assertTrue(reason(profile, "video.1080p120").contains("caiu"))
    }

    @Test
    fun fourK60IsUnavailableWhenTheSizeStopsAtThirtyEvenIfTheRangeIsListed() {
        val profile = richProfile.withMain {
            it.copy(
                videoSizes = listOf(SizeEntry(3840, 2160, 30.0), SizeEntry(1920, 1080, 60.0)),
                tests = it.tests.copy(video = it.tests.video.filter { v -> v.label != FeatureCatalog.LABEL_4K60 }),
            )
        }
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "video.4k60"))
        assertTrue(reason(profile, "video.4k60").contains("30 fps"))
    }

    @Test
    fun bitrateClampedByTheEncoderIsNotReportedAsReachingTheTarget() {
        val clamped = EncoderStressResult(
            StressLabels.SINGLE,
            TestStatus.OK,
            encoders = listOf(EncoderStressSpec(Mime.HEVC, hevc.name, 3840, 2160, 30, false, 150.0, 100.0)),
            detail = "300/300 quadros, 101 Mbps",
        )
        val profile = richProfile.copy(stress = listOf(clamped))
        assertEquals(FeatureLevel.LIMITADO, level(profile, "video.150mbps"))
        assertTrue(reason(profile, "video.150mbps").contains("100 Mbps"))
    }

    @Test
    fun tenBitRefusedByTheEncoderIsExplained() {
        val profile = richProfile.copy(
            stress = listOf(
                EncoderStressResult("${StressLabels.SINGLE} (10 bits, BT.709)", TestStatus.FALHOU, detail = "CodecException: Error 0x80001001", tenBitAttempt = true),
                EncoderStressResult(
                    StressLabels.SINGLE,
                    TestStatus.OK,
                    encoders = listOf(EncoderStressSpec(Mime.HEVC, hevc.name, 3840, 2160, 30, false, 150.0, 100.0)),
                ),
            ),
        )
        assertEquals(FeatureLevel.LIMITADO, level(profile, "video.hevc10"))
        assertTrue(reason(profile, "video.hevc10").contains("0x80001001"))
    }

    @Test
    fun manualExposureThatWorksWithoutBeingAnnouncedCounts() {
        val profile = richProfile.withMain { it.copy(capabilities = it.capabilities - "MANUAL_SENSOR") }
        assertEquals(FeatureLevel.DISPONIVEL, level(profile, "exposure.manual"))
        assertTrue(reason(profile, "exposure.manual").contains("sem o aparelho anunciar"))
    }

    @Test
    fun whiteBalanceIgnoredByTheIspFallsBackToTheGpu() {
        val profile = richProfile.withMain { it.copy(tests = it.tests.copy(manualWhiteBalance = ignored)) }
        assertEquals(FeatureLevel.LIMITADO, level(profile, "wb.kelvin"))
        assertTrue(reason(profile, "wb.kelvin").contains("GPU"))
    }

    @Test
    fun slowMotionNeedsAConfirmedRecording() {
        assertEquals(FeatureLevel.DISPONIVEL, level(richProfile, "mode.slowmo"))
        val profile = richProfile.withMain {
            val bad = it.tests.video.map { v -> if (v.targetFps >= 120) v.copy(status = TestStatus.CAMERA_CAIU) else v }
            it.copy(tests = it.tests.copy(video = bad))
        }
        assertEquals(FeatureLevel.LIMITADO, level(profile, "mode.slowmo"))
    }

    @Test
    fun lensesListedAsCamerasAreConfirmedOnlyByRecording() {
        fun lens(id: String, focal: Float, status: TestStatus) = CameraFacts(
            id = id,
            facing = CameraFacts.FACING_BACK,
            capabilities = setOf("BACKWARD_COMPATIBLE"),
            focalLengthsMm = listOf(focal),
            tests = CameraTests(video = listOf(VideoTest(FeatureCatalog.LABEL_4K30, 3840, 2160, 30, "NORMAL", status))),
        )
        val recorded = richProfile.copy(cameras = listOf(richCamera, lens("2", 8.5f, TestStatus.OK), lens("4", 2f, TestStatus.LIMITADO)))
        assertEquals(FeatureLevel.DISPONIVEL, level(recorded, "unlock.listed_lenses"))
        val notRecorded = richProfile.copy(cameras = listOf(richCamera, lens("2", 8.5f, TestStatus.CAMERA_CAIU), lens("4", 2f, TestStatus.CAMERA_CAIU)))
        assertEquals(FeatureLevel.LIMITADO, level(notRecorded, "unlock.listed_lenses"))
    }

    @Test
    fun reportWarnsAboutCameraServiceDrops() {
        val profile = richProfile.copy(cameraServiceDrops = listOf(ServiceDrop("camera.0.video.1080p120", recovered = true, waitedMs = 8_000)))
        val text = ReportText.build(profile, FeatureCatalog.evaluate(profile))
        assertTrue(text.contains("a câmera do sistema caiu"))
        assertTrue(text.contains("camera.0.video.1080p120"))
        assertTrue(text.contains("voltou em 8 s"))
    }

    @Test
    fun hiddenCameraNeverBecomesTheMainOne() {
        val hidden = richCamera.copy(id = "0", listed = false)
        val listed = richCamera.copy(id = "5")
        val profile = richProfile.copy(cameras = listOf(hidden, listed))
        assertEquals("5", profile.mainBack?.id)
    }

    @Test
    fun featureIdsAreUnique() {
        val ids = FeatureCatalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun everySectionFromEightOnwardIsCovered() {
        val sections = FeatureCatalog.all.map { it.section }.toSet()
        for (section in listOf("8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21")) {
            assertTrue("seção $section sem recursos", section in sections)
        }
    }

    @Test
    fun capableDeviceHasTheKeyFeaturesAvailable() {
        for (id in listOf("mode.pro_video", "mode.cine", "video.4k30", "video.24_native", "video.hevc10", "video.dual", "color.isp_log", "wb.kelvin", "photo.raw", "teleprompter.voice")) {
            assertEquals(id, FeatureLevel.DISPONIVEL, level(richProfile, id))
        }
    }

    @Test
    fun emptyProfileNeverCrashesAndHidesEverythingCameraRelated() {
        val verdicts = FeatureCatalog.evaluate(DeviceProfile())
        assertEquals(FeatureCatalog.all.size, verdicts.size)
        assertEquals(FeatureLevel.INDISPONIVEL, verdicts.first { it.id == "mode.video" }.level)
        assertTrue(verdicts.all { it.level == FeatureLevel.DISPONIVEL || it.reason.isNotBlank() })
    }

    @Test
    fun announcedButIgnoredControlIsNotAvailable() {
        // O caso principal da seção 2: o aparelho anuncia a curva de tom, mas ignora.
        val profile = richProfile.withMain { it.copy(tests = it.tests.copy(tonemapCurve = ignored)) }
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "color.isp_log"))
        assertTrue(reason(profile, "color.isp_log").contains("ignora"))
    }

    @Test
    fun skippedTestIsLimitedNotUnavailable() {
        // Não testado não pode ser confundido com não funciona.
        val skipped = IspTest(TestStatus.PULADO_TEMPO, detail = "sem tempo")
        val profile = richProfile.withMain { it.copy(tests = it.tests.copy(tonemapCurve = skipped)) }
        assertEquals(FeatureLevel.LIMITADO, level(profile, "color.isp_log"))
    }

    @Test
    fun legacyCameraLosesProMode() {
        val profile = richProfile.withMain { it.copy(hardwareLevel = "LEGACY") }
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "mode.pro_video"))
        assertTrue(reason(profile, "mode.pro_video").contains("LEGACY"))
    }

    @Test
    fun withoutManualSensorProModeIsUnavailable() {
        val profile = richProfile.withMain {
            it.copy(
                capabilities = it.capabilities - "MANUAL_SENSOR",
                tests = it.tests.copy(manualExposure = IspTest(TestStatus.NAO_SUPORTADO)),
            )
        }
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "exposure.manual"))
    }

    @Test
    fun cineFallsBackTo25Or30WithoutClean24() {
        // Seção 6: sem 48/120 fps, nunca fingir 24 limpo.
        val profile = richProfile.withMain {
            it.copy(
                fpsRanges = listOf(FpsRange(30, 30)),
                highSpeed = emptyList(),
                tests = it.tests.copy(video = it.tests.video.filter { v -> v.targetFps == 30 }),
            )
        }
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "video.24_native"))
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "video.24_decimated"))
        assertEquals(FeatureLevel.LIMITADO, level(profile, "mode.cine"))
        assertTrue(reason(profile, "mode.cine").contains("25 ou 30"))
    }

    @Test
    fun decimationFrom1080p120IsOnlyLimited() {
        val profile = richProfile.withMain {
            it.copy(
                fpsRanges = listOf(FpsRange(30, 30)),
                highSpeed = listOf(HighSpeedEntry(1920, 1080, 120, 120)),
                tests = it.tests.copy(video = it.tests.video.filter { v -> v.targetFps == 30 }),
            )
        }
        assertEquals(FeatureLevel.LIMITADO, level(profile, "video.24_decimated"))
        assertEquals(FeatureLevel.LIMITADO, level(profile, "exposure.nd_virtual"))
    }

    @Test
    fun measuredFramerateBeatsAnnouncedOne() {
        val profile = richProfile.withMain {
            val bad = it.tests.video.map { v ->
                if (v.label == FeatureCatalog.LABEL_4K60) v.copy(status = TestStatus.LIMITADO, encodedFps = 51.0) else v
            }
            it.copy(tests = it.tests.copy(video = bad))
        }
        assertEquals(FeatureLevel.LIMITADO, level(profile, "video.4k60"))
        assertTrue(reason(profile, "video.4k60").contains("51.0"))
    }

    @Test
    fun hevcTenBitReflectsTheRealEncodingTest() {
        val failed = richProfile.copy(
            stress = listOf(
                EncoderStressResult(
                    StressLabels.SINGLE,
                    TestStatus.FALHOU,
                    encoders = listOf(EncoderStressSpec(Mime.HEVC, hevc.name, 3840, 2160, 30, true, 150.0, 150.0)),
                    detail = "120/300 quadros",
                ),
            ),
        )
        assertEquals(FeatureLevel.LIMITADO, level(failed, "video.hevc10"))
        val noProfile = richProfile.copy(encoders = listOf(hevc.copy(profiles = listOf("Main")), avc))
        assertEquals(FeatureLevel.INDISPONIVEL, level(noProfile, "video.hevc10"))
    }

    @Test
    fun softwareOnlyCodecIsLimited() {
        val profile = richProfile.copy(encoders = listOf(hevc, avc, hevc.copy(name = "c2.android.av1.encoder", mime = Mime.AV1, hardware = false)))
        assertEquals(FeatureLevel.LIMITADO, level(profile, "video.av1"))
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "video.apv"))
    }

    @Test
    fun oldAndroidBlocksVersionGatedFeatures() {
        // O EMUI costuma informar uma API antiga: HLG e Ultra HDR dependem dela.
        val profile = richProfile.copy(system = goodSystem.copy(sdkInt = 31))
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "video.hlg"))
        assertTrue(reason(profile, "video.hlg").contains("API 31"))
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "photo.ultrahdr"))
    }

    @Test
    fun dualModeNeedsFrontAndBackTogether() {
        assertEquals(FeatureLevel.DISPONIVEL, level(richProfile, "mode.dual"))
        assertEquals(FeatureLevel.INDISPONIVEL, level(richProfile.copy(concurrentCameraSets = emptyList()), "mode.dual"))
    }

    @Test
    fun missingMicrophonePermissionIsExplained() {
        val profile = richProfile.copy(audio = AudioFacts(permissionGranted = false))
        assertEquals(FeatureLevel.INDISPONIVEL, level(profile, "teleprompter.voice"))
        assertTrue(reason(profile, "teleprompter.voice").contains("permissão"))
    }

    @Test
    fun missingCutoutOnlyLimitsTheTeleprompter() {
        val profile = richProfile.copy(system = goodSystem.copy(cutoutRects = emptyList()))
        assertEquals(FeatureLevel.LIMITADO, level(profile, "teleprompter.cutout"))
    }

    @Test
    fun huaweiEnginePresenceIsReportedHonestly() {
        val present = richProfile.copy(system = goodSystem.copy(huaweiCameraEnginePackages = listOf("com.huawei.camera")))
        assertEquals(FeatureLevel.LIMITADO, level(present, "unlock.huawei_sdk"))
        assertTrue(reason(present, "unlock.huawei_sdk").contains("SDK"))
        assertEquals(FeatureLevel.INDISPONIVEL, level(richProfile, "unlock.huawei_sdk"))
    }

    @Test
    fun physicalLensesReportedOnlyWhenAStreamOpened() {
        fun withStreams(vararg streams: PhysicalStreamTest) =
            richProfile.withMain { it.copy(tests = it.tests.copy(physicalStreams = streams.toList())) }

        assertEquals(FeatureLevel.LIMITADO, level(withStreams(), "unlock.physical_cameras"))
        assertEquals(FeatureLevel.INDISPONIVEL, level(withStreams(PhysicalStreamTest("2", TestStatus.FALHOU)), "unlock.physical_cameras"))
        assertEquals(FeatureLevel.LIMITADO, level(withStreams(PhysicalStreamTest("2", TestStatus.CAMERA_CAIU)), "unlock.physical_cameras"))
        assertEquals(FeatureLevel.DISPONIVEL, level(withStreams(PhysicalStreamTest("2", TestStatus.OK)), "unlock.physical_cameras"))
    }

    @Test
    fun reportEndsWithTheFeatureListAndHasEveryFeature() {
        val verdicts = FeatureCatalog.evaluate(richProfile)
        val text = ReportText.build(richProfile, verdicts)
        assertTrue(text.contains("== RECURSOS NESTE APARELHO =="))
        for (verdict in verdicts) assertTrue(verdict.name, text.contains(verdict.name))
        assertTrue(text.contains("✅"))
        val listStart = text.indexOf("== RECURSOS NESTE APARELHO ==")
        assertFalse(text.substring(listStart).contains("== CÂMERAS"))
    }

    @Test
    fun reportFlagsAnInterruptedPreviousRun() {
        val text = ReportText.build(DeviceProfile(), emptyList(), setOf("camera.0.video.4K60"), "camera.0.video.4K60")
        assertTrue(text.contains("ATENÇÃO"))
        assertTrue(text.contains("camera.0.video.4K60"))
    }
}
