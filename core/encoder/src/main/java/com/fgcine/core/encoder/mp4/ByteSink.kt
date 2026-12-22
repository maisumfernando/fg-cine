package com.fgcine.core.encoder.mp4

/** Um bloco de bytes que cresce, com as escritas que o MP4 usa: tudo do mais significativo para o menos. */
class ByteSink(initial: Int = 4_096) {
    var data = ByteArray(initial)
        private set
    var size = 0
        private set

    fun reset() {
        size = 0
    }

    private fun room(extra: Int) {
        if (size + extra > data.size) data = data.copyOf(maxOf(data.size * 2, size + extra))
    }

    fun u8(value: Int) {
        room(1)
        data[size++] = value.toByte()
    }

    fun u16(value: Int) {
        u8(value ushr 8)
        u8(value)
    }

    fun u24(value: Int) {
        u8(value ushr 16)
        u16(value)
    }

    fun u32(value: Int) {
        room(4)
        put32(size, value)
        size += 4
    }

    fun u32(value: Long) = u32(value.toInt())

    fun u64(value: Long) {
        u32((value ushr 32).toInt())
        u32(value.toInt())
    }

    fun ascii(text: String) {
        for (c in text) u8(c.code)
    }

    fun zeros(count: Int) {
        room(count)
        data.fill(0, size, size + count)
        size += count
    }

    fun bytes(source: ByteArray, offset: Int = 0, length: Int = source.size) {
        room(length)
        System.arraycopy(source, offset, data, size, length)
        size += length
    }

    /** Reserva espaço e devolve onde ele começa, para quem copia de outra fonte (um ByteBuffer, por exemplo). */
    fun reserve(length: Int): Int {
        room(length)
        val at = size
        size += length
        return at
    }

    fun put32(at: Int, value: Int) {
        data[at] = (value ushr 24).toByte()
        data[at + 1] = (value ushr 16).toByte()
        data[at + 2] = (value ushr 8).toByte()
        data[at + 3] = value.toByte()
    }

    fun toByteArray(): ByteArray = data.copyOf(size)

    /** Uma caixa do MP4: o tamanho é preenchido quando o conteúdo acaba. */
    inline fun box(type: String, body: ByteSink.() -> Unit) {
        val start = size
        u32(0)
        ascii(type)
        body()
        put32(start, size - start)
    }

    inline fun fullBox(type: String, version: Int, flags: Int, body: ByteSink.() -> Unit) = box(type) {
        u8(version)
        u24(flags)
        body()
    }
}

/** Lista de inteiros sem embrulhar cada um: uma hora a 60 quadros por segundo são 216 mil entradas. */
class IntList(initial: Int = 1_024) {
    private var items = IntArray(initial)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = value
    }

    operator fun get(index: Int): Int = items[index]

    fun setLast(value: Int) {
        if (size > 0) items[size - 1] = value
    }

    fun clear() {
        size = 0
    }
}

class LongList(initial: Int = 256) {
    private var items = LongArray(initial)
    var size = 0
        private set

    fun add(value: Long) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = value
    }

    operator fun get(index: Int): Long = items[index]
}
