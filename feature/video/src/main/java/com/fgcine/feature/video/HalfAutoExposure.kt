package com.fgcine.feature.video

import kotlin.math.abs
import kotlin.math.pow

/**
 * A metade automática da exposição manual. A câmera só sabe cuidar do ISO e do obturador juntos: com um deles fixo, é
 * o app que mede a luz da imagem e acerta o outro, aos poucos, para o brilho não pular.
 */
class HalfAutoExposure(private val isoRange: IntRange, private val exposureRangeNs: LongRange) {
    private var target = DEFAULT_TARGET

    /** O brilho que a câmera escolheu sozinha nesta cena: é ele que se mantém. */
    fun startFrom(brightness: Float) {
        if (brightness > 0f) target = brightness.coerceIn(0.28f, 0.55f)
    }

    /**
     * @param brightness o brilho médio da imagem agora, de 0 a 1.
     * @param ev quanto a pessoa quer mais claro ou mais escuro, em pontos de exposição.
     * @return o novo valor, ou nulo se o de agora já serve.
     */
    fun nextIso(brightness: Float, iso: Int, ev: Float): Int? {
        val next = (iso * step(brightness, ev)).toInt().coerceIn(isoRange)
        return next.takeIf { abs(it - iso) > iso * TOLERANCE }
    }

    /** @param longestNs o obturador não passa disso (a duração do quadro, no vídeo). */
    fun nextExposure(brightness: Float, exposureNs: Long, ev: Float, longestNs: Long): Long? {
        val top = minOf(exposureRangeNs.last, longestNs).coerceAtLeast(exposureRangeNs.first)
        val next = (exposureNs * step(brightness, ev)).toLong().coerceIn(exposureRangeNs.first, top)
        return next.takeIf { abs(it - exposureNs) > exposureNs * TOLERANCE }
    }

    private fun step(brightness: Float, ev: Float): Float {
        // O brilho da imagem não é proporcional à luz: a conta é feita na luz, e dá só metade do passo por vez.
        val light = brightness.coerceAtLeast(0.01f).pow(GAMMA)
        val wanted = target.pow(GAMMA) * 2f.pow(ev)
        return (wanted / light).pow(DAMPING).coerceIn(0.5f, 2f)
    }

    private companion object {
        const val DEFAULT_TARGET = 0.42f
        const val GAMMA = 2.2f
        const val DAMPING = 0.5f
        const val TOLERANCE = 0.04f
    }
}
