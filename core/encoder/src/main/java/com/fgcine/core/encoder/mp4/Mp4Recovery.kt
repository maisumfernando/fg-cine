package com.fgcine.core.encoder.mp4

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Fecha um arquivo do [Mp4Writer] que ficou pela metade: o celular desligou, a bateria acabou, o app caiu. */
object Mp4Recovery {
    enum class Outcome { COMPLETE, RECOVERED, EMPTY, UNKNOWN }

    class Result(val outcome: Outcome, val durationMs: Long = 0)

    private class Box(val type: String, val start: Long, val headerSize: Int, val size: Long) {
        val end get() = start + size
        val body get() = start + headerSize
    }

    /** @param channel por onde ler; [output], por onde escrever, se o sistema dá um canal para cada coisa. */
    fun repair(channel: FileChannel, output: FileChannel = channel, createdAtMs: Long = System.currentTimeMillis()): Result {
        val fileSize = channel.size()
        var at = 0L
        val type = boxAt(channel, at, fileSize) ?: return Result(Outcome.EMPTY)
        if (type.type != "ftyp") return Result(Outcome.UNKNOWN)
        at = type.end
        val opening = boxAt(channel, at, fileSize) ?: return Result(Outcome.EMPTY)
        // O bloco único de dados só existe num arquivo que fechou.
        if (opening.type == "mdat") return Result(Outcome.COMPLETE)
        if (opening.type != "free" || opening.size != 16L) return Result(Outcome.UNKNOWN)
        val header = boxAt(channel, opening.end, fileSize) ?: return Result(Outcome.EMPTY)
        if (header.type != "moov" || header.end > fileSize) return Result(Outcome.EMPTY)
        val tracks = readTracks(read(channel, header.start, header.size.toInt())) ?: return Result(Outcome.UNKNOWN)
        val tables = tracks.map { SampleTable() }
        at = header.end
        var end = at
        while (true) {
            val moof = boxAt(channel, at, fileSize) ?: break
            if (moof.type != "moof" || moof.end > fileSize) break
            val mdat = boxAt(channel, moof.end, fileSize) ?: break
            // Um pedaço cortado no meio é descartado inteiro: os quadros dele não estão todos lá.
            if (mdat.type != "mdat" || mdat.end > fileSize) break
            readFragment(read(channel, moof.start, moof.size.toInt()), moof.start, tracks, tables)
            at = mdat.end
            end = at
        }
        val samples = tables.indices.filter { tracks[it].video }.sumOf { tables[it].sizes.size }
        if (samples == 0) return Result(Outcome.EMPTY)
        Mp4Writer.seal(output, opening.start, end, tracks, tables, createdAtMs)
        val duration = tables.indices.maxOf { (tables[it].startTicks + tables[it].totalTicks) * 1_000 / tracks[it].timescale }
        return Result(Outcome.RECOVERED, duration)
    }

    private fun read(channel: FileChannel, from: Long, length: Int): ByteArray {
        val buffer = ByteBuffer.allocate(length)
        var at = from
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, at)
            if (n < 0) break
            at += n
        }
        return buffer.array()
    }

    private fun boxAt(channel: FileChannel, at: Long, fileSize: Long): Box? {
        if (at + 8 > fileSize) return null
        val head = read(channel, at, minOf(16L, fileSize - at).toInt())
        val short = int(head, 0).toLong() and 0xFFFFFFFFL
        val type = String(head, 4, 4, Charsets.ISO_8859_1)
        val large = short == 1L && head.size == 16
        val size = if (large) (int(head, 8).toLong() shl 32) or (int(head, 12).toLong() and 0xFFFFFFFFL) else short
        if (size < 8) return null
        return Box(type, at, if (large) 16 else 8, size)
    }

    private fun int(data: ByteArray, at: Int): Int =
        ((data[at].toInt() and 0xFF) shl 24) or ((data[at + 1].toInt() and 0xFF) shl 16) or ((data[at + 2].toInt() and 0xFF) shl 8) or (data[at + 3].toInt() and 0xFF)

    private fun long(data: ByteArray, at: Int): Long = (int(data, at).toLong() shl 32) or (int(data, at + 4).toLong() and 0xFFFFFFFFL)

    /** As caixas dentro de um trecho: tipo, começo do conteúdo e fim. */
    private inline fun children(data: ByteArray, from: Int, to: Int, each: (type: String, body: Int, end: Int) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            val size = int(data, at)
            if (size < 8 || at + size > to) return
            each(String(data, at + 4, 4, Charsets.ISO_8859_1), at + 8, at + size)
            at += size
        }
    }

    private fun readTracks(moov: ByteArray): List<TrackConfig>? {
        val tracks = ArrayList<TrackConfig>()
        children(moov, 8, moov.size) { type, body, end ->
            if (type == "trak") tracks += readTrack(moov, body, end) ?: return null
        }
        return tracks.ifEmpty { null }
    }

    private fun readTrack(data: ByteArray, from: Int, to: Int): TrackConfig? {
        var width = 0
        var height = 0
        var rotation = 0
        var timescale = 0
        var video = false
        var entry: ByteArray? = null
        children(data, from, to) { type, body, end ->
            when (type) {
                "tkhd" -> {
                    val matrixAt = body + 4 + 32 + 16
                    rotation = when {
                        int(data, matrixAt + 4) > 0 -> 90
                        int(data, matrixAt + 4) < 0 -> 270
                        int(data, matrixAt) < 0 -> 180
                        else -> 0
                    }
                    width = int(data, matrixAt + 36) ushr 16
                    height = int(data, matrixAt + 40) ushr 16
                }
                "mdia" -> children(data, body, end) { inner, innerBody, innerEnd ->
                    when (inner) {
                        "mdhd" -> timescale = int(data, innerBody + 4 + 16)
                        "hdlr" -> video = String(data, innerBody + 8, 4, Charsets.ISO_8859_1) == "vide"
                        "minf" -> children(data, innerBody, innerEnd) { deep, deepBody, deepEnd ->
                            if (deep == "stbl") {
                                children(data, deepBody, deepEnd) { table, tableBody, tableEnd ->
                                    if (table == "stsd") entry = data.copyOfRange(tableBody + 8, tableEnd)
                                }
                            }
                        }
                    }
                }
            }
        }
        val sampleEntry = entry ?: return null
        if (timescale <= 0) return null
        return TrackConfig(video, timescale, width, height, rotation, sampleEntry)
    }

    private fun readFragment(moof: ByteArray, moofStart: Long, tracks: List<TrackConfig>, tables: List<SampleTable>) {
        children(moof, 8, moof.size) { type, body, end ->
            if (type != "traf") return@children
            var track = -1
            var firstTicks = 0L
            children(moof, body, end) { inner, at, _ ->
                when (inner) {
                    "tfhd" -> track = int(moof, at + 4) - 1
                    "tfdt" -> firstTicks = long(moof, at + 4)
                    "trun" -> {
                        val table = tables.getOrNull(track) ?: return@children
                        val count = int(moof, at + 4)
                        val dataAt = moofStart + int(moof, at + 8)
                        if (table.sizes.size == 0) table.startTicks = firstTicks
                        table.chunk(dataAt, count)
                        for (i in 0 until count) {
                            val row = at + 12 + i * 12
                            val duration = int(moof, row)
                            table.durations.add(duration)
                            table.totalTicks += duration
                            table.sizes.add(int(moof, row + 4))
                            if (tracks[track].video && int(moof, row + 8) == Mp4Writer.SYNC_SAMPLE) table.syncSamples.add(table.sizes.size)
                        }
                    }
                }
            }
        }
    }
}
