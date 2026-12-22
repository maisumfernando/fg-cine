package com.fgcine.core.encoder.mp4

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

/** O arquivo tem que valer em qualquer instante: fechado direito, cortado no meio ou recuperado depois. */
class Mp4WriterTest {
    @get:Rule val folder = TemporaryFolder()

    private val sps = byteArrayOf(0x67, 0x64, 0x00, 0x1F, 0x10, 0x20)
    private val pps = byteArrayOf(0x68, 0x33, 0x44)
    private val mark = byteArrayOf(0, 0, 0, 1)

    private fun frame(index: Int): ByteArray = ByteArray(200 + index % 7) { ((it * 31 + index * 17) % 250 + 2).toByte() }.also { it[0] = if (index % 30 == 0) 0x65 else 0x41 }

    private fun annexB(index: Int): ByteArray = ByteArrayOutputStream().apply {
        // Um quadro inteiro repete os cabeçalhos, como muitos codificadores fazem.
        if (index % 30 == 0) {
            write(mark); write(sps); write(mark); write(pps)
        }
        write(mark); write(frame(index))
    }.toByteArray()

    private fun write(file: File, frames: Int, finish: Boolean, rotation: Int = 90) {
        FileChannel.open(file.toPath(), CREATE, READ, WRITE).use { channel ->
            val writer = Mp4Writer(channel)
            val video = writer.addTrack(TrackConfig.video(TrackConfig.MIME_AVC, 1280, 720, rotation, mark + sps + mark + pps), 3_000)
            val audio = writer.addTrack(TrackConfig.audio(48_000, 2, 256_000, byteArrayOf(0x11, 0x90.toByte())), 1_024)
            writer.start()
            var block = 0L
            for (i in 0 until frames) {
                val data = annexB(i)
                writer.writeVideo(video, ByteBuffer.wrap(data), 0, data.size, i * 3_000L, i % 30 == 0, hevc = false)
                while (block * 1_024 <= i * 1_600L) {
                    writer.writeAudio(audio, ByteBuffer.wrap(ByteArray(50) { 7 }), 0, 50, block * 1_024)
                    block++
                }
            }
            if (finish) assertTrue("${writer.error}", writer.finish()) else Thread.sleep(300)
        }
    }

    private class Node(val type: String, val start: Int, val body: Int, val end: Int)

    private fun nodes(data: ByteArray, from: Int = 0, to: Int = data.size): List<Node> {
        val out = ArrayList<Node>()
        var at = from
        while (at + 8 <= to) {
            val b = ByteBuffer.wrap(data)
            val short = b.getInt(at)
            val size = if (short == 1) b.getLong(at + 8).toInt() else short
            out += Node(String(data, at + 4, 4), at, at + if (short == 1) 16 else 8, at + size)
            at += size
        }
        return out
    }

    private fun find(data: ByteArray, vararg path: String): Node {
        var from = 0
        var to = data.size
        var found: Node? = null
        for (name in path) {
            found = nodes(data, from, to).first { it.type == name }
            from = found.body
            to = found.end
        }
        return found!!
    }

    /** Lê os quadros da primeira trilha pelas tabelas do arquivo, como um programa de fora faria. */
    private fun samples(data: ByteArray): List<ByteArray> {
        val b = ByteBuffer.wrap(data)
        val sizes = find(data, "moov", "trak", "mdia", "minf", "stbl", "stsz").body
        val chunks = find(data, "moov", "trak", "mdia", "minf", "stbl", "co64").body
        val map = find(data, "moov", "trak", "mdia", "minf", "stbl", "stsc").body
        val runs = (0 until b.getInt(map + 4)).map { b.getInt(map + 8 + it * 12) to b.getInt(map + 12 + it * 12) }
        val out = ArrayList<ByteArray>()
        for (chunk in 1..b.getInt(chunks + 4)) {
            var at = b.getLong(chunks + 8 + (chunk - 1) * 8).toInt()
            repeat(runs.last { it.first <= chunk }.second) {
                val size = b.getInt(sizes + 12 + out.size * 4)
                out += data.copyOfRange(at, at + size)
                at += size
            }
        }
        return out
    }

    @Test
    fun aFinishedFileIsACommonMp4WithEveryFrame() {
        val file = folder.newFile("fechado.mp4").also { it.delete() }
        write(file, 95, finish = true)
        val data = file.readBytes()
        assertEquals(listOf("ftyp", "mdat", "moov"), nodes(data).map { it.type })
        val frames = samples(data)
        assertEquals(95, frames.size)
        frames.forEachIndexed { i, sample ->
            // Cada quadro leva o tamanho na frente, e os cabeçalhos repetidos ficam de fora.
            assertEquals(frame(i).size, ByteBuffer.wrap(sample).getInt(0))
            assertArrayEquals(frame(i), sample.copyOfRange(4, sample.size))
        }
        val sync = find(data, "moov", "trak", "mdia", "minf", "stbl", "stss").body
        assertEquals(4, ByteBuffer.wrap(data).getInt(sync + 4))
        assertEquals(31, ByteBuffer.wrap(data).getInt(sync + 12))
    }

    @Test
    fun aFileCutInTheMiddleIsRecovered() {
        for (cut in listOf(0, 1, 5_000)) {
            val file = folder.newFile("cortado$cut.mp4").also { it.delete() }
            write(file, 200, finish = false, rotation = 270)
            FileChannel.open(file.toPath(), READ, WRITE).use { channel ->
                channel.truncate(channel.size() - cut)
                val result = Mp4Recovery.repair(channel)
                assertEquals(Mp4Recovery.Outcome.RECOVERED, result.outcome)
                assertTrue("só ${result.durationMs} ms", result.durationMs >= 4_900)
                // Recuperar de novo não estraga.
                assertEquals(Mp4Recovery.Outcome.COMPLETE, Mp4Recovery.repair(channel).outcome)
            }
            val data = file.readBytes()
            assertEquals(listOf("ftyp", "mdat", "moov"), nodes(data).map { it.type })
            samples(data).forEachIndexed { i, sample -> assertArrayEquals(frame(i), sample.copyOfRange(4, sample.size)) }
        }
    }

    @Test
    fun aFileThatHasNothingYetIsReportedAsEmpty() {
        val file = folder.newFile("vazio.mp4")
        FileChannel.open(file.toPath(), READ, WRITE).use { assertEquals(Mp4Recovery.Outcome.EMPTY, Mp4Recovery.repair(it).outcome) }
        write(file.also { it.delete() }, 5, finish = false)
        FileChannel.open(file.toPath(), READ, WRITE).use { assertEquals(Mp4Recovery.Outcome.EMPTY, Mp4Recovery.repair(it).outcome) }
    }

    @Test
    fun anUnknownFileIsLeftAlone() {
        val file = folder.newFile("outro.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 8) + "wide".toByteArray() + ByteArray(40)) }
        val before = file.readBytes()
        FileChannel.open(file.toPath(), READ, WRITE).use { assertEquals(Mp4Recovery.Outcome.UNKNOWN, Mp4Recovery.repair(it).outcome) }
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun nalUnitsAreSplitWithoutTheTrailingZeros() {
        val data = byteArrayOf(0, 0, 0, 1, 9, 8, 0, 0, 1, 7, 7, 0, 0, 0, 1, 5)
        val units = ArrayList<List<Byte>>()
        NalUnits.forEach(data, 0, data.size) { start, end -> units += data.copyOfRange(start, end).toList() }
        assertEquals(listOf(listOf<Byte>(9, 8), listOf<Byte>(7, 7), listOf<Byte>(5)), units)
    }
}
