package com.fgcine.feature.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.fgcine.core.pipeline.FrameCheck
import com.fgcine.core.pipeline.FrameSimilarity
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.pipeline.Thumbnail

/** Uma miniatura da câmera e o instante dela no arquivo. */
class ClipReference(val fileTimeUs: Long, val thumbnail: Thumbnail)

data class ClipIntegrityResult(val verdict: ImageVerdict, val checks: List<FrameCheck>) {
    /** Quantas vezes o arquivo está mais fechado que o visor, pelo do meio entre os quadros que conferem. */
    val zoom: Double get() = checks.filter { it.verdict == ImageVerdict.CONFERE }.map { it.zoom }.sorted().let { if (it.isEmpty()) 1.0 else it[it.size / 2] }

    /** Que parte do visor o arquivo mostra. Um arquivo mais aberto que o visor não atrapalha: nada do que se vê se perde. */
    val viewCrop: Float get() = zoom.takeIf { it > SAME_FRAME }?.let { (1 / it).toFloat() } ?: 1f

    /** O quanto o arquivo se parece com o que se viu, no quadro do meio. */
    val likeness: Double get() = checks.map { it.correlation }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }

    private companion object {
        const val SAME_FRAME = 1.03
    }
}

/**
 * Confere se o arquivo mostra o que a câmera viu: decodifica quadros nos instantes das miniaturas e
 * compara. Pega o defeito que mais importa e que nenhuma medida de taxa pega: a imagem corrompida.
 */
object ClipIntegrity {
    fun check(context: Context, uri: Uri, references: List<ClipReference>): ClipIntegrityResult {
        if (references.isEmpty()) return ClipIntegrityResult(ImageVerdict.INCONCLUSIVA, emptyList())
        val retriever = MediaMetadataRetriever()
        val checks = try {
            retriever.setDataSource(context, uri)
            // A referência tirada no instante de parar pode cair depois do último quadro do arquivo (no caminho
            // direto a câmera para antes): comparar com outro quadro daria um falso "corrompido".
            val durationUs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1_000)
            val usable = if (durationUs == null) references else references.filter { it.fileTimeUs <= durationUs - END_MARGIN_US }.ifEmpty { references.take(1) }
            usable.map { reference ->
                val frame = runCatching {
                    retriever.getScaledFrameAtTime(reference.fileTimeUs.coerceAtLeast(0), MediaMetadataRetriever.OPTION_CLOSEST, DECODE_SIDE, DECODE_SIDE)
                }.getOrNull()
                val luma = frame?.let { squash(it, reference.thumbnail.size) }
                frame?.recycle()
                FrameSimilarity.judge(reference.fileTimeUs / 1_000, reference.thumbnail.luma, luma, reference.thumbnail.size)
            }
        } catch (t: Throwable) {
            references.map { FrameSimilarity.judge(it.fileTimeUs / 1_000, it.thumbnail.luma, null, it.thumbnail.size) }
        } finally {
            runCatching { retriever.release() }
        }
        return ClipIntegrityResult(FrameSimilarity.overall(checks), checks)
    }

    /** Média por blocos até um quadrado n×n: a proporção some, mas as orientações testadas cuidam disso. */
    private fun squash(bitmap: Bitmap, n: Int): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val sums = FloatArray(n * n)
        val counts = IntArray(n * n)
        for (y in 0 until h) {
            val row = (y * n / h).coerceAtMost(n - 1)
            for (x in 0 until w) {
                val col = (x * n / w).coerceAtMost(n - 1)
                val p = pixels[y * w + x]
                val luma = 0.2126f * ((p shr 16) and 0xFF) + 0.7152f * ((p shr 8) and 0xFF) + 0.0722f * (p and 0xFF)
                sums[row * n + col] += luma
                counts[row * n + col]++
            }
        }
        return FloatArray(n * n) { if (counts[it] > 0) sums[it] / counts[it] else 0f }
    }

    private const val DECODE_SIDE = 192
    private const val END_MARGIN_US = 120_000L
}
