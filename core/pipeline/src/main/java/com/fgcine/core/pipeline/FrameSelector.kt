package com.fgcine.core.pipeline

/** Decide que quadros da câmera entram no arquivo, e em que instante. */
fun interface FrameSelector {
    /** @return o carimbo do quadro no arquivo, em nanossegundos, ou [SKIP] se ele fica de fora. */
    fun stampFor(timestampNs: Long): Long

    companion object {
        const val SKIP = Long.MIN_VALUE

        /** Todos, no tempo em que aconteceram. */
        fun all() = FrameSelector { it }

        /** Um a cada [every]: 60 por segundo de uma câmera que só entrega 120. */
        fun oneIn(every: Int): FrameSelector {
            var count = 0
            return FrameSelector { stamp -> if (count++ % every == 0) stamp else SKIP }
        }

        /**
         * Time-lapse: um quadro a cada [intervalNs], tocado a [fps] por segundo. O tempo do arquivo é o do vídeo
         * acelerado, não o do relógio.
         */
        fun timeLapse(intervalNs: Long, fps: Int): FrameSelector {
            var first = 0L
            var next = Long.MIN_VALUE
            var taken = 0L
            return FrameSelector { stamp ->
                if (next == Long.MIN_VALUE) {
                    first = stamp
                    next = stamp
                }
                // Meio milissegundo de folga: o quadro certo pode chegar um nada antes da hora.
                if (stamp + 500_000L < next) {
                    SKIP
                } else {
                    // A próxima hora é contada da grade, não deste quadro: os intervalos não vão escorregando.
                    while (next <= stamp + 500_000L) next += intervalNs
                    first + taken++ * 1_000_000_000L / fps
                }
            }
        }
    }
}
