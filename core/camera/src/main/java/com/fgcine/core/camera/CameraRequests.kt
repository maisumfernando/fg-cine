package com.fgcine.core.camera

import android.hardware.camera2.CameraMetadata
import android.view.Surface

/**
 * Controles manuais. Nulo deixa o automático cuidar daquilo.
 * @param kelvin temperatura de cor. A câmera só aceita os seus modos prontos: ela usa o mais próximo, e a GPU
 * completa a diferença (ver [WhiteBalance]).
 * @param focusDiopters 0 é infinito; quanto maior, mais perto.
 */
data class ManualControls(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val evSteps: Int = 0,
    val kelvin: Int? = null,
    val focusDiopters: Float? = null,
) {
    /** A câmera não mede mais a luz: o que faltar aqui quem ajusta é o app. */
    val manualExposure: Boolean get() = iso != null || exposureNs != null
    val halfAutomatic: Boolean get() = (iso == null) != (exposureNs == null)
    val isAutomatic: Boolean get() = !manualExposure && evSteps == 0 && kelvin == null && focusDiopters == null
}

/** Os modos prontos de branco da câmera e a temperatura de cor de cada um. */
object WhiteBalance {
    const val MIN_KELVIN = 2_300
    const val MAX_KELVIN = 10_000

    private val presets = listOf(
        CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT to 2_850,
        CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT to 4_200,
        CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT to 5_500,
        CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to 6_600,
    )

    /** @return o modo da câmera mais próximo e a temperatura que ele representa; nulo se ela não tem nenhum. */
    fun nearest(kelvin: Int, available: IntArray?): Pair<Int, Int>? =
        presets.filter { available?.contains(it.first) == true }.minByOrNull { kotlin.math.abs(1e6 / it.second - 1e6 / kelvin) }
}

/** O flash das fotos. */
enum class StillFlash { OFF, AUTO, ON }

/**
 * O que se pede à câmera enquanto a imagem corre.
 * @param fps a taxa. Na foto, é o teto: no escuro, os quadros podem durar mais para clarear.
 * @param streamAspect largura sobre altura da imagem pedida: diz que parte do sensor aparece.
 */
data class StreamRequest(
    val fps: Int,
    val photo: Boolean = false,
    val streamAspect: Float = 16f / 9f,
    val stabilization: Boolean = false,
    val zoomRatio: Float = 1f,
    val manual: ManualControls? = null,
    /** Lente macro: o foco automático procura de perto primeiro. */
    val macro: Boolean = false,
    /** Foto natural: sem nitidez extra, redução de ruído mínima, JPEG na qualidade máxima. */
    val natural: Boolean = false,
    /** Luz contínua (lanterna), se a câmera tiver flash. */
    val torch: Boolean = false,
    /** Compensação de exposição do toque no visor, em passos da câmera. Não vale com exposição manual. */
    val exposureBias: Int = 0,
    val recipe: VendorRecipe = VendorRecipe.PLAIN,
    /** Em alta velocidade, a taxa cheia mesmo só com o visor: é a GPU que manda os quadros ao codificador. */
    val fullRate: Boolean = false,
    /** Procurar rostos (retrato e sorriso). */
    val faces: Boolean = false,
    /** O que o app calculou para a metade automática da exposição manual. */
    val meteredIso: Int? = null,
    val meteredExposureNs: Long? = null,
)

/**
 * Uma sessão da câmera.
 * @param live as saídas que recebem quadros desde já.
 * @param standby as que entram na sessão e só recebem quadros depois (gravação, foto).
 */
class SessionSpec(val live: List<Surface>, val standby: List<Surface>, val request: StreamRequest, val highSpeed: Boolean = false)

/** Um rosto na imagem, em frações do quadro que a câmera entrega. */
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float, val score: Int) {
    val area: Float get() = (right - left) * (bottom - top)
}

/**
 * Medidas do último quadro.
 * @param focusDiopters distância do foco em dioptrias (1 / metros): quanto maior, mais perto.
 * @param afState um dos CONTROL_AF_STATE_*.
 */
data class CaptureInfo(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val focalLengthMm: Float? = null,
    val activeLens: String? = null,
    val focusDiopters: Float? = null,
    val afState: Int? = null,
    /** O que a câmera diz ter aplicado de nitidez e de redução de ruído (para conferir a foto natural). */
    val edgeMode: Int? = null,
    val noiseMode: Int? = null,
    /** Um dos CONTROL_AE_STATE_*: diz, entre outras coisas, se a cena pede flash. */
    val aeState: Int? = null,
    val awbMode: Int? = null,
    val apertureF: Float? = null,
    val faces: List<FaceBox> = emptyList(),
)

/** Como terminou um toque para focar. */
data class FocusEvent(val focused: Boolean, val locked: Boolean)
