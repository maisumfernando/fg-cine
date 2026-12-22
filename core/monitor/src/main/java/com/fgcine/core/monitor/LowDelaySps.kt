package com.fgcine.core.monitor

import java.io.ByteArrayOutputStream

/**
 * Muitos decodificadores de TV seguram alguns quadros antes de mostrar o primeiro, à espera de quadros fora de ordem que
 * esta transmissão nunca tem. O H.264 tem um campo para avisar isso (`max_num_reorder_frames`), e quase nenhum codificador
 * de celular o preenche. Aqui ele é escrito: a imagem na TV deixa de chegar atrasada à toa.
 */
object LowDelaySps {
    /** @param headers um ou mais cabeçalhos com o código de início (00 00 01). O que não for entendido volta como veio. */
    fun apply(headers: ByteArray): ByteArray = runCatching {
        val out = ByteArrayOutputStream()
        for (unit in split(headers)) {
            out.write(byteArrayOf(0, 0, 0, 1))
            out.write(if (unit.isNotEmpty() && unit[0].toInt() and 0x1F == SPS) rewrite(unit) else unit)
        }
        out.toByteArray()
    }.getOrDefault(headers)

    internal fun split(bytes: ByteArray): List<ByteArray> {
        val starts = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i + 2 < bytes.size) {
            if (bytes[i].toInt() == 0 && bytes[i + 1].toInt() == 0 && bytes[i + 2].toInt() == 1) {
                starts += (if (i > 0 && bytes[i - 1].toInt() == 0) i - 1 else i) to i + 3
                i += 3
            } else i++
        }
        return starts.mapIndexed { n, (_, from) -> bytes.copyOfRange(from, if (n + 1 < starts.size) starts[n + 1].first else bytes.size) }
    }

    private fun rewrite(unit: ByteArray): ByteArray {
        val bits = Bits(unescape(unit))
        bits.skip(8)
        val profile = bits.read(8)
        bits.skip(16)
        bits.ue()
        if (profile in HIGH_PROFILES) {
            val chroma = bits.ue()
            if (chroma == 3) bits.skip(1)
            bits.ue()
            bits.ue()
            bits.skip(1)
            if (bits.flag()) repeat(if (chroma == 3) 12 else 8) { list -> if (bits.flag()) bits.scalingList(if (list < 6) 16 else 64) }
        }
        bits.ue()
        when (bits.ue()) {
            0 -> bits.ue()
            1 -> {
                bits.skip(1)
                bits.ue()
                bits.ue()
                repeat(bits.ue()) { bits.ue() }
            }
        }
        val references = bits.ue()
        bits.skip(1)
        bits.ue()
        bits.ue()
        if (!bits.flag()) bits.skip(1)
        bits.skip(1)
        if (bits.flag()) repeat(4) { bits.ue() }

        val written = BitWriter()
        val vuiAt = bits.at
        if (bits.flag()) {
            if (bits.flag() && bits.read(8) == EXTENDED_ASPECT) bits.skip(32)
            if (bits.flag()) bits.skip(1)
            if (bits.flag()) {
                bits.skip(4)
                if (bits.flag()) bits.skip(24)
            }
            if (bits.flag()) {
                bits.ue()
                bits.ue()
            }
            if (bits.flag()) bits.skip(65)
            val nal = bits.flag().also { if (it) bits.hrd() }
            val vcl = bits.flag().also { if (it) bits.hrd() }
            if (nal || vcl) bits.skip(1)
            bits.skip(1)
            written.copy(bits, bits.at)
        } else {
            written.copy(bits, vuiAt)
            written.bit(1)
            repeat(8) { written.bit(0) }
        }
        written.bit(1)
        written.bit(1)
        written.ue(0)
        written.ue(0)
        written.ue(16)
        written.ue(16)
        written.ue(0)
        written.ue(references.coerceAtLeast(1))
        written.finish()
        return escape(written.bytes())
    }

    /** O H.264 põe um 3 depois de dois zeros para que o conteúdo nunca imite um código de início. */
    private fun unescape(unit: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(unit.size)
        var zeros = 0
        for (b in unit) {
            if (zeros >= 2 && b.toInt() == 3) {
                zeros = 0
                continue
            }
            zeros = if (b.toInt() == 0) zeros + 1 else 0
            out.write(b.toInt())
        }
        return out.toByteArray()
    }

    private fun escape(unit: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(unit.size + 8)
        var zeros = 0
        for (b in unit) {
            if (zeros >= 2 && b.toInt() and 0xFF <= 3) {
                out.write(3)
                zeros = 0
            }
            zeros = if (b.toInt() == 0) zeros + 1 else 0
            out.write(b.toInt())
        }
        return out.toByteArray()
    }

    private class Bits(val bytes: ByteArray) {
        var at = 0

        fun bit(i: Int): Int = bytes[i shr 3].toInt() shr (7 - (i and 7)) and 1
        fun read(count: Int): Int = (0 until count).fold(0) { value, _ -> value shl 1 or bit(at++) }
        fun flag(): Boolean = read(1) == 1
        fun skip(count: Int) { at += count }

        /** Números de tamanho variável. Os com sinal ocupam os mesmos bits, e aqui só importa passar por eles. */
        fun ue(): Int {
            var zeros = 0
            while (read(1) == 0) check(++zeros < 32)
            return (1 shl zeros) - 1 + read(zeros)
        }

        private fun se(): Int = ue().let { if (it % 2 == 0) -it / 2 else it / 2 + 1 }

        fun scalingList(size: Int) {
            var last = 8
            var next = 8
            repeat(size) {
                if (next != 0) next = (last + se() + 256) % 256
                if (next != 0) last = next
            }
        }

        fun hrd() {
            val count = ue() + 1
            skip(8)
            repeat(count) {
                ue()
                ue()
                skip(1)
            }
            skip(20)
        }
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var current = 0
        private var used = 0

        fun bit(value: Int) {
            current = current shl 1 or value
            if (++used == 8) {
                out.write(current)
                current = 0
                used = 0
            }
        }

        fun copy(from: Bits, count: Int) = repeat(count) { bit(from.bit(it)) }

        fun ue(value: Int) {
            val code = value + 1
            val length = 32 - Integer.numberOfLeadingZeros(code)
            repeat(length - 1) { bit(0) }
            for (i in length - 1 downTo 0) bit(code shr i and 1)
        }

        fun finish() {
            bit(1)
            while (used != 0) bit(0)
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    private const val SPS = 7
    private const val EXTENDED_ASPECT = 255
    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)
}
