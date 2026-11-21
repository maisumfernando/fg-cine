package com.fgcine.core.capabilities.probe

import kotlin.math.abs

/** Medidas de um recorte central de um quadro YUV. */
data class FrameSample(
    val meanLuma: Double,
    val histogram: IntArray,
    val laplacianVariance: Double,
    val meanU: Double,
    val meanV: Double,
    val temporalNoise: Double,
) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

/** Veredito de um teste de ISP: o controle pedido mudou a imagem de verdade? */
data class IspMeasurement(val honored: Boolean?, val inconclusive: Boolean, val detail: String)

object FrameMetrics {
    fun histogram(luma: ByteArray): IntArray {
        val bins = IntArray(256)
        for (b in luma) bins[b.toInt() and 0xFF]++
        return bins
    }

    fun mean(luma: ByteArray): Double {
        if (luma.isEmpty()) return 0.0
        var sum = 0L
        for (b in luma) sum += b.toInt() and 0xFF
        return sum.toDouble() / luma.size
    }

    /** Variância do laplaciano: quanto maior, mais nitidez (ou ruído) a imagem tem. */
    fun laplacianVariance(luma: ByteArray, width: Int, height: Int): Double {
        if (width < 3 || height < 3) return 0.0
        var sum = 0.0
        var sumSquares = 0.0
        var count = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val i = row + x
                val value = (luma[i - 1].toInt() and 0xFF) + (luma[i + 1].toInt() and 0xFF) +
                    (luma[i - width].toInt() and 0xFF) + (luma[i + width].toInt() and 0xFF) -
                    4 * (luma[i].toInt() and 0xFF)
                sum += value
                sumSquares += (value * value).toDouble()
                count++
            }
        }
        val mean = sum / count
        return sumSquares / count - mean * mean
    }

    /** Diferença média entre dois quadros seguidos: com a cena parada, isso é ruído. */
    fun temporalNoise(a: ByteArray, b: ByteArray): Double {
        val size = minOf(a.size, b.size)
        if (size == 0) return 0.0
        var sum = 0L
        for (i in 0 until size) sum += abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
        return sum.toDouble() / size
    }

    /** Distância entre histogramas, normalizada: 0 = iguais, 1 = sem nenhuma sobreposição. */
    fun histogramDistance(a: IntArray, b: IntArray): Double {
        val totalA = a.sumOf { it.toLong() }.coerceAtLeast(1)
        val totalB = b.sumOf { it.toLong() }.coerceAtLeast(1)
        var sum = 0.0
        for (i in a.indices) sum += abs(a[i].toDouble() / totalA - b[i].toDouble() / totalB)
        return sum / 2.0
    }

    /** Média por canal em vários recortes, com ruído temporal entre quadros seguidos. */
    fun aggregate(frames: List<CropFrame>): FrameSample {
        require(frames.isNotEmpty())
        val total = IntArray(256)
        var meanLuma = 0.0
        var laplacian = 0.0
        var meanU = 0.0
        var meanV = 0.0
        for (frame in frames) {
            val bins = histogram(frame.luma)
            for (i in total.indices) total[i] += bins[i]
            meanLuma += mean(frame.luma)
            laplacian += laplacianVariance(frame.luma, frame.width, frame.height)
            meanU += frame.meanU
            meanV += frame.meanV
        }
        val n = frames.size.toDouble()
        var noise = 0.0
        if (frames.size > 1) {
            for (i in 0 until frames.size - 1) noise += temporalNoise(frames[i].luma, frames[i + 1].luma)
            noise /= (frames.size - 1)
        }
        return FrameSample(meanLuma / n, total, laplacian / n, meanU / n, meanV / n, noise)
    }

    /** Conta níveis distintos de 10 bits e quantas amostras usam os 2 bits extras. */
    fun tenBitLevels(samples: ShortArray): Pair<Int, Double> {
        if (samples.isEmpty()) return 0 to 0.0
        val seen = BooleanArray(1024)
        var lowBits = 0
        for (s in samples) {
            val tenBit = (s.toInt() and 0xFFFF) ushr 6
            seen[tenBit] = true
            if (tenBit and 0x3 != 0) lowBits++
        }
        return seen.count { it } to lowBits.toDouble() / samples.size
    }
}

