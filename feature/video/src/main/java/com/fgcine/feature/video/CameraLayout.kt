package com.fgcine.feature.video

/** Um retângulo da tela em pé, em dp. */
data class Area(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerY: Float get() = top + height / 2
}

/**
 * Onde fica cada parte da câmera, em dp.
 * @param image a imagem inteira, como vai para o arquivo.
 * @param zoomTop o alto da linha do zoom (e da régua, que toma o lugar dela).
 * @param zoomOnImage a linha do zoom está por cima da imagem.
 * @param stripTop o alto da faixa do modo (Pro, cenas, velocidades).
 */
data class CameraFrames(
    val band: Float,
    val image: Area,
    val zoomTop: Float,
    val zoomOnImage: Boolean,
    val stripTop: Float,
    val carouselTop: Float,
    val shutterTop: Float,
    val shutterHeight: Float,
) {
    /** Quanto da imagem fica atrás da faixa de cima. */
    val hiddenTop: Float get() = (band - image.top).coerceAtLeast(0f)

    /** A imagem acaba aqui para quem olha: o que passa disto está atrás dos controles. */
    val visibleBottom: Float get() = minOf(image.bottom, carouselTop)
}

/**
 * A conta que divide a tela. A regra é uma só: a imagem aparece inteira e nada fica em cima dela além do que precisa
 * dela para fazer sentido. Os modos e o disparador têm lugar fixo: trocar de modo não os move.
 */
object CameraLayout {
    const val BAND = 52f
    const val CAROUSEL = 44f
    const val STRIP = 56f
    const val ZOOM = 44f
    private const val SHUTTER_MIN = 96f
    private const val SHUTTER_MAX = 132f

    /** Quanto a imagem pode passar por trás dos controles antes de valer mais a pena encolhê-la. */
    private const val MAX_OVERLAP = 64f
    private const val TOP_GAP = 8f
    private const val GAP = 10f

    /**
     * @param bottomInset a barra de navegação do sistema.
     * @param cutoutBottom até onde vai o furo ou recorte do alto da tela.
     * @param aspect a proporção do arquivo com o celular deitado (16:9 é 1,78): em pé, a imagem é alta.
     * @param strip o modo tem uma faixa própria.
     */
    fun of(width: Float, height: Float, bottomInset: Float, cutoutBottom: Float, aspect: Float, strip: Boolean): CameraFrames {
        val band = maxOf(BAND, cutoutBottom + 6f)
        val spare = height - bottomInset - CAROUSEL - width * 16f / 9f
        val shutterHeight = spare.coerceIn(SHUTTER_MIN, SHUTTER_MAX)
        val carouselTop = height - bottomInset - shutterHeight - CAROUSEL
        val stripTop = carouselTop - STRIP
        val full = width * aspect
        val room = carouselTop - band
        val image = when {
            // Cabe abaixo da faixa de cima. O lugar do zoom e da faixa do modo é sempre reservado: a imagem não muda de
            // posição entre dois modos com a mesma proporção.
            full <= room -> {
                val left = room - full - (ZOOM + GAP * 2 + STRIP)
                Area(0f, band + if (left > 0) left * 0.4f else minOf(TOP_GAP / 2, (room - full) / 2), width, full)
            }
            // Alta demais para começar abaixo da faixa: vai até o alto da tela, por trás dela.
            full <= carouselTop + MAX_OVERLAP -> Area(0f, 0f, width, full)
            // Comprida demais até para isso: encolhe e fica inteira entre a faixa e os modos. Mais estreita que a tela,
            // ela não serve de fundo para os botões do alto, que ficariam metade em cima dela, metade fora.
            else -> {
                val tall = carouselTop - band - TOP_GAP
                val scaled = tall / aspect
                Area((width - scaled) / 2, band, scaled, tall)
            }
        }
        val floor = if (strip) stripTop else carouselTop
        val below = floor - image.bottom
        val zoomOnImage = below < ZOOM + GAP
        val zoomTop = if (zoomOnImage) minOf(image.bottom, floor) - GAP - ZOOM else image.bottom + (below - ZOOM) / 2
        // Uma imagem que quase cabe não fica com uma fresta: começa na faixa ou no alto.
        return CameraFrames(band, image.copy(top = if (image.top < TOP_GAP) 0f else image.top), zoomTop, zoomOnImage, stripTop, carouselTop, carouselTop + CAROUSEL, shutterHeight)
    }
}
