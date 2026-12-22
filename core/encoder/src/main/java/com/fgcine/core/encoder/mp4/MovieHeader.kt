package com.fgcine.core.encoder.mp4

/** As amostras de uma trilha: tamanhos, durações, quadros inteiros e onde cada bloco está no arquivo. */
class SampleTable {
    val sizes = IntList()
    val durations = IntList()

    /** Os números (a partir de 1) dos quadros que não dependem de outros. */
    val syncSamples = IntList(256)
    val chunkOffsets = LongList()
    val chunkCounts = IntList(256)

    /** Quanto a primeira amostra começa depois do zero do arquivo, na escala da trilha. */
    var startTicks = 0L

    /** Soma das durações. */
    var totalTicks = 0L

    fun chunk(offset: Long, count: Int) {
        chunkOffsets.add(offset)
        chunkCounts.add(count)
    }
}

/** Monta o cabeçalho do filme: o curto, de um arquivo ainda em gravação, e o completo, de um fechado. */
internal object MovieHeader {
    private const val MOVIE_TIMESCALE = 1_000

    fun fileType(sink: ByteSink) = sink.box("ftyp") {
        ascii("isom")
        u32(0x200)
        ascii("isom")
        ascii("iso2")
        ascii("iso6")
        ascii("mp41")
    }

    /** O cabeçalho de um arquivo em gravação: as amostras vêm depois, em pedaços que se bastam. */
    fun fragmented(tracks: List<TrackConfig>, createdAtMs: Long): ByteArray = ByteSink(4_096).apply {
        box("moov") {
            movie(createdAtMs, 0, tracks.size + 1)
            tracks.forEachIndexed { index, track -> trak(index + 1, track, null, createdAtMs) }
            box("mvex") {
                tracks.forEachIndexed { index, _ ->
                    fullBox("trex", 0, 0) {
                        u32(index + 1)
                        u32(1)
                        u32(0)
                        u32(0)
                        u32(0)
                    }
                }
            }
        }
    }.toByteArray()

    /** O cabeçalho completo, com a posição de cada amostra. */
    fun complete(tracks: List<TrackConfig>, tables: List<SampleTable>, createdAtMs: Long): ByteArray {
        val rows = tables.sumOf { it.sizes.size.toLong() * 8 + it.chunkOffsets.size.toLong() * 20 }
        return ByteSink((rows + 8_192).coerceAtMost(Int.MAX_VALUE / 2L).toInt()).apply {
            box("moov") {
                val length = tracks.indices.maxOf { movieTicks(tables[it].startTicks + tables[it].totalTicks, tracks[it].timescale) }
                movie(createdAtMs, length, tracks.size + 1)
                tracks.forEachIndexed { index, track -> if (tables[index].sizes.size > 0) trak(index + 1, track, tables[index], createdAtMs) }
            }
        }.toByteArray()
    }

    private fun movieTicks(ticks: Long, timescale: Int): Long = (ticks * MOVIE_TIMESCALE + timescale / 2) / timescale

    /** O MP4 conta os segundos desde 1904. */
    private fun macSeconds(ms: Long): Long = ms / 1_000 + 2_082_844_800L

    private fun ByteSink.movie(createdAtMs: Long, durationTicks: Long, nextTrack: Int) = fullBox("mvhd", 1, 0) {
        u64(macSeconds(createdAtMs))
        u64(macSeconds(createdAtMs))
        u32(MOVIE_TIMESCALE)
        u64(durationTicks)
        u32(0x00010000)
        u16(0x0100)
        zeros(10)
        matrix(0)
        zeros(24)
        u32(nextTrack)
    }

    private fun ByteSink.matrix(rotationDegrees: Int) {
        val one = 0x00010000
        val (a, b, c, d) = when (((rotationDegrees % 360) + 360) % 360) {
            90 -> listOf(0, one, -one, 0)
            180 -> listOf(-one, 0, 0, -one)
            270 -> listOf(0, -one, one, 0)
            else -> listOf(one, 0, 0, one)
        }
        u32(a)
        u32(b)
        u32(0)
        u32(c)
        u32(d)
        u32(0)
        u32(0)
        u32(0)
        u32(0x40000000)
    }

