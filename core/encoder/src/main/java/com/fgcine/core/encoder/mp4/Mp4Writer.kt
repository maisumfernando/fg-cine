package com.fgcine.core.encoder.mp4

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Grava um MP4 que não se perde. Durante a gravação, o arquivo é uma sequência de pedaços de um segundo que se
 * bastam: se o celular desligar no meio, tudo até o último pedaço está lá, e [Mp4Recovery] fecha o arquivo depois.
 * Ao terminar normalmente, o cabeçalho completo vai para o fim e o arquivo vira um MP4 comum, que qualquer
 * programa abre.
 *
 * A escrita no armazenamento acontece em outra thread: uma lentidão do disco não segura os codificadores.
 */
class Mp4Writer(
    private val channel: FileChannel,
    private val createdAtMs: Long = System.currentTimeMillis(),
    private val fragmentMs: Int = 1_000,
) {
    /** Um pedaço do arquivo ainda na memória, de uma trilha. */
    private class Chunk {
        val data = ByteSink(1 shl 18)
        val sizes = IntList(128)
        val ticks = LongList(128)
        val sync = IntList(128)
        val count get() = sizes.size
    }

    private class Track(val config: TrackConfig) {
        val table = SampleTable()
        var chunk = Chunk()
        var lastDuration = 0
        var fallbackDuration = config.timescale / 30
        var written = 0
    }

    private class Part(val track: Track, val chunk: Chunk, val durations: IntArray, val count: Int)

    private val lock = Object()
    private val disk = Executors.newSingleThreadExecutor { task -> Thread(task, "fg-disco").apply { isDaemon = true } }
    private val tracks = ArrayList<Track>()
    private var started = false
    private var finished = false
    private var pendingBytes = 0L

    // Só a thread do disco mexe nestes.
    private var position = 0L
    private var freeBoxAt = 0L
    private var sequence = 0
    private var lastSyncNs = 0L

    /** A primeira falha ao escrever no armazenamento; depois dela, nada mais entra no arquivo. */
    @Volatile var error: String? = null
        private set

    /** O maior acúmulo na memória até agora: diz se o armazenamento acompanha a gravação. */
    @Volatile var peakPendingBytes = 0L
        private set

    fun addTrack(config: TrackConfig, nominalFrameTicks: Int = 0): Int = synchronized(lock) {
        check(!started) { "As trilhas entram antes de começar." }
        tracks += Track(config).apply { if (nominalFrameTicks > 0) fallbackDuration = nominalFrameTicks }
        tracks.size - 1
    }

    fun start() = synchronized(lock) {
        check(!started && tracks.isNotEmpty())
        started = true
        val header = ByteSink(8_192).apply {
            MovieHeader.fileType(this)
            // Estes 16 bytes viram, no fim, o começo de um único bloco de dados que cobre tudo o que foi gravado.
            freeBoxAt = size.toLong()
            box("free") { zeros(8) }
            bytes(MovieHeader.fragmented(tracks.map { it.config }, createdAtMs))
        }
        submit { append(header.data, header.size) }
    }

    /**
     * Uma amostra de vídeo como o codificador entrega (com as marcas 00 00 00 01).
     * @param ticks o instante na escala da trilha, contado do começo do arquivo.
     */
    fun writeVideo(track: Int, buffer: ByteBuffer, offset: Int, size: Int, ticks: Long, sync: Boolean, hevc: Boolean) = synchronized(lock) {
        if (!started || finished || error != null) return@synchronized
        val raw = ByteArray(size)
        buffer.position(offset)
        buffer.get(raw, 0, size)
        val target = tracks[track]
        val chunk = target.chunk
        val before = chunk.data.size
        NalUnits.forEach(raw, 0, size) { start, end ->
            // Os cabeçalhos repetidos ficam de fora: eles já estão na descrição da trilha.
            val parameterSet = end > start && if (hevc) NalUnits.isHevcParameterSet(raw[start]) else NalUnits.isAvcParameterSet(raw[start])
            if (end > start && !parameterSet) {
                chunk.data.u32(end - start)
                chunk.data.bytes(raw, start, end - start)
            }
        }
        val written = chunk.data.size - before
        if (written > 0) added(target, written, ticks, sync)
    }

    fun writeAudio(track: Int, buffer: ByteBuffer, offset: Int, size: Int, ticks: Long) = synchronized(lock) {
        if (!started || finished || error != null) return@synchronized
        val target = tracks[track]
        val at = target.chunk.data.reserve(size)
        buffer.position(offset)
        buffer.get(target.chunk.data.data, at, size)
        added(target, size, ticks, sync = true)
    }

    private fun added(track: Track, bytes: Int, ticks: Long, sync: Boolean) {
        val chunk = track.chunk
        val previous = if (chunk.count > 0) chunk.ticks[chunk.count - 1] else Long.MIN_VALUE
        chunk.sizes.add(bytes)
        // O tempo nunca volta: dois quadros no mesmo instante confundem quem abre o arquivo.
        chunk.ticks.add(if (previous == Long.MIN_VALUE) ticks else maxOf(ticks, previous + 1))
        chunk.sync.add(if (sync) 1 else 0)
        val lead = tracks.firstOrNull { it.config.video } ?: tracks[0]
        if (track === lead && chunk.count > 1) {
            val span = (chunk.ticks[chunk.count - 1] - chunk.ticks[0]) * 1_000 / track.config.timescale
            if (span >= fragmentMs || chunk.data.size >= MAX_FRAGMENT_BYTES) flush(last = false)
        }
    }

    /** Manda o que está na memória para o disco. A última amostra de cada trilha espera: a duração dela depende da próxima. */
    private fun flush(last: Boolean) {
        val parts = ArrayList<Part>(tracks.size)
        var bytes = 0L
        for (track in tracks) {
            val chunk = track.chunk
            val count = if (last) chunk.count else chunk.count - 1
            if (count <= 0) continue
            val durations = IntArray(count)
            for (i in 0 until count) {
                val value = if (i + 1 < chunk.count) (chunk.ticks[i + 1] - chunk.ticks[i]).toInt() else track.lastDuration.takeIf { it > 0 } ?: track.fallbackDuration
                durations[i] = value
                track.lastDuration = value
            }
            val next = Chunk()
            if (!last) {
                val i = chunk.count - 1
                val length = chunk.sizes[i]
                next.data.bytes(chunk.data.data, chunk.data.size - length, length)
                next.sizes.add(length)
                next.ticks.add(chunk.ticks[i])
                next.sync.add(chunk.sync[i])
            }
            track.chunk = next
            parts += Part(track, chunk, durations, count)
            bytes += chunk.data.size
        }
        if (parts.isEmpty()) return
        // O disco não acompanha: segura quem está gravando em vez de encher a memória até o app cair.
        while (pendingBytes > MAX_PENDING_BYTES && error == null) lock.wait(50)
        pendingBytes += bytes
        peakPendingBytes = maxOf(peakPendingBytes, pendingBytes)
        submit {
            try {
                writeFragment(parts)
            } finally {
                synchronized(lock) {
                    pendingBytes -= bytes
                    lock.notifyAll()
                }
            }
        }
    }

    private fun writeFragment(parts: List<Part>) {
        val lengths = parts.map { part -> (0 until part.count).sumOf { part.chunk.sizes[it] } }
        val offsetsAt = IntArray(parts.size)
        val head = ByteSink(4_096).apply {
            box("moof") {
                fullBox("mfhd", 0, 0) { u32(++sequence) }
                parts.forEachIndexed { index, part ->
                    box("traf") {
                        fullBox("tfhd", 0, 0x020000) { u32(tracks.indexOf(part.track) + 1) }
                        fullBox("tfdt", 1, 0) { u64(part.chunk.ticks[0]) }
                        fullBox("trun", 0, 0x000701) {
                            u32(part.count)
                            offsetsAt[index] = reserve(4)
                            for (i in 0 until part.count) {
                                u32(part.durations[i])
                                u32(part.chunk.sizes[i])
                                u32(if (part.chunk.sync[i] == 1) SYNC_SAMPLE else DEPENDENT_SAMPLE)
                            }
                        }
                    }
                }
            }
            var dataAt = size + 8
            parts.indices.forEach { index ->
                put32(offsetsAt[index], dataAt)
                dataAt += lengths[index]
            }
            u32(8 + lengths.sum())
            ascii("mdat")
        }
        append(head.data, head.size)
        parts.forEachIndexed { index, part ->
            val at = position
            append(part.chunk.data.data, lengths[index])
            val table = part.track.table
            if (table.sizes.size == 0) table.startTicks = part.chunk.ticks[0]
            table.chunk(at, part.count)
            for (i in 0 until part.count) {
                table.sizes.add(part.chunk.sizes[i])
                table.durations.add(part.durations[i])
                table.totalTicks += part.durations[i]
                if (part.track.config.video && part.chunk.sync[i] == 1) table.syncSamples.add(table.sizes.size)
            }
        }
        val now = System.nanoTime()
        if (now - lastSyncNs > SYNC_EVERY_NS) {
            lastSyncNs = now
            runCatching { channel.force(false) }
        }
    }

    private fun append(bytes: ByteArray, length: Int) {
        val buffer = ByteBuffer.wrap(bytes, 0, length)
        while (buffer.hasRemaining()) position += channel.write(buffer, position)
    }

    private fun submit(task: () -> Unit) {
        disk.execute {
            if (error != null) return@execute
            try {
                task()
            } catch (t: Throwable) {
                error = "${t.javaClass.simpleName}: ${t.message}"
                synchronized(lock) { lock.notifyAll() }
            }
        }
    }

    /**
     * Fecha o arquivo. @return verdadeiro se ele ficou completo. Se o disco encheu no meio, o que já estava
     * gravado continua lá, em pedaços, e pode ser recuperado depois.
     */
    fun finish(): Boolean {
        synchronized(lock) {
            if (!started || finished) return false
            flush(last = true)
            finished = true
        }
        var ok = false
        submit {
            if (tracks.any { it.table.sizes.size > 0 }) {
                seal(channel, freeBoxAt, position, tracks.map { it.config }, tracks.map { it.table }, createdAtMs)
                ok = true
            }
        }
        disk.shutdown()
        disk.awaitTermination(FINISH_TIMEOUT_S, TimeUnit.SECONDS)
        return ok && error == null
    }

    companion object {
        private const val MAX_FRAGMENT_BYTES = 24 * 1_024 * 1_024
        private const val MAX_PENDING_BYTES = 96L * 1_024 * 1_024
        private const val SYNC_EVERY_NS = 5_000_000_000L
        private const val FINISH_TIMEOUT_S = 30L
        internal const val SYNC_SAMPLE = 0x02000000
        internal const val DEPENDENT_SAMPLE = 0x01010000

        /**
         * Transforma os pedaços num MP4 comum: o cabeçalho completo entra no fim e, por último, 16 bytes no começo
         * viram a abertura de um só bloco de dados. Até essa última escrita, o arquivo antigo continua valendo.
         */
        internal fun seal(channel: FileChannel, freeBoxAt: Long, end: Long, tracks: List<TrackConfig>, tables: List<SampleTable>, createdAtMs: Long) {
            val header = MovieHeader.complete(tracks, tables, createdAtMs)
            val buffer = ByteBuffer.wrap(header)
            var at = end
            while (buffer.hasRemaining()) at += channel.write(buffer, at)
            channel.truncate(at)
            channel.force(false)
            val opening = ByteSink(16).apply {
                u32(1)
                ascii("mdat")
                u64(end - freeBoxAt)
            }
            val patch = ByteBuffer.wrap(opening.data, 0, 16)
            var patchAt = freeBoxAt
            while (patch.hasRemaining()) patchAt += channel.write(patch, patchAt)
            channel.force(false)
        }
    }
}
