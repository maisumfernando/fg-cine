package com.fgcine.feature.teleprompter.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A meta da seção 17.3: zero saltos errados em 10 roteiros de teste, com erros de reconhecimento,
 * improvisos, repetições e saltos. Um salto errado é o ponteiro ir para onde a pessoa não está.
 */
class AlignerSimulationTest {
    private val names = listOf(
        "01_review_celular", "02_receita", "03_financas", "04_saude", "05_viagem",
        "06_educacao", "07_produto", "08_motivacional", "09_noticias", "10_tutorial",
    )
    private val seeds = listOf(11L, 23L, 37L)

    private fun load(name: String): String = checkNotNull(javaClass.getResource("/roteiros/$name.txt")).readText()

    private class Outcome(val wrong: List<String>, val events: List<AlignState>, val finalPointer: Int, val lagChecks: Int, val lagging: Int)

    private fun run(script: Script, steps: List<ReadingSimulator.Step>, label: String): Outcome {
        val aligner = Aligner(script)
        val wrong = ArrayList<String>()
        val events = ArrayList<AlignState>()
        var previous = 0
        var lagChecks = 0
        var lagging = 0
        for (step in steps) {
            val state = aligner.hear(step.words, step.final)
            if (state.event != null) events += state
            if (state.pointer != previous) {
                val overshoot = state.pointer > step.truthPointer + TOLERANCE
                val wrongBack = state.pointer < previous && state.pointer < step.truthPointer - TOLERANCE
                // Durante um improviso o texto pode só alcançar onde a pessoa parou; passar disso é erro.
                val movedWhileImprovising = step.improvising && state.pointer > step.truthPointer
                if (overshoot || wrongBack || movedWhileImprovising) {
                    val around = script.words.subList((previous - 3).coerceAtLeast(0), (state.pointer + 2).coerceAtMost(script.size)).joinToString(" ") { it.spoken }
                    wrong += "$label: ponteiro ${state.pointer} (antes $previous), leitura em ${step.truthPointer}, ouvido ${step.words.takeLast(8)}, evento ${state.event}, ${aligner.lastReason}; roteiro: $around"
                }
            }
            if (step.final && !step.improvising) {
                lagChecks++
                if (state.pointer < step.truthPointer - LAG) lagging++
            }
            previous = state.pointer
        }
        return Outcome(wrong, events, previous, lagChecks, lagging)
    }

    private fun sentenceNear(script: Script, share: Double): Int =
        script.sentenceStarts.minBy { kotlin.math.abs(it - (script.size * share).toInt()) }

    @Test
    fun zeroWrongJumpsInTenScripts() {
        val wrong = ArrayList<String>()
        var retakes = 0
        var retakeCases = 0
        var skipsCaught = 0
        var skipCases = 0
        var lagChecks = 0
        var lagging = 0
        var runs = 0
        val shortEnds = ArrayList<String>()

        // As últimas palavras podem sair todas trocadas pelo reconhecedor, e aí nada as confirma (a tela as mostra
        // de qualquer jeito). Conta-se quantas leituras pararam antes do fim, em vez de parar o teste na primeira.
        fun checkEnd(label: String, outcome: Outcome, script: Script) {
            runs++
            if (outcome.finalPointer < script.size - 3) shortEnds += "$label terminou em ${outcome.finalPointer} de ${script.size}"
        }
        for (name in names) {
            val script = ScriptParser.parse(load(name))
            for (seed in seeds) {
                // Leitura normal, com erros do reconhecedor.
                val normal = run(script, ReadingSimulator(script, seed).read(0, script.size).steps(), "$name/normal/$seed")
                wrong += normal.wrong
                lagChecks += normal.lagChecks
                lagging += normal.lagging
                checkEnd("$name/normal/$seed", normal, script)

                // Improviso no meio: o texto espera e depois segue.
                val stop = sentenceNear(script, 0.4)
                val improv = run(script, ReadingSimulator(script, seed).read(0, stop).improvise(10).read(stop, script.size).steps(), "$name/improviso/$seed")
                wrong += improv.wrong
                checkEnd("$name/improviso/$seed", improv, script)

                // Errou e começou a frase de novo: volta e marca uma retomada.
                val start = sentenceNear(script, 0.5)
                val next = script.nextStart(script.sentenceStarts, start)
                val retake = run(script, ReadingSimulator(script, seed).read(0, minOf(start + 5, next)).read(start, script.size).steps(), "$name/retomada/$seed")
                wrong += retake.wrong
                retakeCases++
                if (retake.events.any { it.event == AlignEvent.RETAKE }) retakes++ else println("RETOMADA NÃO MARCADA $name/$seed: frase em $start")
                checkEnd("$name/retomada/$seed", retake, script)

                // Pulou um parágrafo inteiro.
                val from = script.paragraphStarts.firstOrNull { it >= script.size * 0.3 } ?: continue
                val to = script.nextStart(script.paragraphStarts, from)
                if (to - from >= 15 && to < script.size - 20) {
                    skipCases++
                    val skip = run(script, ReadingSimulator(script, seed).read(0, from).read(to, script.size).steps(), "$name/salto/$seed")
                    wrong += skip.wrong
                    checkEnd("$name/salto/$seed", skip, script)
                    if (skip.finalPointer >= script.size - 8) skipsCaught++ else println("SALTO NÃO ALCANÇADO $name/$seed: de $from para $to, terminou em ${skip.finalPointer} de ${script.size}")
                }
            }
        }
        println(
            "Simulação: ${names.size} roteiros × ${seeds.size} sementes; retomadas detectadas $retakes de $retakeCases; " +
                "saltos alcançados $skipsCaught de $skipCases; atraso no fim da frase em $lagging de $lagChecks; " +
                "terminaram antes do fim ${shortEnds.size} de $runs",
        )
        wrong.forEach { println("SALTO ERRADO $it") }
        shortEnds.forEach { println("FIM CURTO $it") }
        assertEquals("saltos errados", 0, wrong.size)
        assertTrue("retomadas detectadas $retakes de $retakeCases", retakes >= retakeCases * 0.8)
        assertEquals("saltos de parágrafo alcançados", skipCases, skipsCaught)
        assertTrue("atraso no fim da frase em $lagging de $lagChecks", lagging <= lagChecks * 0.1)
        assertTrue("terminaram antes do fim ${shortEnds.size} de $runs", shortEnds.size <= runs * 0.05)
    }

