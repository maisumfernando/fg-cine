package com.fgcine.core.capabilities.model

import kotlinx.serialization.Serializable

/** Resultado de um teste ativo. Nunca se confunde "não testado" com "não funciona". */
@Serializable
enum class TestStatus {
    OK,
    LIMITADO,
    FALHOU,
    NAO_SUPORTADO,
    INCONCLUSIVO,
    PULADO_TEMPO,
    PULADO_TRAVOU,
    CAMERA_CAIU,
    SEM_PERMISSAO,
    NAO_EXECUTADO,
}

/** Como cada estado aparece nos textos: nunca o nome interno. */
val TestStatus?.label: String
    get() = when (this) {
        TestStatus.OK -> "ok"
        TestStatus.LIMITADO -> "limitado"
        TestStatus.FALHOU -> "falhou"
        TestStatus.NAO_SUPORTADO -> "não suportado"
        TestStatus.INCONCLUSIVO -> "inconclusivo"
        TestStatus.PULADO_TEMPO -> "pulado por tempo"
        TestStatus.PULADO_TRAVOU -> "pulado (travou antes)"
        TestStatus.CAMERA_CAIU -> "a câmera do sistema caiu"
        TestStatus.SEM_PERMISSAO -> "sem permissão"
        TestStatus.NAO_EXECUTADO, null -> "não executado"
    }

@Serializable
data class SizeEntry(val width: Int, val height: Int, val maxFps: Double? = null) {
    val megapixels: Double get() = width * height / 1_000_000.0
    val is4x3: Boolean get() = width > 0 && height > 0 && kotlin.math.abs(width.toDouble() / height - 4.0 / 3.0) < 0.02
    override fun toString(): String = "${width}x$height"
}

@Serializable
data class FpsRange(val min: Int, val max: Int) {
    val fixed: Boolean get() = min == max
    override fun toString(): String = "[$min,$max]"
}

@Serializable
data class HighSpeedEntry(val width: Int, val height: Int, val fpsMin: Int, val fpsMax: Int)

/** Um teste ativo de ISP: pede uma configuração e mede se a imagem mudou de verdade. */
@Serializable
data class IspTest(
    val status: TestStatus = TestStatus.NAO_EXECUTADO,
    val honored: Boolean? = null,
    val detail: String = "",
)

@Serializable
data class VideoTest(
    val label: String,
    val width: Int,
    val height: Int,
    val targetFps: Int,
    val sessionMode: String,
    val status: TestStatus,
    val codec: String? = null,
    val bitrateMbps: Double? = null,
    val captureFps: Double? = null,
    val encodedFps: Double? = null,
    val capturedFrames: Int = 0,
    val encodedFrames: Int = 0,
    val gaps: Int = 0,
    val p95IntervalMs: Double? = null,
    val maxIntervalMs: Double? = null,
    val failedCaptures: Int = 0,
    val detail: String = "",
    val route: String = "DIRETO",
    val medianFrameDurationMs: Double? = null,
    val medianExposureMs: Double? = null,
    val medianIso: Int? = null,
    val gpuDrawP95Ms: Double? = null,
    val thermalStatus: Int? = null,
)

/** Uma queda da câmera do sistema durante a sonda: o teste provável e se ela voltou. */
@Serializable
data class ServiceDrop(val afterTest: String, val recovered: Boolean, val waitedMs: Long, val reason: String = "")

@Serializable
data class PhysicalStreamTest(
    val physicalId: String,
    val status: TestStatus,
    val focalLengthMm: Float? = null,
    val detail: String = "",
)

/**
 * Duas lentes entregando imagem ao mesmo tempo, na mesma câmera: é o que permitiria passar de uma à outra sem parar a imagem.
 * @param fps quantos quadros por segundo cada uma entregou, a principal primeiro.
 */
@Serializable
data class LensPairTest(val physicalId: String, val status: TestStatus, val fps: List<Float> = emptyList(), val withPhoto: Boolean = false, val detail: String = "")

@Serializable
data class ZoomStep(val ratio: Float, val activePhysicalId: String?, val focalLengthMm: Float?)

@Serializable
data class CameraTests(
    val video: List<VideoTest> = emptyList(),
    val tonemapCurve: IspTest = IspTest(),
    val tonemapGamma: IspTest = IspTest(),
    val edgeOff: IspTest = IspTest(),
    val noiseReductionOff: IspTest = IspTest(),
    val manualWhiteBalance: IspTest = IspTest(),
    val manualExposure: IspTest = IspTest(),
    val manualIso: IspTest = IspTest(),
    val tenBit: IspTest = IspTest(),
    val physicalStreams: List<PhysicalStreamTest> = emptyList(),
    val lensPairs: List<LensPairTest> = emptyList(),
    val zoomSteps: List<ZoomStep> = emptyList(),
)

