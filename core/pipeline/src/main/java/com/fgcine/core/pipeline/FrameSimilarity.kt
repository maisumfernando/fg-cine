package com.fgcine.core.pipeline

import kotlin.math.abs
import kotlin.math.sqrt

/** Uma miniatura quadrada em tons de cinza (0 a 255), linha por linha. */
class Thumbnail(val timestampNs: Long, val size: Int, val luma: FloatArray)

enum class ImageVerdict(val label: String) {
    CONFERE("imagem confere"),
    CORROMPIDA("imagem corrompida"),
    INCONCLUSIVA("inconclusiva"),
    SEM_QUADRO("quadro não decodifica"),
}

/** @param zoom quantas vezes o arquivo está mais fechado que o visor; abaixo de 1, mais aberto. */
data class FrameCheck(val atMs: Long, val verdict: ImageVerdict, val correlation: Double, val referenceSpread: Double, val decodedSpread: Double, val zoom: Double = 1.0)

/**
 * Compara o que a câmera viu com o que ficou no arquivo, em miniaturas. Um arquivo corrompido não se
 * parece com a cena: a correlação cai perto de zero. A rotação do arquivo não importa, porque as oito
 * orientações possíveis são testadas.
 */
object FrameSimilarity {
    fun mean(values: FloatArray): Double = values.sumOf { it.toDouble() } / values.size

    fun spread(values: FloatArray): Double {
        val m = mean(values)
        return sqrt(values.sumOf { (it - m) * (it - m) } / values.size)
    }

    fun correlation(a: FloatArray, b: FloatArray): Double {
        val ma = mean(a)
        val mb = mean(b)
        var num = 0.0
        var da = 0.0
        var db = 0.0
        for (i in a.indices) {
            val x = a[i] - ma
            val y = b[i] - mb
            num += x * y
            da += x * x
            db += y * y
        }
        if (da < 1e-9 || db < 1e-9) return 0.0
        return num / sqrt(da * db)
    }

    /** As oito formas de girar e espelhar um quadrado. */
    fun orientations(src: FloatArray, n: Int): List<FloatArray> {
        fun transform(map: (Int, Int) -> Int) = FloatArray(n * n) { i -> src[map(i / n, i % n)] }
        return listOf(
            src,
            transform { r, c -> c * n + (n - 1 - r) },
            transform { r, c -> (n - 1 - r) * n + (n - 1 - c) },
            transform { r, c -> (n - 1 - c) * n + r },
            transform { r, c -> r * n + (n - 1 - c) },
            transform { r, c -> (n - 1 - r) * n + c },
            transform { r, c -> c * n + r },
            transform { r, c -> (n - 1 - c) * n + (n - 1 - r) },
        )
    }

    fun bestCorrelation(reference: FloatArray, candidate: FloatArray, n: Int): Double =
        orientations(candidate, n).maxOf { correlation(reference, it) }

    /** O miolo da imagem, [zoom] vezes mais perto. */
    fun closer(src: FloatArray, n: Int, zoom: Double): FloatArray = FloatArray(n * n) { i ->
        fun at(cell: Int) = (((cell + 0.5) / n - 0.5) / zoom + 0.5) * n - 0.5
        val y = at(i / n).coerceIn(0.0, n - 1.0)
        val x = at(i % n).coerceIn(0.0, n - 1.0)
        val top = y.toInt().coerceAtMost(n - 2)
        val left = x.toInt().coerceAtMost(n - 2)
        val fy = y - top
        val fx = x - left
        fun row(r: Int) = src[r * n + left] * (1 - fx) + src[r * n + left + 1] * fx
        (row(top) * (1 - fy) + row(top + 1) * fy).toFloat()
    }

