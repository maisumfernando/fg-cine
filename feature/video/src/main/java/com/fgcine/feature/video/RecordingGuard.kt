package com.fgcine.feature.video

/**
 * Decide se a TV fica sem imagem para a gravação não perder quadros.
 *
 * Quadro que falta nem sempre é culpa da TV: com o celular quente, a própria câmera entrega menos. Parar a imagem nesses
 * casos deixaria quem se enquadra pela TV no escuro, bem numa gravação longa, sem ganhar nada em troca.
 */
class RecordingGuard {
    enum class Order { NONE, HOLD, RESUME }

    private var holding = false
    private var heldAt = 0L
    private var clearedUntil = 0L

    /**
     * Chamado a cada segundo, com a TV conectada.
     * @param low o arquivo está recebendo menos quadros do que devia.
     * @param sensorLow a câmera já está entregando menos quadros do que se pediu a ela.
     * @param direct a imagem vai da câmera direto para o codificador. Aí a lentidão de um atrasa a outra, e a medida da câmera
     * não inocenta ninguém.
     * @param sending a imagem está saindo para a TV.
     */
    fun step(nowMs: Long, recording: Boolean, low: Boolean, sensorLow: Boolean, direct: Boolean, sending: Boolean): Order {
        if (!recording) {
            if (!holding) return Order.NONE
            holding = false
            return Order.RESUME
        }
        if (holding) {
            // Sem a TV a taxa não voltou: a culpa era de outra coisa, e por um bom tempo ela não é mais suspeita.
            if (!low || nowMs - heldAt <= VERDICT_MS) return Order.NONE
            holding = false
            clearedUntil = nowMs + CLEARED_MS
            return Order.RESUME
        }
        if (!sending || !low || nowMs < clearedUntil || sensorLow && !direct) return Order.NONE
        holding = true
        heldAt = nowMs
        return Order.HOLD
    }

    private companion object {
        const val VERDICT_MS = 5_000L
        const val CLEARED_MS = 10 * 60_000L
    }
}