class CropFrame(val luma: ByteArray, val width: Int, val height: Int, val meanU: Double, val meanV: Double)

/** Regras de decisão dos testes de ISP, separadas do hardware para poderem ser testadas. */
object IspVerdicts {
    private const val DARK_LUMA = 8.0
    private const val SATURATED_LUMA = 248.0
    private const val MIN_SHARPNESS = 2.0
    private const val MIN_RATIO = 1.08
    private const val MAX_REPEAT_RATIO = 1.30
    private const val MIN_CHROMA_SHIFT = 5.0

    private fun fmt(v: Double) = "%.1f".format(java.util.Locale.ROOT, v)

    private fun badScene(a: FrameSample, b: FrameSample): String? = when {
        a.meanLuma < DARK_LUMA && b.meanLuma < DARK_LUMA -> "cena escura demais"
        a.meanLuma > SATURATED_LUMA && b.meanLuma > SATURATED_LUMA -> "cena estourada"
        else -> null
    }

    fun tonemap(curveA: FrameSample, curveB: FrameSample): IspMeasurement {
        val distance = FrameMetrics.histogramDistance(curveA.histogram, curveB.histogram)
        val shift = abs(curveA.meanLuma - curveB.meanLuma)
        val detail = "brilho médio ${fmt(curveA.meanLuma)} × ${fmt(curveB.meanLuma)}, distância de histograma ${"%.2f".format(java.util.Locale.ROOT, distance)}"
        badScene(curveA, curveB)?.let {
            if (distance < 0.10) return IspMeasurement(null, true, "$it ($detail)")
        }
        return IspMeasurement(distance >= 0.10 && shift >= 4.0, false, detail)
    }

    /**
     * Curva neutra, curva escura e curva neutra de novo. Escurecer funciona mesmo com a cena clara:
     * no primeiro relatório, a curva que clareia encostou no branco e o teste ficou ambíguo.
     */
    fun tonemapDark(neutral1: FrameSample, dark: FrameSample, neutral2: FrameSample, baselineLuma: Double?): IspMeasurement {
        val drop = (neutral1.meanLuma + neutral2.meanLuma) / 2 - dark.meanLuma
        val repeat = abs(neutral1.meanLuma - neutral2.meanLuma)
        val base = baselineLuma?.let { "sem curva ${fmt(it)}; " }.orEmpty()
        val detail = "${base}curva neutra ${fmt(neutral1.meanLuma)} e ${fmt(neutral2.meanLuma)}, curva escura ${fmt(dark.meanLuma)}"
        if (neutral1.meanLuma < DARK_LUMA && dark.meanLuma < DARK_LUMA) return IspMeasurement(null, true, "cena escura demais ($detail)")
        if (repeat >= 25.0) return IspMeasurement(null, true, "a imagem mudou durante o teste ($detail)")
        return IspMeasurement(drop >= 8.0 && drop >= 3 * repeat, false, detail)
    }

    /**
     * Mede ligado, desligado e ligado de novo: a mudança só vale se for bem maior do que a
     * diferença entre as duas medidas iguais. Sem isso, uma cena em movimento vira falso positivo.
     */
    private fun effectBeyondRepeat(on1: Double, off: Double, on2: Double): Boolean? {
        val repeat = ratio(on1, on2)
        if (repeat >= MAX_REPEAT_RATIO) return null
        val effect = ratio((on1 + on2) / 2, off)
        return effect >= MIN_RATIO && effect - 1 >= 2 * (repeat - 1)
    }

    /** Nitidez ligada × desligada: mudança de pelo menos 8% na variância do laplaciano. */
    fun sharpness(on1: FrameSample, off: FrameSample, on2: FrameSample): IspMeasurement {
        val detail = "variância do laplaciano ${fmt(on1.laplacianVariance)} e ${fmt(on2.laplacianVariance)} (ligada) × ${fmt(off.laplacianVariance)} (desligada)"
        if (maxOf(on1.laplacianVariance, off.laplacianVariance) < MIN_SHARPNESS) {
            return IspMeasurement(null, true, "cena sem detalhes ($detail)")
        }
        badScene(on1, off)?.let { return IspMeasurement(null, true, "$it ($detail)") }
        val honored = effectBeyondRepeat(on1.laplacianVariance, off.laplacianVariance, on2.laplacianVariance)
            ?: return IspMeasurement(null, true, "a cena mudou durante o teste ($detail)")
        return IspMeasurement(honored, false, detail)
    }

