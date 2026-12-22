package com.fgcine.core.capabilities.options

import com.fgcine.core.capabilities.model.CameraFacts
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Um botão da bandeja de zoom. [optical] é uma lente de verdade; os outros são recortes. */
data class ZoomStop(val zoom: Float, val optical: Boolean)

/**
 * Onde um zoom acontece.
 * @param ratio o zoom que se pede a essa câmera.
 * @param crop o recorte além do que ela alcança (1 = nenhum).
 */
data class ZoomPlace(val cameraId: String, val ratio: Float, val crop: Float)

/**
 * O zoom como uma régua só, de 0,6× ao fim, mesmo passando por câmeras separadas. Quem mexe no zoom não precisa saber
 * qual lente está em uso.
 * @param wideFactor quanto a ultra-angular vale na régua, se o aparelho a tem numa câmera à parte: o ângulo dela diz algo como
 * 0,65, que aparece como 0,6×. O número exato é o que faz a imagem não pular ao trocar de lente.
 */
class ZoomModel(
    private val mainId: String,
    private val mainMax: Float,
    val wideId: String? = null,
    val wideFactor: Float = 1f,
    val stops: List<ZoomStop> = listOf(ZoomStop(1f, true)),
    private val digitalReach: Float = 1f,
) {
    val min: Float get() = if (wideId != null) wideFactor else 1f
    val max: Float get() = mainMax * digitalReach

    /** O começo da régua sem trocar de câmera, para quando isso não é possível (gravando). */
    fun minOf(cameraId: String?): Float = if (cameraId != null && cameraId == wideId) wideFactor else 1f

    fun maxOf(cameraId: String?): Float = if (cameraId != null && cameraId == wideId) 1f else max

    fun locate(zoom: Float): ZoomPlace {
        val z = zoom.coerceIn(min, max)
        if (wideId != null && z < 0.995f) return ZoomPlace(wideId, (z / wideFactor).coerceAtLeast(1f), 1f)
        return ZoomPlace(mainId, z.coerceAtMost(mainMax), (z / mainMax).coerceAtLeast(1f))
    }

    /** Em que ponto da régua (0 a 1) fica um zoom: cada vez que ele dobra, a régua anda o mesmo tanto. */
    fun position(zoom: Float): Float = if (max <= min) 0f else (ln(zoom.coerceIn(min, max) / min) / ln(max / min))

    fun atPosition(position: Float): Float = min * (max / min).toDouble().pow(position.coerceIn(0f, 1f).toDouble()).toFloat()

    /** O botão que corresponde a este zoom: o último que não passa dele. */
    fun stopFor(zoom: Float): Int = stops.indexOfLast { it.zoom <= zoom + 0.02f }.coerceAtLeast(0)

    companion object {
        /** O quanto recortar além da câmera: mais que isso, a imagem vira mancha. */
        private const val PHOTO_DIGITAL_REACH = 3f

        /**
         * @param lenses a bandeja calculada pelo perfil, com a tele no ponto em que ela assume.
         * @param measuredWide quanto a ultra-angular vale de verdade, se o app já a encaixou na principal: vale mais que a conta.
         */
        fun back(lenses: List<LensOption>, main: CameraFacts, digital: Boolean, measuredWide: Float? = null): ZoomModel {
            val wide = lenses.firstOrNull { it.cameraId != main.id && !it.macro }
            val factor = wide?.let { measuredWide ?: it.factor.takeIf { f -> f < 1f } ?: 0.6f } ?: 1f
            val stops = lenses.filter { !it.macro }.map { lens ->
                if (lens === wide) ZoomStop(factor, true) else ZoomStop(lens.zoomRatio, !lens.digital)
            }
            return ZoomModel(main.id, main.zoomRatioMax ?: main.maxDigitalZoom ?: 1f, wide?.cameraId, factor, stops.ifEmpty { listOf(ZoomStop(1f, true)) }, if (digital) PHOTO_DIGITAL_REACH else 1f)
        }

        fun front(camera: CameraFacts): ZoomModel {
            val max = camera.zoomRatioMax ?: camera.maxDigitalZoom ?: 1f
            val stops = listOf(ZoomStop(1f, true)) + if (max >= 2f) listOf(ZoomStop(2f, false)) else emptyList()
            return ZoomModel(camera.id, max, stops = stops)
        }

        /** O zoom como aparece na tela: "0,6×", "1×", "3,4×", "12×". */
        fun label(zoom: Float): String {
            val tenths = (zoom * 10 + 0.001f).toInt() / 10f
            return if (tenths >= 10f || abs(tenths - tenths.roundToInt()) < 0.05f) "${tenths.roundToInt()}×" else "%.1f×".format(Locale.ROOT, tenths).replace('.', ',')
        }
    }
}
