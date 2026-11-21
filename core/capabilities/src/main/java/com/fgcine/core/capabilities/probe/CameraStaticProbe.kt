package com.fgcine.core.capabilities.probe

import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodec
import android.os.Build
import android.util.Range
import android.util.Rational
import android.util.Size
import android.util.SizeF
import androidx.annotation.RequiresApi
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.FpsRange
import com.fgcine.core.capabilities.model.HighSpeedEntry
import com.fgcine.core.capabilities.model.SizeEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.atan

/** Levanta tudo o que a câmera declara, inclusive as chaves de fabricante. */
internal object CameraStaticProbe {

    fun androidValueToJson(value: Any): JsonElement = when (value) {
        is Size -> JsonPrimitive("${value.width}x${value.height}")
        is SizeF -> JsonPrimitive("${value.width}x${value.height}")
        is Range<*> -> buildJsonObject {
            put("min", JsonValues.toJson(value.lower, ::androidValueToJson))
            put("max", JsonValues.toJson(value.upper, ::androidValueToJson))
        }
        is Rational -> JsonPrimitive("${value.numerator}/${value.denominator}")
        is Rect -> buildJsonArray {
            add(JsonPrimitive(value.left)); add(JsonPrimitive(value.top)); add(JsonPrimitive(value.right)); add(JsonPrimitive(value.bottom))
        }
        is Point -> JsonPrimitive("${value.x},${value.y}")
        is PointF -> JsonPrimitive("${value.x},${value.y}")
        else -> JsonPrimitive(value.toString())
    }

    private fun toJson(value: Any?): JsonElement = JsonValues.toJson(value, ::androidValueToJson)

    /** Valores de fabricante podem falhar ao serem lidos: um valor ruim não derruba a câmera inteira. */
    private fun <T> CameraCharacteristics.read(key: CameraCharacteristics.Key<T>): T? = runCatching { get(key) }.getOrNull()

    private fun keyNames(read: () -> List<String>): JsonElement = buildJsonArray {
        runCatching(read).getOrDefault(emptyList()).forEach { add(JsonPrimitive(it)) }
    }

