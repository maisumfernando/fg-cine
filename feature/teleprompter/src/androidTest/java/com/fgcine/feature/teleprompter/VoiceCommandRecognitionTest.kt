package com.fgcine.feature.teleprompter

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import com.fgcine.feature.video.VoiceCommand
import com.fgcine.feature.video.VoiceCommands
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Os comandos de voz com voz de verdade (sintética, pt-BR): cada frase dita sozinha vira o comando certo,
 * e a mesma frase no meio de outra fala ("amanhã eu vou gravar vídeo na praia") não dispara nada.
 *
 * Arquivos fora do APK: `/data/local/tmp/fgcine_voz/comandos.pcm` (16 kHz, mono, 16 bits) e
 * `comandos.json` (início, fim e comando esperado de cada frase). Sem eles, o teste é pulado.
 */
@RunWith(AndroidJUnit4::class)
class VoiceCommandRecognitionTest {
    private class Heard(val atMs: Long, val words: List<String>, val command: VoiceCommand?)
    private class Mark(val startMs: Long, val endMs: Long, val expected: VoiceCommand?)

    @Test
    fun spokenCommandsAreUnderstoodAndAPhraseInsideASentenceIsNot() = runBlocking {
        val folder = File("/data/local/tmp/fgcine_voz")
        val pcmFile = File(folder, "comandos.pcm")
        assumeTrue("faltam os arquivos dos comandos em ${folder.path}", pcmFile.canRead())
        val marks = Json.parseToJsonElement(File(folder, "comandos.json").readText()).jsonArray.map { item ->
            val o = item.jsonObject
            val expected = o["esperado"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.let { VoiceCommand.valueOf(it) }
            Mark(o["inicio_ms"]!!.jsonPrimitive.long, o["fim_ms"]!!.jsonPrimitive.long, expected)
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val speech = VoskSpeech(context)
        assertEquals(null, speech.prepare())
        val heard = java.util.Collections.synchronizedList(ArrayList<Heard>())
        val fedMs = AtomicLong(0)
        speech.onWords = { words, final, _ -> if (final) heard += Heard(fedMs.get(), words, VoiceCommands.match(words)) }
        speech.start(VoiceCommands.grammar)

        val bytes = pcmFile.readBytes()
        val samples = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        val block = 1_600
        var at = 0
        while (at < samples.size) {
            val n = minOf(block, samples.size - at)
            while (speech.pendingBlocks > 2) Thread.sleep(2)
            speech.accept(samples.copyOfRange(at, at + n), n)
            at += n
            fedMs.set(at * 1000L / 16_000)
        }
        while (speech.pendingBlocks > 0) Thread.sleep(10)
        Thread.sleep(800)
        speech.stop()
        speech.release()

        val log = synchronized(heard) { heard.joinToString("\n") { "${it.atMs} ms: ${it.words.joinToString(" ")} -> ${it.command}" } }
        Log.i("FGVozComandos", log)
        val commands = synchronized(heard) { heard.filter { it.command != null } }
        for (mark in marks) {
            val window = mark.startMs..(mark.endMs + LATE_MS)
            val inside = commands.filter { it.atMs in window }
            if (mark.expected == null) {
                assertTrue("disparou no meio da frase (${mark.startMs} ms):\n$log", inside.isEmpty())
            } else {
                assertTrue("não entendeu ${mark.expected} (${mark.startMs} ms):\n$log", inside.any { it.command == mark.expected })
                assertTrue("entendeu errado em ${mark.startMs} ms:\n$log", inside.all { it.command == mark.expected })
            }
        }
        assertEquals("comandos a mais:\n$log", marks.count { it.expected != null }, commands.size)
    }

    private companion object {
        /** O reconhecedor fecha a frase depois da pausa, e a alimentação vai um pouco à frente do som. */
        const val LATE_MS = 1_700L
    }
}
