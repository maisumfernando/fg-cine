package com.fgcine.feature.teleprompter.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrompterEngineTest {
    private val script = ScriptParser.parse(
        "# Começo\nPrimeira frase do roteiro de teste. Segunda frase bem curta.\n\nOutro parágrafo com mais palavras aqui.\n[CORTE]\n# Fim\nÚltima parte do texto.",
    )

    @Test
    fun speedModeAdvancesByWordsPerMinute() {
        val engine = PrompterEngine(script).apply {
            mode = ScrollMode.VELOCIDADE
            wordsPerMinute = 120f
        }
        engine.start(0)
        var t = 0L
        repeat(100) {
            t += 50
            engine.tick(t, speaking = false, silenceMs = 0)
        }
        // 5 segundos a 120 palavras por minuto: 10 palavras.
        assertEquals(10f, engine.position, 0.3f)
        assertEquals(PrompterStatus.ROLANDO, engine.status)
    }

    @Test
    fun voiceModeFollowsTheWordsAndStopsWhenTheVoiceStops() {
        val engine = PrompterEngine(script)
        engine.start(0)
        engine.hear(listOf("primeira", "frase", "do"), false, 100)
        assertEquals(3, engine.pointer)
        var t = 100L
        repeat(40) {
            t += 50
            engine.tick(t, speaking = false, silenceMs = 1_000)
        }
        // No modo Voz, sem fala, o texto não anda sozinho.
        assertEquals(3, engine.pointer)
    }

    @Test
    fun rhythmModeDriftsAtMostThreeWordsDuringABreath() {
        val engine = PrompterEngine(script).apply { mode = ScrollMode.VOZ_RITMO }
        engine.start(0)
        engine.hear(listOf("primeira", "frase", "do"), false, 100)
        var t = 100L
        repeat(200) {
            t += 50
            engine.tick(t, speaking = false, silenceMs = 800)
        }
        assertTrue("andou ${engine.position}", engine.position <= 3f + 3f + 0.01f)
        assertTrue("não andou nada", engine.position > 3f)
    }

    @Test
    fun navigationMovesBySentenceParagraphBlockAndSection() {
        val engine = PrompterEngine(script)
        engine.nextSentence()
        assertEquals(script.sentenceStarts[1], engine.pointer)
        engine.nextParagraph()
        assertEquals(script.paragraphStarts[1], engine.pointer)
        engine.goToSection(1)
        assertEquals(script.sections[1].firstWord, engine.pointer)
        engine.restartBlock()
        assertEquals(script.blockStarts.last(), engine.pointer)
        engine.jumpTo(0)
        engine.step(2)
        assertEquals(script.sentenceStarts[2], engine.pointer)
    }

    @Test
    fun manualModeDoesNotListen() {
        val engine = PrompterEngine(script).apply { mode = ScrollMode.MANUAL }
        engine.start(0)
        assertEquals(null, engine.hear(listOf("primeira", "frase"), false, 10))
        assertEquals(0, engine.pointer)
    }

    @Test
    fun statsCountWordsAndPace() {
        val engine = PrompterEngine(script).apply { mode = ScrollMode.VELOCIDADE; wordsPerMinute = 120f }
        engine.start(0)
        var t = 0L
        repeat(200) {
            t += 50
            engine.tick(t, speaking = true, silenceMs = 0)
        }
        val stats = engine.stats(t)
        assertTrue(stats.wordsRead >= 19)
        assertEquals(120, stats.wordsPerMinute, 10)
    }

    private fun assertEquals(expected: Int, actual: Int, delta: Int) = assertTrue("$actual longe de $expected", kotlin.math.abs(expected - actual) <= delta)
}
