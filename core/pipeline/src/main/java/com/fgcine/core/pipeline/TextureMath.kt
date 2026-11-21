package com.fgcine.core.pipeline

/**
 * Geometria do pipeline, sem depender do que o aparelho coloca na matriz da SurfaceTexture.
 *
 * O buffer da câmera chega sempre na orientação do sensor. O arquivo guarda os quadros assim e
 * indica a rotação no metadado; o visor gira ao desenhar. Na textura, t = 0 é a primeira linha
 * do buffer, ou seja, o topo da imagem.
 */
object TextureMath {
    /**
     * De um ponto de saída (u para a direita, v para cima) ao ponto na textura.
     * @param rotationDegrees giro horário aplicado à imagem do sensor.
     * @param mirror espelha depois de girar, como no visor da câmera frontal.
     */
    fun map(rotationDegrees: Int, mirror: Boolean, u: Float, v: Float): Pair<Float, Float> {
        val dy = 1f - v
        val dx = if (mirror) 1f - u else u
        return when (((rotationDegrees % 360) + 360) % 360) {
            90 -> dy to 1f - dx
            180 -> 1f - dx to 1f - dy
            270 -> 1f - dy to dx
            else -> dx to dy
        }
    }

    /** [map] seguido do recorte central: só a fração [cropS] da largura e [cropT] da altura do buffer. */
    fun mapCropped(rotationDegrees: Int, mirror: Boolean, cropS: Float, cropT: Float, u: Float, v: Float): Pair<Float, Float> {
        val (s, t) = map(rotationDegrees, mirror, u, v)
        return (0.5f + (s - 0.5f) * cropS) to (0.5f + (t - 0.5f) * cropT)
    }

    /** Matriz 4×4 em ordem de coluna, para o shader, equivalente a [mapCropped]. */
    fun transform(rotationDegrees: Int, mirror: Boolean, cropS: Float = 1f, cropT: Float = 1f): FloatArray {
        val (cs, ct) = mapCropped(rotationDegrees, mirror, cropS, cropT, 0f, 0f)
        val (us, ut) = mapCropped(rotationDegrees, mirror, cropS, cropT, 1f, 0f)
        val (vs, vt) = mapCropped(rotationDegrees, mirror, cropS, cropT, 0f, 1f)
        return floatArrayOf(
            us - cs, ut - ct, 0f, 0f,
            vs - cs, vt - ct, 0f, 0f,
            0f, 0f, 1f, 0f,
            cs, ct, 0f, 1f,
        )
    }

    /** De um toque no visor (x para a direita, y para baixo, de 0 a 1) ao ponto no quadro do sensor. */
    fun viewToSensor(rotationDegrees: Int, mirror: Boolean, x: Float, y: Float, cropS: Float = 1f, cropT: Float = 1f): Pair<Float, Float> =
        mapCropped(rotationDegrees, mirror, cropS, cropT, x, 1f - y)

    /** Rotação gravada no arquivo, conforme a documentação de SENSOR_ORIENTATION. */
    fun recordingRotation(sensorOrientation: Int, deviceOrientation: Int, isFront: Boolean): Int {
        val snapped = ((deviceOrientation + 45) / 90 * 90) % 360
        val signed = if (isFront) -snapped else snapped
        return (sensorOrientation + signed + 360) % 360
    }
}