@Serializable
data class CameraFacts(
    val id: String,
    val listed: Boolean = true,
    val facing: String = "desconhecida",
    val hardwareLevel: String = "DESCONHECIDO",
    val capabilities: Set<String> = emptySet(),
    val isLogical: Boolean = false,
    val physicalIds: List<String> = emptyList(),
    val focalLengthsMm: List<Float> = emptyList(),
    val apertures: List<Float> = emptyList(),
    val sensorWidthMm: Float? = null,
    val sensorHeightMm: Float? = null,
    val horizontalFovDeg: Double? = null,
    val minFocusDistanceDiopters: Float? = null,
    val zoomRatioMin: Float? = null,
    val zoomRatioMax: Float? = null,
    val maxDigitalZoom: Float? = null,
    val isoMin: Int? = null,
    val isoMax: Int? = null,
    val exposureMinNs: Long? = null,
    val exposureMaxNs: Long? = null,
    val fpsRanges: List<FpsRange> = emptyList(),
    val highSpeed: List<HighSpeedEntry> = emptyList(),
    val videoSizes: List<SizeEntry> = emptyList(),
    val formats: Map<String, List<SizeEntry>> = emptyMap(),
    val highResolutionFormats: Map<String, List<SizeEntry>> = emptyMap(),
    val dynamicRangeProfiles: List<String> = emptyList(),
    val opticalStabilization: List<String> = emptyList(),
    val videoStabilization: List<String> = emptyList(),
    val tonemapModes: List<String> = emptyList(),
    val tonemapMaxCurvePoints: Int? = null,
    val edgeModes: List<String> = emptyList(),
    val noiseReductionModes: List<String> = emptyList(),
    val awbModes: List<String> = emptyList(),
    val afModes: List<String> = emptyList(),
    val aeModes: List<String> = emptyList(),
    val antibandingModes: List<String> = emptyList(),
    val faceDetectModes: List<String> = emptyList(),
    val oisDataModes: List<String> = emptyList(),
    val maxRegionsAe: Int = 0,
    val maxRegionsAf: Int = 0,
    val maxRegionsAwb: Int = 0,
    val aeLockAvailable: Boolean = false,
    val awbLockAvailable: Boolean = false,
    val zslRequestKey: Boolean = false,
    val extensions: List<String> = emptyList(),
    val requestKeys: Set<String> = emptySet(),
    val vendorKeyCount: Int = 0,
    val tests: CameraTests = CameraTests(),
) {
    val isBack: Boolean get() = facing == FACING_BACK
    val isFront: Boolean get() = facing == FACING_FRONT
    val usable: Boolean get() = "BACKWARD_COMPATIBLE" in capabilities

    fun hasFixedRange(fps: Int): Boolean = fpsRanges.any { it.min == fps && it.max == fps }
    fun hasRangeUpTo(fps: Int): Boolean = fpsRanges.any { it.max == fps }
    fun hasHighSpeed(width: Int, height: Int, fps: Int): Boolean =
        highSpeed.any { it.width == width && it.height == height && it.fpsMax == fps }

    fun hasVideoSize(width: Int, height: Int): Boolean = videoSizes.any { it.width == width && it.height == height }

    fun maxFpsAt(width: Int, height: Int): Double? =
        videoSizes.firstOrNull { it.width == width && it.height == height }?.maxFps

    fun videoTest(label: String): VideoTest? = tests.video.firstOrNull { it.label == label }

    companion object {
        const val FACING_BACK = "traseira"
        const val FACING_FRONT = "frontal"
        const val FACING_EXTERNAL = "externa"
    }
}

@Serializable
data class EncoderFacts(
    val name: String,
    val mime: String,
    val hardware: Boolean,
    val softwareOnly: Boolean,
    val vendor: Boolean,
    val maxInstances: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val maxWidth: Int,
    val maxHeight: Int,
    val profiles: List<String>,
    val bitrateModes: List<String>,
    val sizeRateSupport: Map<String, Boolean> = emptyMap(),
) {
    val supportsMain10: Boolean get() = profiles.any { it.contains("10") }
}

@Serializable
data class EncoderStressSpec(
    val mime: String,
    val codec: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val tenBit: Boolean,
    val requestedBitrateMbps: Double,
    val configuredBitrateMbps: Double,
    val encodedFrames: Int = 0,
    val expectedFrames: Int = 0,
    val measuredBitrateMbps: Double = 0.0,
    val measuredFps: Double = 0.0,
    val outputFormat: String = "",
    val error: String? = null,
    val colorVariant: String? = null,
)

/** Teste real de codificação: quadros gerados pela GPU, em tempo real, para um ou dois codificadores. */
@Serializable
data class EncoderStressResult(
    val label: String,
    val status: TestStatus,
    val durationMs: Long = 0,
    val sourceDroppedFrames: Int = 0,
    val encoders: List<EncoderStressSpec> = emptyList(),
    val thermalStatusBefore: Int? = null,
    val thermalStatusAfter: Int? = null,
    val batteryTempBeforeC: Double? = null,
    val batteryTempAfterC: Double? = null,
    val detail: String = "",
    val tenBitAttempt: Boolean = false,
)

