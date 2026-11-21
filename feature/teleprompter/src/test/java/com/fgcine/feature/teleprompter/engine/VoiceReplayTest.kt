package com.fgcine.feature.teleprompter.engine

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Repete no computador o que o reconhecedor Vosk ouviu de uma leitura sintética (voz Maria, pt-BR) do
 * roteiro longo, gravada no emulador pelo VoiceReadingTest. A leitura tem uma pausa de 4 s, uma frase
 * recomeçada e um improviso, em tempos guardados em `voz/marcas.json`.
 */
class VoiceReplayTest {
    private class Heard(val atMs: Long, val final: Boolean, val words: List<String>)

    private fun resource(name: String) = checkNotNull(javaClass.classLoader?.getResource(name)) { name }.readText()

    private val script = ScriptParser.parse(resource("voz/roteiro_longo.txt"))
    private val heard = resource("voz/leitura_sintetica.tsv").lineSequence().filter { it.isNotBlank() }.map { line ->
        val (at, final, words) = line.split('\t', limit = 3)
        Heard(at.toLong(), final == "1", words.split(' ').filter { it.isNotBlank() })
    }.toList()
    private val marks = Regex("\"(\\w+)\":\\s*(\\d+)").findAll(resource("voz/marcas.json")).associate { it.groupValues[1] to it.groupValues[2].toLong() }

    @Test
    fun theSyntheticReadingIsFollowedWithOnlyTheRealRetake() {
        val aligner = Aligner(script)
        val timeline = ArrayList<Pair<Long, Int>>()
        val retakes = ArrayList<String>()
        var skips = 0
        val candidates = HashMap<Long, String>()
        for (h in heard) {
            val before = aligner.pointer
            val state = aligner.hear(h.words, h.final)
            timeline += h.atMs to state.pointer
            candidates[h.atMs] = aligner.lastCandidate
            if (state.event == AlignEvent.SKIP) skips++
            if (state.event == AlignEvent.RETAKE) {
                val near = script.words.subList((state.pointer - 6).coerceAtLeast(0), (before + 2).coerceAtMost(script.size)).joinToString(" ") { it.spoken }
                retakes += "${h.atMs / 1000}s ${if (h.final) "final" else "parcial"} de $before para ${state.pointer}: ouviu \"${h.words.joinToString(" ")}\" | roteiro \"$near\" | ${aligner.lastReason}"
            }
        }
        fun pointerAt(ms: Long) = timeline.lastOrNull { it.first <= ms }?.second ?: 0
        val realFrom = marks.getValue("retomada_inicio")
        val realTo = marks.getValue("retomada") + 5_000
        val real = retakes.count { it.substringBefore('s').toLong() * 1000 in realFrom..realTo }
        val pauseEnd = marks.getValue("pausa_fim")
        val report = buildString {
            appendLine("ponteiro final ${aligner.pointer}/${script.size}, saltos $skips, retomadas ${retakes.size} (reais $real)")
            appendLine("pausa: fim ${pointerAt(pauseEnd)}, +2 s ${pointerAt(pauseEnd + 2_000)}, +4 s ${pointerAt(pauseEnd + 4_000)}, +8 s ${pointerAt(pauseEnd + 8_000)}")
            heard.filter { it.atMs in (pauseEnd - 3_000)..(pauseEnd + 8_000) }.forEach { appendLine("  ${it.atMs} ${if (it.final) "F" else "p"} ${it.words.joinToString(" ")} -> ${pointerAt(it.atMs)} | ${candidates[it.atMs]}") }
            retakes.forEach { appendLine(it) }
        }
        println(report)
        assertTrue(report, aligner.pointer >= script.size * 95 / 100)
        assertTrue(report, skips == 0)
        assertTrue(report, real >= 1)
        assertTrue(report, retakes.size - real <= 1)
        // Na pausa o texto para; quando a fala volta, ele volta a andar (o reconhecedor leva perto de 2 s).
        assertTrue(report, pointerAt(pauseEnd) - pointerAt(marks.getValue("pausa_inicio") + 1_200) <= 3)
        assertTrue(report, pointerAt(pauseEnd + 4_000) > pointerAt(pauseEnd))
        // Durante o improviso o texto espera.
        assertTrue(report, pointerAt(marks.getValue("volta") + 1_200) - pointerAt(marks.getValue("improviso")) <= 6)
    }
}
