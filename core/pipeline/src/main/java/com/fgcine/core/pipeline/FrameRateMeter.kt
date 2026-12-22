package com.fgcine.core.pipeline

/** Mede a taxa real pelos carimbos de tempo dos quadros: uma janela recente e o total desde o início. */
class FrameRateMeter(private val windowNs: Long = 1_000_000_000L) {
    private val times = ArrayDeque<Long>()
    private var first = -1L
    private var last = -1L
    private var total = 0
    private var gapCount = 0
    private var typicalNs = 0L
    private var slowStreak = 0
    private var expectGap = false

    /** A gravação volta de uma pausa: o próximo intervalo é longo de propósito e não conta como salto. */
    @Synchronized
    fun afterPause() {
        expectGap = true
        times.clear()
    }

    @Synchronized
    fun add(timestampNs: Long, expectedFps: Int) {
        if (last >= 0) {
            if (timestampNs <= last) return
            if (expectGap) expectGap = false else noteInterval(timestampNs - last, expectedFps)
        } else {
            first = timestampNs
        }
        last = timestampNs
        total++
        times.addLast(timestampNs)
        while (times.size > 2 && timestampNs - times.first() > windowNs) times.removeFirst()
    }

    /**
     * Um salto é um intervalo bem maior do que o ritmo atual. Quando a câmera passa a entregar menos
     * quadros por segundo de forma regular, nada foi perdido: o ritmo mudou. Sem esta distinção, um
     * clipe inteiro a 20 fps apareceu no relatório real com 3659 saltos.
     */
    private fun noteInterval(interval: Long, expectedFps: Int) {
        if (typicalNs == 0L) typicalNs = if (expectedFps > 0) 1_000_000_000L / expectedFps else interval
        if (interval * 2 > typicalNs * 3) {
            gapCount++
            slowStreak++
            if (slowStreak >= RATE_CHANGE_STREAK) {
                gapCount -= RATE_CHANGE_STREAK
                typicalNs = interval
                slowStreak = 0
            }
        } else {
            slowStreak = 0
            typicalNs += (interval - typicalNs) / 16
        }
    }

    /** Taxa nos últimos instantes; zero se ainda não há quadros suficientes. */
    @Synchronized
    fun recentFps(): Double {
        if (times.size < 2) return 0.0
        val span = times.last() - times.first()
        // Menos de um quarto da janela ainda não é uma medida: logo depois de abrir a câmera, os primeiros quadros
        // chegam amontoados e a conta daria centenas ou milhares por segundo.
        return if (span >= windowNs / 4) (times.size - 1) * 1_000_000_000.0 / span else 0.0
    }

    /** Taxa média desde o início da medição. */
    @Synchronized
    fun averageFps(): Double {
        if (total < 2 || last <= first) return 0.0
        return (total - 1) * 1_000_000_000.0 / (last - first)
    }

    @get:Synchronized
    val frames: Int get() = total

    /** Saltos maiores do que 1,5 quadro: quadros que não chegaram. */
    @get:Synchronized
    val gaps: Int get() = gapCount

    @get:Synchronized
    val durationNs: Long get() = if (first >= 0) last - first else 0L

    @Synchronized
    fun reset() {
        times.clear()
        first = -1L
        last = -1L
        total = 0
        gapCount = 0
        typicalNs = 0L
        slowStreak = 0
        expectGap = false
    }

    private companion object {
        const val RATE_CHANGE_STREAK = 4
    }
}
