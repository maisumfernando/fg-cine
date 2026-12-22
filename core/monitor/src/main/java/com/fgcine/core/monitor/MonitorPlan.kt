package com.fgcine.core.monitor

import kotlin.math.roundToInt

/**
 * O tamanho e o ritmo do que vai para a TV.
 * @param width e [height] já em pé: com o celular na vertical, a altura é maior.
 */
data class MonitorPlan(val width: Int, val height: Int, val fps: Int, val bitrateBps: Int) {
    companion object {
        private const val LONG_SIDE = 1_920
        private const val SHORT_SIDE = 1_080
        private const val MAX_FPS = 30
        private const val BITS_PER_PIXEL = 0.19

        /** A partir daqui a gravação já usa quase tudo o que o codificador do celular tem, e a TV recebe menos pontos. */
        private const val HEAVY_RECORDING = 3_840L * 2_160 * 50

        /**
         * @param aspect largura sobre altura do que sai no arquivo, com o celular deitado.
         * @param upright o celular está em pé.
         * @param tallAllowed a TV decodifica um vídeo de 1920 linhas; se não, a imagem em pé vai com 1080.
         * @param recordingPixels pontos por segundo da gravação em curso; zero sem gravar.
         */
        fun of(aspect: Float, upright: Boolean, cameraFps: Int, tallAllowed: Boolean = true, recordingPixels: Long = 0, step: Int = 2): MonitorPlan {
            val scale = if (recordingPixels >= HEAVY_RECORDING) 2f / 3 else 1f
            val ratio = aspect.coerceIn(0.4f, 4f)
            var long = LONG_SIDE.toFloat()
            var short = long / ratio
            if (short > SHORT_SIDE) {
                short = SHORT_SIDE.toFloat()
                long = short * ratio
            }
            // Um recorte mais alto do que largo com o celular deitado: os lados trocam de papel, e o limite também.
            if (long > LONG_SIDE) long = LONG_SIDE.toFloat()
            if (upright && !tallAllowed && long > SHORT_SIDE) {
                short *= SHORT_SIDE / long
                long = SHORT_SIDE.toFloat()
            }
            fun fit(value: Float) = ((value * scale / step).roundToInt() * step).coerceAtLeast(step)
            val (width, height) = if (upright) fit(short) to fit(long) else fit(long) to fit(short)
            val fps = if (cameraFps <= 0) MAX_FPS else if (cameraFps > MAX_FPS) cameraFps / ((cameraFps + MAX_FPS - 1) / MAX_FPS) else cameraFps
            return MonitorPlan(width, height, fps, (width.toDouble() * height * fps * BITS_PER_PIXEL).toInt())
        }
    }
}
