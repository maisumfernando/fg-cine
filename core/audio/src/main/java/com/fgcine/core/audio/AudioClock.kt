package com.fgcine.core.audio

/**
 * Tempo de cada bloco de áudio no mesmo relógio dos quadros da câmera. É o que mantém a sincronia
 * depois de meia hora: o tempo vem do microfone, não de uma conta de quantos blocos já passaram.
 */
class AudioClock(private val sampleRate: Int) {
    private var lastPtsUs = Long.MIN_VALUE

    /** @return o tempo do primeiro frame do bloco, sempre crescente. */
    fun ptsUs(
        timestampNs: Long?,
        timestampFrame: Long?,
        framesBeforeBlock: Long,
        framesInBlock: Int,
        nowNs: Long,
    ): Long {
        val blockUs = framesInBlock * 1_000_000L / sampleRate
        val measured = if (timestampNs != null && timestampFrame != null) {
            (timestampNs + (framesBeforeBlock - timestampFrame) * 1_000_000_000L / sampleRate) / 1_000
        } else {
            // Sem carimbo do sistema: o bloco terminou de chegar agora.
            nowNs / 1_000 - blockUs
        }
        val next = if (lastPtsUs == Long.MIN_VALUE) measured else maxOf(measured, lastPtsUs + 1)
        lastPtsUs = next
        return next
    }
}
