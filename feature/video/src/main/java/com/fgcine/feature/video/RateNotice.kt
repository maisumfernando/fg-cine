package com.fgcine.feature.video

import kotlin.math.roundToInt

/** Avisos sobre a taxa real da câmera. O calor só é citado quando o nível medido permite dizer isso. */
internal object RateNotice {
    /** A partir deste nível, a câmera do Pura 80 Pro já foi medida entregando menos do que o pedido. */
    private const val WARM_THERMAL_STATUS = 2

    fun whileRecording(fps: Double, thermalStatus: Int): String {
        val real = fps.roundToInt()
        return if (thermalStatus >= WARM_THERMAL_STATUS) {
            "O celular esquentou e a câmera reduziu para $real quadros por segundo. A gravação continua. Apagar a tela ajuda a esfriar."
        } else {
            "A câmera reduziu para $real quadros por segundo. A gravação continua."
        }
    }
}
