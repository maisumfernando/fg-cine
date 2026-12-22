package com.fgcine.feature.teleprompter.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** O texto anda com a voz, não com o reconhecedor: ele só confirma o lugar. */
class SpeechPaceTest {
    private val script = ScriptParser.parse(
        "O celular novo grava vídeos muito bonitos durante o dia inteiro. A bateria aguenta uma viagem longa sem precisar de tomada. Depois eu mostro como ficou.",
    )
    private val engine = PrompterEngine(script).apply { expectPace(150f) }
    private var now = 0L

    private fun voice(ms: Int) = pass(ms, voiced = true)
    private fun silence(ms: Int) = pass(ms, voiced = false)

    private var quiet = 0

    private fun pass(ms: Int, voiced: Boolean) {
        repeat(ms / 20) {
            now += 20
            quiet = if (voiced) 0 else quiet + 20
            engine.tick(now, speaking = quiet < 240, silenceMs = if (quiet < 240) 0 else quiet, voiced = voiced)
        }
    }

    private fun hear(words: String) = engine.hear(words.split(' '), false, now)

    @Test
    fun theTextStartsWithTheVoiceWithoutWaitingForTheRecognizer() {
        engine.start(now)
        silence(1_000)
        assertEquals(0, engine.pointer)
        voice(500)
        assertTrue("ainda em ${engine.position}", engine.pointer >= 1)
        assertTrue("disparou para ${engine.position}", engine.pointer <= 3)
    }

    @Test
    fun theTextStopsWithTheVoice() {
        engine.start(now)
        voice(1_200)
        hear("celular novo")
        voice(300)
        val stopped = engine.position
        silence(400)
        assertEquals(stopped, engine.position, 0.001f)
    }

    @Test
    fun aRealPauseWaitsAtTheNextWordToRead() {
        engine.start(now)
        voice(1_200)
        hear("celular novo grava")
        voice(500)
        assertTrue(engine.pointer > 4)
        silence(900)
        assertEquals("vídeos", script.words[engine.pointer].spoken)
    }

    @Test
    fun soundThatIsNotTheScriptDoesNotDragTheTextAway() {
        engine.start(now)
        voice(1_200)
        hear("celular novo grava")
        // Dez segundos de conversa que o reconhecedor não acha no roteiro.
        voice(10_000)
        assertTrue("foi parar em ${engine.position}", engine.pointer <= 4 + 5)
    }

    @Test
    fun theTextDoesNotEnterTheNextSentenceAlone() {
        engine.start(now)
        voice(1_500)
        hear("celular novo grava vídeos muito bonitos durante")
        voice(3_000)
        assertTrue("entrou na frase seguinte: ${engine.position}", engine.pointer <= script.sentenceStarts[1])
    }

    @Test
    fun startingTheSentenceOverIsNoticedInTwoWords() {
        engine.start(now)
        voice(1_500)
        hear("celular novo grava vídeos")
        voice(1_200)
        hear("celular novo grava vídeos muito bonitos durante")
        silence(600)
        voice(700)
        val state = hear("celular novo grava vídeos muito bonitos durante celular novo")
        assertEquals(AlignEvent.RETAKE, state?.event)
        assertEquals("grava", script.words[engine.pointer].spoken)
    }

    @Test
    fun aSlowPhoneDoesNotPushTheTextBackOrAhead() {
        engine.start(now)
        voice(1_600)
        val heardAt = now
        voice(400)
        // O resultado chega 400 ms depois do som que o trouxe.
        engine.hear("celular novo grava".split(' '), false, now, heardAt)
        val soon = engine.position
        assertTrue("em $soon", soon in 4f..7.5f)
    }
}