    fun probe(manager: CameraManager, id: String, listed: Boolean): Pair<CameraFacts, JsonObject> {
        val chars = manager.getCameraCharacteristics(id)
        val map = chars.read(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

        val keys = runCatching { chars.keys }.getOrDefault(emptyList())
        val vendorNames = keys.map { it.name }.filterNot { it.startsWith("android.") }

        val facts = readFacts(id, listed, chars, map, vendorNames.size)

        val raw = buildJsonObject {
            put("id", id)
            put("listada", listed)
            put("fatos", probeJson.encodeToJsonElement(facts))
            put("tamanhos_por_formato", formatSizes(map))
            put("chaves_de_fabricante", buildJsonArray { vendorNames.forEach { add(JsonPrimitive(it)) } })
            putJsonObject("todas_as_chaves") {
                for (key in keys) {
                    val value = runCatching { toJson(chars.get(key)) }
                        .getOrElse { JsonPrimitive("<erro: ${it.describe()}>") }
                    put(key.name, value)
                }
            }
            put("chaves_de_pedido", keyNames { chars.availableCaptureRequestKeys.map { it.name } })
            put("chaves_de_resultado", keyNames { chars.availableCaptureResultKeys.map { it.name } })
            put("chaves_de_sessao", keyNames { chars.availableSessionKeys.orEmpty().map { it.name } })
            put("chaves_por_lente_fisica", keyNames { chars.availablePhysicalCameraRequestKeys.orEmpty().map { it.name } })
            put("chaves_que_exigem_permissao", keyNames { chars.keysNeedingPermission.map { it.name } })
        }
        return facts to raw
    }

    private fun readFacts(
        id: String,
        listed: Boolean,
        chars: CameraCharacteristics,
        map: StreamConfigurationMap?,
        vendorKeys: Int,
    ): CameraFacts {
        val focals = chars.read(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val sensor = chars.read(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val fov = if (sensor != null && focals != null && focals.isNotEmpty() && focals[0] > 0f) {
            Math.toDegrees(2 * atan((sensor.width / (2 * focals[0])).toDouble()))
        } else {
            null
        }
        val iso = chars.read(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exposure = chars.read(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val capabilities = CameraNames.names(
            chars.read(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),
            CameraNames.capabilities,
        ).toSet()
        val zoomRange = if (Build.VERSION.SDK_INT >= 30) chars.read(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        val requestKeys = runCatching { chars.availableCaptureRequestKeys.map { it.name }.toSet() }.getOrDefault(emptySet())

        return CameraFacts(
            id = id,
            listed = listed,
            facing = CameraNames.facing[chars.read(CameraCharacteristics.LENS_FACING)] ?: "desconhecida",
            hardwareLevel = CameraNames.hardwareLevels[chars.read(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)] ?: "DESCONHECIDO",
            capabilities = capabilities,
            isLogical = "LOGICAL_MULTI_CAMERA" in capabilities,
            physicalIds = runCatching { chars.physicalCameraIds.toList() }.getOrDefault(emptyList()),
            focalLengthsMm = focals?.toList().orEmpty(),
            apertures = chars.read(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty(),
            sensorWidthMm = sensor?.width,
            sensorHeightMm = sensor?.height,
            horizontalFovDeg = fov,
            minFocusDistanceDiopters = chars.read(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            zoomRatioMin = zoomRange?.lower,
            zoomRatioMax = zoomRange?.upper,
            maxDigitalZoom = chars.read(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM),
            isoMin = iso?.lower,
            isoMax = iso?.upper,
            exposureMinNs = exposure?.lower,
            exposureMaxNs = exposure?.upper,
            fpsRanges = chars.read(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.map { FpsRange(it.lower, it.upper) }.orEmpty(),
            highSpeed = highSpeed(map),
            videoSizes = videoSizes(map),
            formats = sizesByFormat(map, highResolution = false),
            highResolutionFormats = sizesByFormat(map, highResolution = true),
            dynamicRangeProfiles = if (Build.VERSION.SDK_INT >= 33) dynamicRanges(chars) else emptyList(),
            opticalStabilization = CameraNames.names(chars.read(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION), CameraNames.ois),
            videoStabilization = CameraNames.names(chars.read(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES), CameraNames.videoStabilization),
            tonemapModes = CameraNames.names(chars.read(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES), CameraNames.tonemapModes),
            tonemapMaxCurvePoints = chars.read(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS),
            edgeModes = CameraNames.names(chars.read(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES), CameraNames.edgeModes),
            noiseReductionModes = CameraNames.names(chars.read(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES), CameraNames.noiseModes),
            awbModes = CameraNames.names(chars.read(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES), CameraNames.awbModes),
            afModes = CameraNames.names(chars.read(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES), CameraNames.afModes),
            aeModes = CameraNames.names(chars.read(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES), CameraNames.aeModes),
            antibandingModes = CameraNames.names(chars.read(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES), CameraNames.antibandingModes),
            faceDetectModes = CameraNames.names(chars.read(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES), CameraNames.faceDetectModes),
            oisDataModes = CameraNames.names(chars.read(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES), CameraNames.oisData),
            maxRegionsAe = chars.read(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0,
            maxRegionsAf = chars.read(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0,
            maxRegionsAwb = chars.read(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB) ?: 0,
            aeLockAvailable = chars.read(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
            awbLockAvailable = chars.read(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true,
            zslRequestKey = "android.control.enableZsl" in requestKeys,
            requestKeys = requestKeys,
            vendorKeyCount = vendorKeys,
        )
    }

    @RequiresApi(33)
    private fun dynamicRanges(chars: CameraCharacteristics): List<String> {
        val profiles = chars.read(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles.orEmpty()
        return profiles.map { dynamicRangeNames[it] ?: "PERFIL_$it" }
    }

    private val dynamicRangeNames = mapOf(
        1L to "STANDARD", 2L to "HLG10", 4L to "HDR10", 8L to "HDR10_PLUS",
        16L to "DOLBY_VISION_10B_HDR_REF", 32L to "DOLBY_VISION_10B_HDR_REF_PO",
        64L to "DOLBY_VISION_10B_HDR_OEM", 128L to "DOLBY_VISION_10B_HDR_OEM_PO",
        256L to "DOLBY_VISION_8B_HDR_REF", 512L to "DOLBY_VISION_8B_HDR_REF_PO",
        1024L to "DOLBY_VISION_8B_HDR_OEM", 2048L to "DOLBY_VISION_8B_HDR_OEM_PO",
    )

    private fun highSpeed(map: StreamConfigurationMap?): List<HighSpeedEntry> {
        if (map == null) return emptyList()
        val sizes = runCatching { map.highSpeedVideoSizes }.getOrNull().orEmpty()
        return sizes.flatMap { size ->
            runCatching { map.getHighSpeedVideoFpsRangesFor(size) }.getOrNull().orEmpty().map { range ->
                HighSpeedEntry(size.width, size.height, range.lower, range.upper)
            }
        }.distinct()
    }

    private fun videoSizes(map: StreamConfigurationMap?): List<SizeEntry> {
        if (map == null) return emptyList()
        val sizes = runCatching { map.getOutputSizes(MediaCodec::class.java) }.getOrNull().orEmpty()
        return sizes.map { size ->
            val duration = runCatching { map.getOutputMinFrameDuration(MediaCodec::class.java, size) }.getOrDefault(0L)
            SizeEntry(size.width, size.height, maxFps(duration))
        }.sortedByDescending { it.width * it.height }
    }

    private fun sizesByFormat(map: StreamConfigurationMap?, highResolution: Boolean): Map<String, List<SizeEntry>> {
        if (map == null) return emptyMap()
        val formats = runCatching { map.outputFormats }.getOrNull() ?: return emptyMap()
        return formats.toList().associate { format ->
            val sizes = runCatching {
                if (highResolution) map.getHighResolutionOutputSizes(format) else map.getOutputSizes(format)
            }.getOrNull().orEmpty()
            CameraNames.format(format) to sizes.map { size ->
                val duration = runCatching { map.getOutputMinFrameDuration(format, size) }.getOrDefault(0L)
                SizeEntry(size.width, size.height, maxFps(duration))
            }.sortedByDescending { it.width * it.height }
        }.filterValues { it.isNotEmpty() }
    }

    private fun formatSizes(map: StreamConfigurationMap?): JsonElement = buildJsonObject {
        if (map == null) return@buildJsonObject
        put("resumo_do_sistema", map.toString())
        put("formatos_de_entrada", JsonValues.toJson(runCatching { map.inputFormats }.getOrNull()))
    }

    private fun maxFps(minFrameDurationNs: Long): Double? =
        if (minFrameDurationNs > 0) 1_000_000_000.0 / minFrameDurationNs else null

    @RequiresApi(31)
    fun extensions(manager: CameraManager, id: String): List<String> {
        val chars = manager.getCameraExtensionCharacteristics(id)
        return chars.supportedExtensions.map { CameraNames.extensions[it] ?: "EXTENSAO_$it" }
    }
}

internal val probeJson = Json {
    encodeDefaults = true
    explicitNulls = true
    prettyPrint = true
    prettyPrintIndent = " "
    allowSpecialFloatingPointValues = true
}
