package com.fgcine.core.capabilities.probe

/**
 * Orçamento de tempo da sonda: o critério de aceite é terminar em menos de 3 minutos,
 * então cada teste ativo pergunta se ainda cabe antes de começar.
 */
class ProbeBudget(
    private val totalMs: Long = DEFAULT_TOTAL_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val start = now()

    val elapsedMs: Long get() = now() - start
    val remainingMs: Long get() = totalMs - elapsedMs

    fun canAfford(estimateMs: Long): Boolean = remainingMs >= estimateMs

    /** Divide o tempo restante pelos pesos das câmeras que ainda faltam. */
    fun allotment(weight: Int, remainingWeight: Int): Long {
        if (remainingWeight <= 0) return remainingMs.coerceAtLeast(0)
        return (remainingMs.coerceAtLeast(0) * weight) / remainingWeight
    }

    companion object {
        const val DEFAULT_TOTAL_MS = 165_000L
    }
}
