package com.fgcine.core.capabilities.probe

import android.content.Context
import com.fgcine.core.capabilities.model.TestStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.thread

/** O que a tela mostra enquanto a sonda roda. */
data class ProbeEvent(val title: String, val elapsedMs: Long, val fraction: Float?)

sealed interface StepOutcome<out T> {
    data class Done<T>(val value: T) : StepOutcome<T>
    data class Skipped(val status: TestStatus, val reason: String) : StepOutcome<Nothing>
    data class Failed(val message: String) : StepOutcome<Nothing>
}

internal class ProbeFailure(message: String) : RuntimeException(message)

internal fun Throwable.describe(): String =
    if (this is ProbeFailure) message.orEmpty() else "${javaClass.simpleName}: ${message ?: "(sem mensagem)"}"

/**
 * Executa uma chamada que pode travar dentro de biblioteca nativa em uma thread própria.
 * Se passar do tempo, a thread é abandonada e a sonda segue com os testes seguintes.
 */
internal suspend fun <T> guarded(label: String, timeoutMs: Long, block: () -> T): T {
    val result = CompletableDeferred<Result<T>>()
    thread(name = "fg-sonda-$label", isDaemon = true) {
        result.complete(runCatching(block))
    }
    val outcome = withTimeoutOrNull(timeoutMs) { result.await() }
        ?: throw ProbeFailure("$label travou por mais de ${timeoutMs / 1000} s")
    return outcome.getOrThrow()
}

/** Teste que nunca derruba a sonda: registra o início no diário, respeita o tempo e captura erros. */
internal class ProbeContext(
    val app: Context,
    val budget: ProbeBudget,
    val journal: ProbeJournal,
    val skipList: Set<String>,
    val cameraGranted: Boolean,
    val audioGranted: Boolean,
    private val onEvent: (ProbeEvent) -> Unit,
) {
    fun report(title: String, fraction: Float? = null) {
        runCatching { onEvent(ProbeEvent(title, budget.elapsedMs, fraction)) }
    }

    suspend fun <T> step(
        id: String,
        title: String,
        estimateMs: Long,
        hardTimeoutMs: Long,
        block: suspend () -> T,
    ): StepOutcome<T> {
        if (id in skipList) {
            return StepOutcome.Skipped(TestStatus.PULADO_TRAVOU, "Pulado: este teste derrubou o app na execução anterior.")
        }
        if (!budget.canAfford(estimateMs)) {
            return StepOutcome.Skipped(TestStatus.PULADO_TEMPO, "Pulado para a sonda terminar em menos de 3 minutos.")
        }
        report(title)
        runCatching { journal.begin(id) }
        val outcome: StepOutcome<T> = try {
            withTimeoutOrNull(hardTimeoutMs) { StepOutcome.Done(block()) }
                ?: StepOutcome.Failed("Tempo limite de ${hardTimeoutMs / 1000} s esgotado.")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            StepOutcome.Failed(t.describe())
        }
        runCatching { journal.end(id) }
        return outcome
    }
}
