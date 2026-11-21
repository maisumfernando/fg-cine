package com.fgcine.core.color

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Uma tabela 3D de cores: [size]³ pontos RGB de 0 a 1, com o vermelho variando mais rápido, como no
 * formato .cube.
 */
class Lut(val size: Int, val data: FloatArray) {
    init {
        require(size >= 2 && data.size == size * size * size * 3) { "tabela com ${data.size} valores para tamanho $size" }
    }

    /** Para a GPU: RGBA de 8 bits. */
    fun toRgba(): ByteArray {
        val out = ByteArray(size * size * size * 4)
        for (i in 0 until size * size * size) {
            out[i * 4] = (data[i * 3] * 255f).roundToInt().coerceIn(0, 255).toByte()
            out[i * 4 + 1] = (data[i * 3 + 1] * 255f).roundToInt().coerceIn(0, 255).toByte()
            out[i * 4 + 2] = (data[i * 3 + 2] * 255f).roundToInt().coerceIn(0, 255).toByte()
            out[i * 4 + 3] = 255.toByte()
        }
        return out
    }

    /**
     * Cor pela tabela, com interpolação tetraédrica: a mesma dos programas de edição, sem as faixas
     * da interpolação simples.
     */
    fun sample(r: Float, g: Float, b: Float, out: FloatArray) {
        val n = size - 1
        val fr = r.coerceIn(0f, 1f) * n
        val fg = g.coerceIn(0f, 1f) * n
        val fb = b.coerceIn(0f, 1f) * n
        val r0 = floor(fr).toInt().coerceAtMost(n - 1)
        val g0 = floor(fg).toInt().coerceAtMost(n - 1)
        val b0 = floor(fb).toInt().coerceAtMost(n - 1)
        val dr = fr - r0
        val dg = fg - g0
        val db = fb - b0
        fun idx(ri: Int, gi: Int, bi: Int) = ((bi * size + gi) * size + ri) * 3
        val c000 = idx(r0, g0, b0)
        val c111 = idx(r0 + 1, g0 + 1, b0 + 1)
        val (ca, cb, wa, wb) = when {
            dr >= dg && dg >= db -> Quad(idx(r0 + 1, g0, b0), idx(r0 + 1, g0 + 1, b0), dr - dg, dg - db)
            dr >= db && db >= dg -> Quad(idx(r0 + 1, g0, b0), idx(r0 + 1, g0, b0 + 1), dr - db, db - dg)
            db >= dr && dr >= dg -> Quad(idx(r0, g0, b0 + 1), idx(r0 + 1, g0, b0 + 1), db - dr, dr - dg)
            dg >= dr && dr >= db -> Quad(idx(r0, g0 + 1, b0), idx(r0 + 1, g0 + 1, b0), dg - dr, dr - db)
            dg >= db && db >= dr -> Quad(idx(r0, g0 + 1, b0), idx(r0, g0 + 1, b0 + 1), dg - db, db - dr)
            else -> Quad(idx(r0, g0, b0 + 1), idx(r0, g0 + 1, b0 + 1), db - dg, dg - dr)
        }
        val w0 = 1f - maxOf(dr, dg, db)
        val w3 = minOf(dr, dg, db)
        for (k in 0..2) {
            out[k] = w0 * data[c000 + k] + wa * data[ca + k] + wb * data[cb + k] + w3 * data[c111 + k]
        }
    }

    private data class Quad(val a: Int, val b: Int, val wa: Float, val wb: Float)

    companion object {
        /** A tabela de uma receita. 33 pontos por eixo é o padrão dos programas de edição. */
        fun fromRecipe(recipe: LookRecipe, size: Int = 33): Lut {
            val data = FloatArray(size * size * size * 3)
            val step = 1f / (size - 1)
            var i = 0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                val c = LookMath.apply(recipe, r * step, g * step, b * step)
                data[i++] = c[0]; data[i++] = c[1]; data[i++] = c[2]
            }
            return Lut(size, data)
        }

        fun identity(size: Int = 17): Lut = fromRecipe(LookRecipe(), size)
    }
}

/** Lê arquivos .cube (o formato de LUT mais comum), só 3D. */
object CubeFile {
    class CubeException(message: String) : Exception(message)

    fun parse(text: String): Lut {
        var size = 0
        var min = floatArrayOf(0f, 0f, 0f)
        var max = floatArrayOf(1f, 1f, 1f)
        val values = ArrayList<Float>()
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            when (parts[0].uppercase()) {
                "TITLE" -> Unit
                "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull() ?: throw CubeException("LUT_3D_SIZE inválido")
                "LUT_1D_SIZE" -> throw CubeException("Este arquivo é uma LUT 1D; o app usa LUTs 3D.")
                "DOMAIN_MIN" -> min = parts.drop(1).map { it.toFloat() }.toFloatArray()
                "DOMAIN_MAX" -> max = parts.drop(1).map { it.toFloat() }.toFloatArray()
                "LUT_3D_INPUT_RANGE" -> {
                    val lo = parts[1].toFloat()
                    val hi = parts[2].toFloat()
                    min = floatArrayOf(lo, lo, lo)
                    max = floatArrayOf(hi, hi, hi)
                }
                else -> {
                    if (parts.size < 3) throw CubeException("linha estranha: $line")
                    parts.take(3).forEach { values += it.toFloatOrNull() ?: throw CubeException("número inválido: $it") }
                }
            }
        }
        if (size !in 2..129) throw CubeException("Tamanho de LUT não suportado: $size")
        if (values.size != size * size * size * 3) throw CubeException("A tabela tem ${values.size / 3} pontos; esperava ${size * size * size}.")
        val data = FloatArray(values.size) { i ->
            val k = i % 3
            ((values[i] - min[k]) / (max[k] - min[k]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
        }
        return Lut(size, data)
    }

    fun write(lut: Lut, title: String): String = buildString {
        appendLine("TITLE \"$title\"")
        appendLine("LUT_3D_SIZE ${lut.size}")
        for (i in 0 until lut.size * lut.size * lut.size) {
            appendLine("%.6f %.6f %.6f".format(java.util.Locale.ROOT, lut.data[i * 3], lut.data[i * 3 + 1], lut.data[i * 3 + 2]))
        }
    }
}
