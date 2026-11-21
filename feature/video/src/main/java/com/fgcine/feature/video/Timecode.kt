package com.fgcine.feature.video

import java.util.Locale

/** Tempo de gravação como nas câmeras de cinema: horas, minutos, segundos e quadros. */
object Timecode {
    fun format(elapsedNs: Long, fps: Int): String {
        val safe = elapsedNs.coerceAtLeast(0)
        val totalSeconds = safe / 1_000_000_000
        val frames = if (fps > 0) (safe % 1_000_000_000) * fps / 1_000_000_000 else 0
        return "%02d:%02d:%02d:%02d".format(Locale.ROOT, totalSeconds / 3_600, totalSeconds / 60 % 60, totalSeconds % 60, frames)
    }
}
