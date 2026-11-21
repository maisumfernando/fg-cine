package com.fgcine.core.capabilities.probe

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import com.fgcine.core.capabilities.model.EncoderFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Lista todos os codificadores e decodificadores, com perfis, faixas e modos de taxa de bits. */
internal object CodecStaticProbe {
    private val hevcProfiles = mapOf(1 to "Main", 2 to "Main10", 4 to "MainStill", 4096 to "Main10HDR10", 8192 to "Main10HDR10Plus")
    private val avcProfiles = mapOf(
        1 to "Baseline", 2 to "Main", 4 to "Extended", 8 to "High", 16 to "High10", 32 to "High422", 64 to "High444",
        65536 to "ConstrainedBaseline", 524288 to "ConstrainedHigh",
    )
    private val av1Profiles = mapOf(1 to "Main8", 2 to "Main10", 4096 to "Main10HDR10", 8192 to "Main10HDR10Plus")

    private val sizeRates = listOf(
        Triple(3840, 2160, 24), Triple(3840, 2160, 30), Triple(3840, 2160, 60), Triple(3840, 2880, 30),
        Triple(1920, 1080, 30), Triple(1920, 1080, 60), Triple(1920, 1080, 120), Triple(1920, 1080, 240),
    )

    private fun profileName(mime: String, profile: Int): String {
        val table = when (mime) {
            MediaFormat.MIMETYPE_VIDEO_HEVC -> hevcProfiles
            MediaFormat.MIMETYPE_VIDEO_AVC -> avcProfiles
            MediaFormat.MIMETYPE_VIDEO_AV1 -> av1Profiles
            else -> emptyMap()
        }
        return table[profile] ?: "0x%x".format(profile)
    }

    private val bitrateModes = mapOf(
        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ to "CQ",
        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR to "VBR",
        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR to "CBR",
        3 to "CBR_FD",
    )

    fun probe(): Pair<List<EncoderFacts>, JsonElement> {
        val facts = ArrayList<EncoderFacts>()
        val raw = ArrayList<JsonElement>()
        val infos = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        for (info in infos) {
            for (type in info.supportedTypes) {
                val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                raw += runCatching { rawEntry(info, type, caps) }.getOrElse {
                    buildJsonObject {
                        put("nome", info.name)
                        put("tipo", type)
                        put("erro", it.describe())
                    }
                }
                if (info.isEncoder && caps?.videoCapabilities != null) {
                    runCatching { facts += encoderFacts(info, type, caps) }
                }
            }
        }
        return facts to JsonArray(raw)
    }

    private fun encoderFacts(info: MediaCodecInfo, type: String, caps: MediaCodecInfo.CodecCapabilities): EncoderFacts {
        val video = requireNotNull(caps.videoCapabilities)
        val encoder = caps.encoderCapabilities
        return EncoderFacts(
            name = info.name,
            mime = type,
            hardware = info.isHardwareAccelerated,
            softwareOnly = info.isSoftwareOnly,
            vendor = info.isVendor,
            maxInstances = caps.maxSupportedInstances,
            minBitrateBps = video.bitrateRange.lower,
            maxBitrateBps = video.bitrateRange.upper,
            maxWidth = video.supportedWidths.upper,
            maxHeight = video.supportedHeights.upper,
            profiles = caps.profileLevels.map { profileName(type, it.profile) }.distinct(),
            bitrateModes = bitrateModes.filterKeys { encoder?.isBitrateModeSupported(it) == true }.values.toList(),
            sizeRateSupport = sizeRates.associate { (w, h, fps) ->
                "${w}x$h@$fps" to runCatching { video.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(false)
            },
        )
    }

    private fun rawEntry(info: MediaCodecInfo, type: String, caps: MediaCodecInfo.CodecCapabilities?): JsonElement = buildJsonObject {
        put("nome", info.name)
        put("nome_canonico", info.canonicalName)
        put("tipo", type)
        put("codificador", info.isEncoder)
        put("hardware", info.isHardwareAccelerated)
        put("somente_software", info.isSoftwareOnly)
        put("fabricante", info.isVendor)
        put("apelido", info.isAlias)
        if (caps == null) return@buildJsonObject
        put("instancias_maximas", caps.maxSupportedInstances)
        put("formato_padrao", caps.defaultFormat?.toString().orEmpty())
        putJsonArray("perfis") {
            caps.profileLevels.forEach {
                add(JsonPrimitive("${profileName(type, it.profile)}@0x%x".format(it.level)))
            }
        }
        putJsonArray("formatos_de_cor") { caps.colorFormats.forEach { add(JsonPrimitive(it)) } }
        caps.videoCapabilities?.let { video ->
            put("taxa_de_bits_bps", "${video.bitrateRange.lower}..${video.bitrateRange.upper}")
            put("larguras", "${video.supportedWidths.lower}..${video.supportedWidths.upper}")
            put("alturas", "${video.supportedHeights.lower}..${video.supportedHeights.upper}")
            put("alinhamento", "${video.widthAlignment}x${video.heightAlignment}")
            put("taxas_de_quadros", "${video.supportedFrameRates.lower}..${video.supportedFrameRates.upper}")
            putJsonArray("pontos_de_desempenho") {
                video.supportedPerformancePoints.orEmpty().forEach { add(JsonPrimitive(it.toString())) }
            }
            put("taxas_alcancaveis", buildJsonObject {
                for ((w, h, _) in sizeRates.distinctBy { it.first to it.second }) {
                    val range = runCatching { video.getAchievableFrameRatesFor(w, h) }.getOrNull()
                    put("${w}x$h", range?.let { "${it.lower}..${it.upper}" }.orEmpty())
                }
            })
            put("suporte_tamanho_e_taxa", buildJsonObject {
                for ((w, h, fps) in sizeRates) {
                    put("${w}x$h@$fps", runCatching { video.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(false))
                }
            })
        }
        caps.encoderCapabilities?.let { encoder ->
            putJsonArray("modos_de_taxa") {
                bitrateModes.filterKeys { encoder.isBitrateModeSupported(it) }.values.forEach { add(JsonPrimitive(it)) }
            }
            put("complexidade", encoder.complexityRange?.toString().orEmpty())
            put("qualidade", encoder.qualityRange?.toString().orEmpty())
        }
        caps.audioCapabilities?.let { audio ->
            put("taxa_de_bits_bps", "${audio.bitrateRange.lower}..${audio.bitrateRange.upper}")
            put("canais_maximos", audio.maxInputChannelCount)
            putJsonArray("taxas_de_amostragem") { audio.supportedSampleRates?.forEach { add(JsonPrimitive(it)) } }
        }
    }
}