@Serializable
data class CaptureAttempt(
    val label: String,
    val source: String,
    val sampleRate: Int,
    val channels: Int,
    val encoding: String,
    val opened: Boolean,
    val bytesRead: Int = 0,
    val peak: Double? = null,
    val error: String? = null,
)

@Serializable
data class MicFacts(val description: String, val location: String, val directionality: String)

@Serializable
data class AudioFacts(
    val permissionGranted: Boolean = false,
    val inputDeviceTypes: List<String> = emptyList(),
    val microphones: List<MicFacts> = emptyList(),
    val unprocessedProperty: Boolean? = null,
    val preferredDirectionAccepted: Boolean? = null,
    val noiseSuppressor: Boolean = false,
    val captures: List<CaptureAttempt> = emptyList(),
) {
    fun works(source: String? = null, encoding: String? = null, sampleRate: Int? = null, channels: Int? = null): Boolean =
        captures.any {
            it.opened && it.bytesRead > 0 &&
                (source == null || it.source == source) &&
                (encoding == null || it.encoding == encoding) &&
                (sampleRate == null || it.sampleRate == sampleRate) &&
                (channels == null || it.channels == channels)
        }
}

@Serializable
data class SystemFacts(
    val manufacturer: String = "",
    val brand: String = "",
    val model: String = "",
    val device: String = "",
    val buildFingerprint: String = "",
    val androidRelease: String = "",
    val sdkInt: Int = 0,
    val securityPatch: String = "",
    val emuiVersion: String? = null,
    val harmonyVersion: String? = null,
    val socModel: String? = null,
    val glRenderer: String? = null,
    val glVendor: String? = null,
    val glVersion: String? = null,
    val glEsMajor: Int = 0,
    val glEsMinor: Int = 0,
    val glExtensions: Set<String> = emptySet(),
    val eglExtensions: Set<String> = emptySet(),
    val eglRgba1010102: Boolean = false,
    val eglRgba16f: Boolean = false,
    val glFloatColorBuffer: Boolean = false,
    val vulkanLevel: Int? = null,
    val vulkanVersion: String? = null,
    val displayWidth: Int = 0,
    val displayHeight: Int = 0,
    val displayHdrTypes: List<String> = emptyList(),
    val displayWideGamut: Boolean = false,
    val cutoutRects: List<String> = emptyList(),
    val gyroscopeName: String? = null,
    val gyroscopeMaxHz: Double? = null,
    val gyroscopeMeasuredHz: Double? = null,
    val accelerometerPresent: Boolean = false,
    val thermalStatusAvailable: Boolean = false,
    val thermalHeadroomAvailable: Boolean = false,
    val sustainedPerformance: Boolean = false,
    val heicImageEncoder: Boolean = false,
    val huaweiCameraEnginePackages: List<String> = emptyList(),
    val huaweiCameraEngineClasses: List<String> = emptyList(),
    val huaweiEngineLibraries: List<String> = emptyList(),
    val huaweiEngineModes: List<String> = emptyList(),
    val hmsCorePresent: Boolean = false,
    val googleServicesPresent: Boolean = false,
    val usbHost: Boolean = false,
    val wifiDirect: Boolean = false,
)

/**
 * O que o aparelho realmente libera. É gerado pela Sonda e é a única fonte de verdade
 * para decidir quais recursos aparecem na interface (seção 3.1 da especificação).
 */
@Serializable
data class DeviceProfile(
    val generatedAtIso: String = "",
    val durationMs: Long = 0,
    val cameraPermission: Boolean = false,
    val system: SystemFacts = SystemFacts(),
    val cameras: List<CameraFacts> = emptyList(),
    val hiddenOpenableIds: List<String> = emptyList(),
    val concurrentCameraSets: List<List<String>> = emptyList(),
    val encoders: List<EncoderFacts> = emptyList(),
    val stress: List<EncoderStressResult> = emptyList(),
    val audio: AudioFacts = AudioFacts(),
    val cameraServiceDrops: List<ServiceDrop> = emptyList(),
) {
    val mainBack: CameraFacts?
        get() = cameras.filter { it.isBack && it.usable }.minWithOrNull(cameraOrder)
    val mainFront: CameraFacts?
        get() = cameras.filter { it.isFront && it.usable }.minWithOrNull(cameraOrder)

    fun encodersFor(mime: String): List<EncoderFacts> = encoders.filter { it.mime == mime }
    fun hardwareEncodersFor(mime: String): List<EncoderFacts> = encodersFor(mime).filter { it.hardware }
    /** O último resultado com esse nome: as tentativas recusadas vêm antes do que valeu. */
    fun stressResult(label: String): EncoderStressResult? = stress.lastOrNull { it.label == label }
}

private val cameraOrder = compareBy<CameraFacts>({ !it.listed }, { it.id.toIntOrNull() ?: Int.MAX_VALUE }, { it.id })

object Mime {
    const val HEVC = "video/hevc"
    const val AVC = "video/avc"
    const val AV1 = "video/av01"
    const val APV = "video/apv"
}

object StressLabels {
    const val SINGLE = "4K30 150 Mbps"
    const val DUAL = "4K30 + 1080p30"
}
