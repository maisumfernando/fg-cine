package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandTest {
    @Test
    fun aPhraseSaidAloneIsACommand() {
        assertEquals(VoiceCommand.GRAVAR, VoiceCommands.match(listOf("gravar", "vídeo")))
        assertEquals(VoiceCommand.GRAVAR, VoiceCommands.match(listOf("gravar", "video")))
        assertEquals(VoiceCommand.PARAR, VoiceCommands.match(listOf("parar", "gravação")))
        assertEquals(VoiceCommand.FOTO, VoiceCommands.match(listOf("tira", "uma", "foto")))
        assertEquals(VoiceCommand.APAGAR_TELA, VoiceCommands.match(listOf("desliga", "a", "tela")))
        assertEquals(VoiceCommand.ACENDER_TELA, VoiceCommands.match(listOf("liga", "a", "tela")))
        assertEquals(VoiceCommand.VIRAR, VoiceCommands.match(listOf("vira", "a", "câmera")))
    }

    @Test
    fun aPhraseInsideOtherSpeechIsIgnored() {
        assertNull(VoiceCommands.match(listOf("[unk]", "gravar", "vídeo")))
        assertNull(VoiceCommands.match(listOf("parar", "gravação", "[unk]")))
        assertNull(VoiceCommands.match(listOf("gravar")))
        assertNull(VoiceCommands.match(listOf("vídeo", "gravar")))
        assertNull(VoiceCommands.match(emptyList()))
        assertNull(VoiceCommands.match(listOf("[unk]")))
    }

    @Test
    fun turningTheScreenOnIsNotConfusedWithTurningItOff() {
        assertEquals(VoiceCommand.APAGAR_TELA, VoiceCommands.match(listOf("desligar", "a", "tela")))
        assertEquals(VoiceCommand.ACENDER_TELA, VoiceCommands.match(listOf("ligar", "a", "tela")))
    }

    @Test
    fun everyPhraseHasAtLeastTwoWordsAndBelongsToOneCommand() {
        VoiceCommand.entries.flatMap { it.phrases }.forEach { phrase ->
            assertTrue(phrase, phrase.trim().split(' ').size >= 2)
        }
        val normalized = VoiceCommand.entries.flatMap { it.phrases }.map { VoiceCommands.normalize(it) }
        assertEquals("frase repetida em dois comandos", normalized.size, normalized.toSet().size)
    }
}