    private fun ByteSink.trak(id: Int, track: TrackConfig, table: SampleTable?, createdAtMs: Long) = box("trak") {
        val mediaTicks = table?.totalTicks ?: 0L
        val length = movieTicks((table?.startTicks ?: 0L) + mediaTicks, track.timescale)
        fullBox("tkhd", 1, 7) {
            u64(macSeconds(createdAtMs))
            u64(macSeconds(createdAtMs))
            u32(id)
            u32(0)
            u64(length)
            zeros(8)
            u16(0)
            u16(0)
            u16(if (track.video) 0 else 0x0100)
            u16(0)
            matrix(track.rotationDegrees)
            u32(track.width shl 16)
            u32(track.height shl 16)
        }
        if (table != null && table.startTicks > 0) {
            // A trilha começa depois do zero do filme: um trecho vazio antes dela mantém o som no lugar.
            box("edts") {
                fullBox("elst", 1, 0) {
                    u32(2)
                    u64(movieTicks(table.startTicks, track.timescale))
                    u64(-1L)
                    u32(0x00010000)
                    u64(movieTicks(mediaTicks, track.timescale))
                    u64(0L)
                    u32(0x00010000)
                }
            }
        }
        box("mdia") {
            fullBox("mdhd", 1, 0) {
                u64(macSeconds(createdAtMs))
                u64(macSeconds(createdAtMs))
                u32(track.timescale)
                u64(mediaTicks)
                u16(0x55C4)
                u16(0)
            }
            fullBox("hdlr", 0, 0) {
                u32(0)
                ascii(if (track.video) "vide" else "soun")
                zeros(12)
                ascii(if (track.video) "VideoHandler" else "SoundHandler")
                u8(0)
            }
            box("minf") {
                if (track.video) fullBox("vmhd", 0, 1) { zeros(8) } else fullBox("smhd", 0, 0) { zeros(4) }
                box("dinf") { fullBox("dref", 0, 0) { u32(1); fullBox("url ", 0, 1) { } } }
                box("stbl") { sampleTables(track, table) }
            }
        }
    }

    private fun ByteSink.sampleTables(track: TrackConfig, table: SampleTable?) {
        fullBox("stsd", 0, 0) {
            u32(1)
            bytes(track.sampleEntry)
        }
        fullBox("stts", 0, 0) {
            val at = reserve(4)
            var runs = 0
            var i = 0
            val count = table?.durations?.size ?: 0
            while (i < count) {
                val value = table!!.durations[i]
                var end = i + 1
                while (end < count && table.durations[end] == value) end++
                u32(end - i)
                u32(value)
                runs++
                i = end
            }
            put32(at, runs)
        }
        if (track.video && table != null && table.syncSamples.size < table.sizes.size) {
            fullBox("stss", 0, 0) {
                u32(table.syncSamples.size)
                for (i in 0 until table.syncSamples.size) u32(table.syncSamples[i])
            }
        }
        fullBox("stsc", 0, 0) {
            val at = reserve(4)
            var runs = 0
            var last = -1
            for (i in 0 until (table?.chunkCounts?.size ?: 0)) {
                val count = table!!.chunkCounts[i]
                if (count == last) continue
                u32(i + 1)
                u32(count)
                u32(1)
                last = count
                runs++
            }
            put32(at, runs)
        }
        fullBox("stsz", 0, 0) {
            u32(0)
            val count = table?.sizes?.size ?: 0
            u32(count)
            for (i in 0 until count) u32(table!!.sizes[i])
        }
        fullBox("co64", 0, 0) {
            val count = table?.chunkOffsets?.size ?: 0
            u32(count)
            for (i in 0 until count) u64(table!!.chunkOffsets[i])
        }
    }
}