    /** Redução de ruído muda a nitidez espacial ou o ruído entre quadros. */
    fun noise(on1: FrameSample, off: FrameSample, on2: FrameSample): IspMeasurement {
        val detail = "laplaciano ${fmt(on1.laplacianVariance)} e ${fmt(on2.laplacianVariance)} × ${fmt(off.laplacianVariance)}, ruído temporal " +
            "${"%.2f".format(java.util.Locale.ROOT, on1.temporalNoise)} e ${"%.2f".format(java.util.Locale.ROOT, on2.temporalNoise)} × ${"%.2f".format(java.util.Locale.ROOT, off.temporalNoise)}"
        badScene(on1, off)?.let { return IspMeasurement(null, true, "$it ($detail)") }
        val spatial = effectBeyondRepeat(on1.laplacianVariance, off.laplacianVariance, on2.laplacianVariance)
        val temporal = effectBeyondRepeat(on1.temporalNoise, off.temporalNoise, on2.temporalNoise)
        if (spatial == null && temporal == null) {
            return IspMeasurement(null, true, "a cena mudou durante o teste ($detail)")
        }
        return IspMeasurement(spatial == true || temporal == true, false, detail)
    }

    /** Ganho vermelho deve puxar V para cima; ganho azul deve puxar U para cima. */
    fun whiteBalance(warm: FrameSample, cool: FrameSample): IspMeasurement {
        val deltaV = warm.meanV - cool.meanV
        val deltaU = cool.meanU - warm.meanU
        val detail = "com ganho vermelho U ${fmt(warm.meanU)}, V ${fmt(warm.meanV)}; com ganho azul U ${fmt(cool.meanU)}, V ${fmt(cool.meanV)}"
        badScene(warm, cool)?.let { return IspMeasurement(null, true, "$it ($detail)") }
        return IspMeasurement(deltaV >= MIN_CHROMA_SHIFT && deltaU >= MIN_CHROMA_SHIFT, false, detail)
    }

    /** Com 1/4 do tempo de exposição a imagem precisa escurecer de forma clara. */
    fun manualExposure(full: FrameSample, quarter: FrameSample, echoOk: Boolean): IspMeasurement {
        val detail = "brilho médio ${fmt(full.meanLuma)} (exposição cheia) × ${fmt(quarter.meanLuma)} (1/4)"
        badScene(full, quarter)?.let { return IspMeasurement(null, true, "$it ($detail)") }
        return IspMeasurement(echoOk && full.meanLuma - quarter.meanLuma >= 6.0, false, detail)
    }

    /** Com o obturador fixo, mais ISO precisa clarear a imagem de forma clara. */
    fun manualIso(low: FrameSample, high: FrameSample, echoOk: Boolean): IspMeasurement {
        val detail = "brilho médio ${fmt(low.meanLuma)} (ISO menor) × ${fmt(high.meanLuma)} (ISO maior)"
        badScene(low, high)?.let { return IspMeasurement(null, true, "$it ($detail)") }
        return IspMeasurement(echoOk && high.meanLuma - low.meanLuma >= 6.0, false, detail)
    }

    fun tenBit(levels: Int, lowBitsFraction: Double): IspMeasurement {
        val detail = "$levels níveis de luminância, ${(lowBitsFraction * 100).toInt()}% das amostras usam os 2 bits extras"
        return IspMeasurement(levels > 256 || lowBitsFraction >= 0.30, false, detail)
    }

    private fun ratio(a: Double, b: Double): Double {
        val low = minOf(a, b)
        val high = maxOf(a, b)
        return if (low <= 1e-6) Double.MAX_VALUE else high / low
    }
}
