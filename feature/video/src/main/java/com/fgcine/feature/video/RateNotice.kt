package com.fgcine.feature.video

import kotlin.math.roundToInt

/** Avisos sobre a taxa real da câmera. O calor só é citado quando o nível medido permite dizer isso. */
internal object RateNotice {
    /** A partir deste nível, a câmera do Pura 80 Pro já foi medida entregando menos do que o pedido. */
    private const val WARM_THERMAL_STATUS = 2

    fun beforeRecording(fps: Double, target: Int, thermalStatus: Int): String {
        val real = fps.roundToInt()
        return if (thermalStatus >= WARM_THERMAL_STATUS) {
            "Agora a câmera está entregando $real fps em vez de $target, por causa do calor (nível $thermalStatus de 6). " +
                "Se gravar agora, o vídeo sai assim. Esfriar o aparelho deve resolver."
        } else {
            "Agora a câmera está entregando $real fps em vez de $target. Se gravar agora, o vídeo sai assim."
        }
    }

    /** Clipe que já começou abaixo do pedido: a taxa não muda, então nada mais no resultado explicaria. */
    fun belowTarget(target: Int, thermalStatus: Int): String =
        "A câmera ficou abaixo dos $target fps pedidos" + if (thermalStatus >= WARM_THERMAL_STATUS) " (calor: nível $thermalStatus de 6)." else "."

    fun whileRecording(fps: Double, thermalStatus: Int): String {
        val real = fps.roundToInt()
        return if (thermalStatus >= WARM_THERMAL_STATUS) {
            "A câmera reduziu para $real fps: o aparelho está quente (nível $thermalStatus de 6). A gravação continua. Apagar a tela reduz o calor."
        } else {
            "A câmera reduziu para $real fps. A gravação continua."
        }
    }
}
