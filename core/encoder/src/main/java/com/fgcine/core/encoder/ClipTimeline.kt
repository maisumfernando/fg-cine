package com.fgcine.core.encoder

/**
 * Do relógio da câmera ao tempo do arquivo. O primeiro quadro é o zero, e cada pausa é um corte: o tempo entre o
 * último quadro de antes e o primeiro de depois sai, igual para a imagem e para o som.
 */
class ClipTimeline(fps: Int) {
    private val frameUs = 1_000_000L / fps.coerceAtLeast(1)

    /** Um trecho que não existe no arquivo, no relógio da câmera. */
    private class Cut(val startUs: Long, val endUs: Long)

    private val cuts = ArrayList<Cut>()
    private var lastVideoUs = -1L

    /** O intervalo que a câmera vem mantendo de verdade: com o celular muito quente, ela pode estar bem abaixo do pedido. */
    private var paceUs = frameUs
    private var resumed = false
    private var framesSinceResume = 0

    var baseUs = -1L
        private set

    /** Pausado: esperando o primeiro quadro de depois para saber o tamanho do corte. */
    var waiting = false
        private set

    val pausedUs: Long get() = cuts.sumOf { it.endUs - it.startUs }
    val durationUs: Long get() = if (baseUs < 0) 0 else lastVideoUs - baseUs - pausedUs

    fun pause() {
        if (baseUs < 0) return
        waiting = true
        resumed = false
        framesSinceResume = 0
    }

    fun resume() {
        resumed = true
    }

    /** @return o instante do quadro no arquivo. */
    fun video(stampUs: Long): Long {
        if (baseUs < 0) baseUs = stampUs
        val step = stampUs - lastVideoUs
        // Os quadros que já estavam a caminho quando a pausa foi pedida continuam colados nos anteriores.
        if (waiting && lastVideoUs >= 0) {
            if (step > maxOf(frameUs, paceUs) * GAP_FRAMES) {
                cuts += Cut(lastVideoUs + frameUs, stampUs)
                waiting = false
            } else if (resumed && ++framesSinceResume >= SETTLED_FRAMES) {
                // A pausa foi curta demais para abrir um buraco: não há o que cortar.
                waiting = false
            }
        } else if (lastVideoUs >= 0 && step > 0) {
            paceUs += (step.coerceAtMost(frameUs * SLOWEST_FRAMES) - paceUs) / PACE_SHARE
        }
        lastVideoUs = maxOf(lastVideoUs, stampUs)
        return stampUs - baseUs - pausedUs
    }

    /** @return o instante do som no arquivo, [DROP] se ele fica de fora ou [HOLD] se ainda não dá para saber. */
    fun audio(stampUs: Long): Long {
        if (baseUs < 0 || stampUs < baseUs) return DROP
        if (waiting && stampUs > lastVideoUs + frameUs) return HOLD
        var removed = 0L
        for (cut in cuts) {
            if (stampUs >= cut.endUs) {
                removed += cut.endUs - cut.startUs
            } else if (stampUs >= cut.startUs) {
                return DROP
            }
        }
        return stampUs - baseUs - removed
    }

    companion object {
        const val DROP = -1L
        const val HOLD = -2L
        private const val GAP_FRAMES = 3
        private const val SETTLED_FRAMES = 8
        private const val SLOWEST_FRAMES = 12
        private const val PACE_SHARE = 4
    }
}