    @Test
    fun aLongScriptOf1500WordsIsReadToTheEnd() {
        // O critério de aceite da Fase 2: um roteiro de 1.500 palavras, lido com pausas, improvisos e retomadas.
        val text = (names + "11_extra").joinToString("\n\n") { load(it) }
        val script = ScriptParser.parse(text)
        assertTrue("roteiro com ${script.size} palavras", script.size >= 1_500)
        val simulator = ReadingSimulator(script, 99L)
        var position = 0
        var turn = 0
        while (position < script.size) {
            val next = minOf(script.size, script.nextStart(script.sentenceStarts, position + 60))
            simulator.read(position, next)
            when (turn++ % 3) {
                0 -> simulator.improvise(6)
                1 -> {
                    val again = script.previousStart(script.sentenceStarts, next - 1)
                    if (next - again > 6) simulator.read(again, next)
                }
            }
            position = next
        }
        val outcome = run(script, simulator.steps(), "longo")
        outcome.wrong.forEach { println("SALTO ERRADO $it") }
        assertEquals("saltos errados", 0, outcome.wrong.size)
        assertTrue("terminou em ${outcome.finalPointer} de ${script.size}", outcome.finalPointer >= script.size - 3)
    }

    @Test
    fun gettingLostIsRecoveredByTheGlobalSearch() {
        val script = ScriptParser.parse(load("03_financas"))
        var relocated = 0
        for (seed in seeds) {
            val outcome = run(
                script,
                ReadingSimulator(script, seed).read(0, 30).improvise(20).read(script.size - 60, script.size).steps(),
                "perdido/$seed",
            )
            outcome.wrong.forEach { println("SALTO ERRADO $it") }
            assertEquals(0, outcome.wrong.size)
            if (outcome.events.any { it.event == AlignEvent.RELOCATED || it.event == AlignEvent.SKIP }) relocated++
            assertTrue("perdido/$seed terminou em ${outcome.finalPointer}", outcome.finalPointer >= script.size - 8)
        }
        assertEquals(seeds.size, relocated)
    }

    @Test
    fun improvisingStopsTheTextAndShowsTheIndicator() {
        val script = ScriptParser.parse(load("06_educacao"))
        val aligner = Aligner(script)
        val steps = ReadingSimulator(script, 5L, substitution = 0.0, deletion = 0.0, insertion = 0.0, garbledLast = 0.0)
            .read(0, 20).improvise(12).steps()
        var sawOffScript = false
        var pointerBefore = -1
        for (step in steps) {
            val state = aligner.hear(step.words, step.final)
            if (!step.improvising) pointerBefore = state.pointer
            if (state.status == AlignStatus.OFF_SCRIPT || state.status == AlignStatus.LOST) sawOffScript = true
        }
        assertTrue(sawOffScript)
        assertTrue("o texto andou durante o improviso", aligner.pointer - pointerBefore <= 2)
    }

    private companion object {
        const val TOLERANCE = 3
        const val LAG = 4
    }
}
