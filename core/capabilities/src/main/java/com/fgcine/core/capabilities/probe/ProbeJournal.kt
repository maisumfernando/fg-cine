package com.fgcine.core.capabilities.probe

import java.io.File

/**
 * Diário à prova de travamento. Cada teste é anotado antes de começar: se o processo morrer
 * (falha nativa em biblioteca do fabricante, por exemplo), a próxima execução sabe qual teste
 * foi o culpado, pula esse teste e ainda consegue entregar o relatório parcial.
 */
class ProbeJournal(dir: File) {
    private val journalFile = File(dir, "sonda_diario.txt")
    private val skipFile = File(dir, "sonda_pular.txt")

    val partialFile = File(dir, "sonda_parcial.json")
    val crashFile = File(dir, "sonda_erro.txt")

    /** O teste que estava em andamento quando a execução anterior morreu, se houver. */
    fun interruptedStep(): String? {
        if (!journalFile.exists()) return null
        val open = LinkedHashSet<String>()
        var finished = false
        for (line in journalFile.readLines()) {
            when {
                line.startsWith("B ") -> open += line.removePrefix("B ")
                line.startsWith("E ") -> open -= line.removePrefix("E ")
                line == "FIM" -> finished = true
            }
        }
        return if (finished) null else open.lastOrNull() ?: BETWEEN_STEPS
    }

    fun skipList(): Set<String> =
        if (skipFile.exists()) skipFile.readLines().filter { it.isNotBlank() }.toSet() else emptySet()

    fun clearSkipList() {
        skipFile.delete()
    }

    /** Começa uma execução nova. O teste interrompido antes entra na lista de testes a pular. */
    fun beginRun(): Set<String> {
        val interrupted = interruptedStep()
        if (interrupted != null && interrupted != BETWEEN_STEPS) {
            skipFile.appendText("$interrupted\n")
        }
        journalFile.writeText("")
        return skipList()
    }

    /** Marca um teste para ser pulado nas próximas execuções, sem precisar de travamento do app. */
    fun addSkip(step: String) {
        if (step.isNotBlank() && step !in skipList()) skipFile.appendText("$step\n")
    }

    fun begin(step: String) = journalFile.appendText("B $step\n")

    fun end(step: String) = journalFile.appendText("E $step\n")

    fun finishRun() {
        journalFile.appendText("FIM\n")
        partialFile.delete()
        crashFile.delete()
    }

    fun savePartial(json: String) {
        val tmp = File(partialFile.parentFile, partialFile.name + ".tmp")
        tmp.writeText(json)
        tmp.renameTo(partialFile)
    }

    companion object {
        /** A execução parou, mas nenhum teste estava em andamento: não há culpado a pular. */
        const val BETWEEN_STEPS = "(entre testes)"
    }
}
