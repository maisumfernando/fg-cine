package com.fgcine.core.pipeline

import kotlin.math.cos
import kotlin.math.sin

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

    /**
     * A matriz [matrix] lendo a textura um pouco deslocada: [scale] vezes mais aberta e girada de [turn] radianos em volta do
     * centro dela, e andando [dx] e [dy]. [aspect] é a largura sobre a altura da textura.
     */
    fun adjusted(matrix: FloatArray, scale: Float, turn: Float, aspect: Float, dx: Float, dy: Float): FloatArray {
        val c = cos(turn) * scale
        val s = sin(turn) * scale
        fun turned(x: Float, y: Float) = (c * x - s * y / aspect) to (s * x * aspect + c * y)
        val (ux, uy) = turned(matrix[0], matrix[1])
        val (vx, vy) = turned(matrix[4], matrix[5])
        val (ox, oy) = turned(matrix[12] - 0.5f, matrix[13] - 0.5f)
        return matrix.copyOf().also {
            it[0] = ux
            it[1] = uy
            it[4] = vx
            it[5] = vy
            it[12] = ox + 0.5f + dx
            it[13] = oy + 0.5f + dy
        }
    }

    /**
     * A mesma imagem com a primeira linha embaixo. A GPU lê os pixels de baixo para cima: desenhada assim, a leitura
     * já sai na ordem de um arquivo de imagem.
     */
    fun upsideDown(matrix: FloatArray): FloatArray = matrix.copyOf().also {
        it[12] = matrix[12] + matrix[4]
        it[13] = matrix[13] + matrix[5]
        it[4] = -matrix[4]
        it[5] = -matrix[5]
    }

    /**
     * As duas matrizes levam um ponto da saída à mesma textura, cada uma do seu jeito. Esta leva um ponto da saída de
     * [target] ao ponto da saída de [base] que mostra a mesma coisa: serve para girar uma imagem já desenhada com [base].
     */
    fun between(target: FloatArray, base: FloatArray): FloatArray {
        val det = base[0] * base[5] - base[4] * base[1]
        fun back(s: Float, t: Float): Pair<Float, Float> = (base[5] * s - base[4] * t) / det to (base[0] * t - base[1] * s) / det
        val (ux, uy) = back(target[0], target[1])
        val (vx, vy) = back(target[4], target[5])
        val (ox, oy) = back(target[12] - base[12], target[13] - base[13])
        return floatArrayOf(ux, uy, 0f, 0f, vx, vy, 0f, 0f, 0f, 0f, 1f, 0f, ox, oy, 0f, 1f)
    }

    /** De um toque no visor (x para a direita, y para baixo, de 0 a 1) ao ponto no quadro do sensor. */
    fun viewToSensor(rotationDegrees: Int, mirror: Boolean, x: Float, y: Float, cropS: Float = 1f, cropT: Float = 1f): Pair<Float, Float> =
        mapCropped(rotationDegrees, mirror, cropS, cropT, x, 1f - y)

    /** O caminho inverso de [viewToSensor]: de um ponto do quadro do sensor ao lugar dele no visor. */
    fun sensorToView(rotationDegrees: Int, mirror: Boolean, sx: Float, sy: Float, cropS: Float = 1f, cropT: Float = 1f): Pair<Float, Float> {
        val s = 0.5f + (sx - 0.5f) / cropS
        val t = 0.5f + (sy - 0.5f) / cropT
        val (dx, dy) = when (((rotationDegrees % 360) + 360) % 360) {
            90 -> 1f - t to s
            180 -> 1f - s to 1f - t
            270 -> t to 1f - s
            else -> s to t
        }
        return (if (mirror) 1f - dx else dx) to dy
    }

    /** Rotação gravada no arquivo, conforme a documentação de SENSOR_ORIENTATION. */
    fun recordingRotation(sensorOrientation: Int, deviceOrientation: Int, isFront: Boolean): Int {
        val snapped = ((deviceOrientation + 45) / 90 * 90) % 360
        val signed = if (isFront) -snapped else snapped
        return (sensorOrientation + signed + 360) % 360
    }
}