    /** O enquadramento em que as duas imagens mais se parecem, e o quanto. */
    fun bestZoom(reference: FloatArray, decoded: FloatArray, n: Int): Pair<Double, Double> {
        var best = 1.0 to bestCorrelation(reference, decoded, n)
        var zoom = ZOOM_STEP
        while (zoom <= ZOOM_LIMIT) {
            val file = bestCorrelation(closer(reference, n, zoom), decoded, n)
            if (file > best.second) best = zoom to file
            val view = bestCorrelation(reference, closer(decoded, n, zoom), n)
            if (view > best.second) best = 1 / zoom to view
            zoom *= ZOOM_STEP
        }
        return best
    }

    /**
     * @param reference o que a câmera viu; [decoded] o quadro do arquivo no mesmo instante, ou nulo se não decodificou.
     */
    fun judge(atMs: Long, reference: FloatArray, decoded: FloatArray?, n: Int): FrameCheck {
        if (decoded == null) return FrameCheck(atMs, ImageVerdict.SEM_QUADRO, 0.0, spread(reference), 0.0)
        val refSpread = spread(reference)
        val decSpread = spread(decoded)
        // Cena lisa (lente tampada, parede): não há desenho para comparar, só o brilho e a ausência de ruído.
        if (refSpread < FLAT) {
            val verdict = when {
                decSpread > NOISY && abs(mean(decoded) - mean(reference)) > MEAN_GAP -> ImageVerdict.CORROMPIDA
                decSpread < NOISY -> ImageVerdict.CONFERE
                else -> ImageVerdict.INCONCLUSIVA
            }
            return FrameCheck(atMs, verdict, 0.0, refSpread, decSpread)
        }
        val corr = bestCorrelation(reference, decoded, n)
        // A imagem pode estar perfeita e só mostrar um pedaço do que se via, ou mais: a câmera às vezes fecha o quadro
        // apenas na gravação.
        if (corr < CERTAIN) {
            val (zoom, similar) = bestZoom(reference, decoded, n)
            if (similar >= FRAMED_MATCH && similar > corr + BETTER) return FrameCheck(atMs, ImageVerdict.CONFERE, similar, refSpread, decSpread, zoom)
        }
        val verdict = when {
            corr >= MATCH -> ImageVerdict.CONFERE
            corr < MISMATCH -> ImageVerdict.CORROMPIDA
            else -> ImageVerdict.INCONCLUSIVA
        }
        return FrameCheck(atMs, verdict, corr, refSpread, decSpread)
    }

    /**
     * Um arquivo corrompido sai corrompido do começo ao fim: a maioria das conferências aponta isso.
     * Um quadro isolado diferente (movimento brusco, flash) não condena o clipe, mas também não deixa
     * dizer que confere: fica inconclusivo, sem desligar nenhum recurso à toa.
     */
    fun overall(checks: List<FrameCheck>): ImageVerdict {
        if (checks.isEmpty()) return ImageVerdict.INCONCLUSIVA
        val bad = checks.count { it.verdict == ImageVerdict.SEM_QUADRO || it.verdict == ImageVerdict.CORROMPIDA }
        return when {
            bad * 2 > checks.size -> ImageVerdict.CORROMPIDA
            bad > 0 -> ImageVerdict.INCONCLUSIVA
            checks.any { it.verdict == ImageVerdict.CONFERE } -> ImageVerdict.CONFERE
            else -> ImageVerdict.INCONCLUSIVA
        }
    }

    const val SIZE = 24
    private const val FLAT = 4.0
    private const val NOISY = 12.0
    private const val MEAN_GAP = 30.0
    // Medido no Pura 80 Pro: arquivos certos ficaram em 0,998 ou mais; o 4K60 corrompido, em 0,52.
    private const val MATCH = 0.80
    private const val MISMATCH = 0.60

    // Com o enquadramento livre, há mais chances de duas imagens diferentes se parecerem: a exigência é maior.
    private const val FRAMED_MATCH = 0.93
    private const val CERTAIN = 0.97
    private const val BETTER = 0.02
    private const val ZOOM_STEP = 1.02
    private const val ZOOM_LIMIT = 1.9
}
