package com.fgcine.core.encoder.mp4

/** O que descreve uma trilha no arquivo. [sampleEntry] é a caixa pronta, igual no arquivo em gravação e no fechado. */
class TrackConfig(
    val video: Boolean,
    val timescale: Int,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val sampleEntry: ByteArray,
) {
    companion object {
        const val VIDEO_TIMESCALE = 90_000
        const val MIME_AVC = "video/avc"
        const val MIME_HEVC = "video/hevc"

        /** @param parameterSets o que o codificador entrega antes do primeiro quadro (csd-0 e csd-1, em sequência). */
        fun video(mime: String, width: Int, height: Int, rotationDegrees: Int, parameterSets: ByteArray): TrackConfig {
            val hevc = mime == MIME_HEVC
            val config = if (hevc) hevcConfig(parameterSets) else avcConfig(parameterSets)
            val entry = ByteSink(512).apply {
                box(if (hevc) "hvc1" else "avc1") {
                    zeros(6)
                    u16(1)
                    zeros(16)
                    u16(width)
                    u16(height)
                    u32(0x00480000)
                    u32(0x00480000)
                    u32(0)
                    u16(1)
                    zeros(32)
                    u16(0x18)
                    u16(0xFFFF)
                    box(if (hevc) "hvcC" else "avcC") { bytes(config) }
                    // Rec.709 em faixa limitada: sem isto alguns programas adivinham a cor pelo tamanho do quadro.
                    box("colr") {
                        ascii("nclx")
                        u16(1)
                        u16(1)
                        u16(1)
                        u8(0)
                    }
                    box("pasp") {
                        u32(1)
                        u32(1)
                    }
                }
            }
            return TrackConfig(true, VIDEO_TIMESCALE, width, height, rotationDegrees, entry.toByteArray())
        }

        fun audio(sampleRate: Int, channels: Int, bitrateBps: Int, specificConfig: ByteArray): TrackConfig {
            val entry = ByteSink(256).apply {
                box("mp4a") {
                    zeros(6)
                    u16(1)
                    zeros(8)
                    u16(channels)
                    u16(16)
                    u32(0)
                    u32(sampleRate shl 16)
                    fullBox("esds", 0, 0) {
                        val decoder = 13 + 2 + specificConfig.size
                        u8(0x03)
                        u8(3 + 2 + decoder + 3)
                        u16(0)
                        u8(0)
                        u8(0x04)
                        u8(decoder)
                        u8(0x40)
                        u8(0x15)
                        u24(0x001800)
                        u32(bitrateBps)
                        u32(bitrateBps)
                        u8(0x05)
                        u8(specificConfig.size)
                        bytes(specificConfig)
                        u8(0x06)
                        u8(1)
                        u8(2)
                    }
                }
            }
            return TrackConfig(false, sampleRate, 0, 0, 0, entry.toByteArray())
        }

        private fun avcConfig(sets: ByteArray): ByteArray {
            val sps = ArrayList<ByteArray>()
            val pps = ArrayList<ByteArray>()
            NalUnits.forEach(sets, 0, sets.size) { start, end ->
                if (end > start) {
                    when (sets[start].toInt() and 0x1F) {
                        7 -> sps += sets.copyOfRange(start, end)
                        8 -> pps += sets.copyOfRange(start, end)
                    }
                }
            }
            check(sps.isNotEmpty() && pps.isNotEmpty() && sps[0].size >= 4) { "O codificador não informou o cabeçalho do vídeo." }
            return ByteSink(256).apply {
                u8(1)
                u8(sps[0][1].toInt())
                u8(sps[0][2].toInt())
                u8(sps[0][3].toInt())
                u8(0xFF)
                u8(0xE0 or sps.size)
                sps.forEach {
                    u16(it.size)
                    bytes(it)
                }
                u8(pps.size)
                pps.forEach {
                    u16(it.size)
                    bytes(it)
                }
                if ((sps[0][1].toInt() and 0xFF) in HIGH_PROFILES) {
                    u8(0xFC or 1)
                    u8(0xF8)
                    u8(0xF8)
                    u8(0)
                }
            }.toByteArray()
        }

        private fun hevcConfig(sets: ByteArray): ByteArray {
            val units = LinkedHashMap<Int, ArrayList<ByteArray>>()
            NalUnits.forEach(sets, 0, sets.size) { start, end ->
                if (end > start + 2) {
                    val type = (sets[start].toInt() ushr 1) and 0x3F
                    if (type in 32..34) units.getOrPut(type) { ArrayList() } += sets.copyOfRange(start, end)
                }
            }
            val sps = checkNotNull(units[33]?.firstOrNull()) { "O codificador não informou o cabeçalho do vídeo." }
            val raw = NalUnits.unescape(sps, 0, sps.size)
            // Depois dos 2 bytes do cabeçalho: 4 bits do VPS, 3 de subcamadas, 1 de aninhamento, e então perfil e nível.
            val subLayers = (raw[2].toInt() ushr 1) and 0x07
            val nested = raw[2].toInt() and 1
            val bits = NalUnits.Bits(raw)
            bits.skip(16 + 8 + 96)
            if (subLayers > 0) {
                val profilePresent = BooleanArray(subLayers)
                val levelPresent = BooleanArray(subLayers)
                for (i in 0 until subLayers) {
                    profilePresent[i] = bits.bit() == 1
                    levelPresent[i] = bits.bit() == 1
                }
                for (i in subLayers until 8) bits.skip(2)
                for (i in 0 until subLayers) {
                    if (profilePresent[i]) bits.skip(88)
                    if (levelPresent[i]) bits.skip(8)
                }
            }
            bits.ue()
            val chroma = bits.ue()
            if (chroma == 3) bits.skip(1)
            bits.ue()
            bits.ue()
            if (bits.bit() == 1) repeat(4) { bits.ue() }
            val lumaDepth = bits.ue()
            val chromaDepth = bits.ue()
            return ByteSink(256).apply {
                u8(1)
                bytes(raw, 3, 12)
                u16(0xF000)
                u8(0xFC)
                u8(0xFC or (chroma and 3))
                u8(0xF8 or (lumaDepth and 7))
                u8(0xF8 or (chromaDepth and 7))
                u16(0)
                u8(((subLayers + 1) shl 3) or (nested shl 2) or 3)
                u8(units.size)
                for ((type, list) in units.toSortedMap()) {
                    u8(0x80 or type)
                    u16(list.size)
                    list.forEach {
                        u16(it.size)
                        bytes(it)
                    }
                }
            }.toByteArray()
        }

        private val HIGH_PROFILES = setOf(100, 110, 122, 144)
    }
}
