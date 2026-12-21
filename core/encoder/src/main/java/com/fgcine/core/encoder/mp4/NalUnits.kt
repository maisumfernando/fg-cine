package com.fgcine.core.encoder.mp4

/** As partes de um fluxo H.264 ou HEVC: cada uma começa depois de 00 00 01 (ou 00 00 00 01). */
object NalUnits {
    /** Chama [onUnit] com o começo e o fim de cada parte dentro de [data]. */
    inline fun forEach(data: ByteArray, from: Int, to: Int, onUnit: (start: Int, end: Int) -> Unit) {
        var unitStart = -1
        var i = from
        while (i + 2 < to) {
            // Um byte maior que 1 na terceira posição descarta as três de uma vez: a busca anda de três em três.
            val third = data[i + 2].toInt()
            if (third < 0 || third > 1) {
                i += 3
                continue
            }
            if (third == 1 && data[i + 1].toInt() == 0 && data[i].toInt() == 0) {
                if (unitStart >= 0) onUnit(unitStart, trimZeros(data, unitStart, i))
                unitStart = i + 3
                i += 3
            } else {
                i++
            }
        }
        if (unitStart >= 0) {
            onUnit(unitStart, trimZeros(data, unitStart, to))
        } else if (to > from) {
            // Sem marca nenhuma: o codificador já mandou uma parte pura.
            onUnit(from, to)
        }
    }

    /** Os zeros antes da próxima marca não fazem parte da unidade. */
    fun trimZeros(data: ByteArray, start: Int, end: Int): Int {
        var e = end
        while (e > start && data[e - 1].toInt() == 0) e--
        return e
    }

    fun isHevcParameterSet(firstByte: Byte): Boolean = ((firstByte.toInt() ushr 1) and 0x3F) in 32..34

    fun isAvcParameterSet(firstByte: Byte): Boolean = (firstByte.toInt() and 0x1F).let { it == 7 || it == 8 }

    /** Tira os bytes de escape (00 00 03) para os campos poderem ser lidos. */
    fun unescape(data: ByteArray, start: Int, end: Int): ByteArray {
        val out = ByteArray(end - start)
        var n = 0
        var zeros = 0
        for (i in start until end) {
            val b = data[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) {
                zeros = 0
                continue
            }
            zeros = if (b == 0) zeros + 1 else 0
            out[n++] = b.toByte()
        }
        return out.copyOf(n)
    }

    /** Leitor de bits para o cabeçalho da sequência. */
    class Bits(private val data: ByteArray) {
        private var position = 0

        fun bit(): Int {
            val byte = position ushr 3
            if (byte >= data.size) return 0
            val value = (data[byte].toInt() ushr (7 - (position and 7))) and 1
            position++
            return value
        }

        fun bits(count: Int): Int {
            var value = 0
            repeat(count) { value = (value shl 1) or bit() }
            return value
        }

        fun skip(count: Int) {
            position += count
        }

        /** Número em código exponencial de Golomb, sem sinal. */
        fun ue(): Int {
            var zeros = 0
            while (bit() == 0 && zeros < 31) zeros++
            return if (zeros == 0) 0 else (1 shl zeros) - 1 + bits(zeros)
        }
    }
}
