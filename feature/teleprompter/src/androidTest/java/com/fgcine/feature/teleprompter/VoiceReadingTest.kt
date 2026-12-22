package com.fgcine.feature.teleprompter

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.PrompterEngine
import com.fgcine.feature.teleprompter.engine.ScriptParser
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * A aceitação da Fase 2 com voz de verdade (sintética): uma leitura gravada do roteiro longo passa pelo
 * reconhecedor Vosk e pelo motor do teleprompter. Confere se chega ao fim, para na pausa, volta do
 * lugar certo, percebe a frase recomeçada e espera durante o improviso.
 *
 * Os arquivos ficam fora do APK (são grandes): `/data/local/tmp/fgcine_voz/` com `roteiro.json`,
 * `leitura.pcm` (16 kHz, mono, 16 bits) e `marcas.json`. Sem eles, o teste é pulado.
 */
@RunWith(AndroidJUnit4::class)
class VoiceReadingTest {
    private class Heard(val atMs: Long, val words: List<String>, val final: Boolean)

    @Test
    fun aSyntheticReadingOfTheLongScriptIsFollowedToTheEnd() = runBlocking {
        val folder = File("/data/local/tmp/fgcine_voz")
        val pcmFile = File(folder, "leitura.pcm")
        assumeTrue("faltam os arquivos da leitura em ${folder.path}", pcmFile.canRead())
        val json = Json { ignoreUnknownKeys = true }
        val text = json.parseToJsonElement(File(folder, "roteiro.json").readText()).jsonObject["text"]!!.jsonPrimitive.content
        val marks = json.parseToJsonElement(File(folder, "marcas.json").readText()).jsonObject.mapValues { it.value.jsonPrimitive.int.toLong() }
        val script = ScriptParser.parse(text)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val speech = VoskSpeech(context)
        assertEquals(null, speech.prepare())
        val heard = java.util.Collections.synchronizedList(ArrayList<Heard>())
        val fedMs = AtomicLong(0)
        speech.onWords = { words, final, _ -> heard += Heard(fedMs.get(), words, final) }
        speech.start(script.vocabulary)

        val bytes = pcmFile.readBytes()
        val samples = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        val block = 1_600
        val started = System.currentTimeMillis()
        var at = 0
        while (at < samples.size) {
            val n = minOf(block, samples.size - at)
            // Mais rápido que o tempo real, mas sem nunca encher a fila: nada do som é descartado.
            while (speech.pendingBlocks > 6) Thread.sleep(2)
            speech.accept(samples.copyOfRange(at, at + n), n)
            at += n
            fedMs.set(at * 1000L / 16_000)
        }
        while (speech.pendingBlocks > 0) Thread.sleep(10)
        Thread.sleep(800)
        speech.stop()
        speech.release()
        val elapsed = System.currentTimeMillis() - started

        // O que o reconhecedor entregou, para repetir no computador sem o celular (teste de unidade).
        File(context.filesDir, "voz_ouvido.tsv").printWriter().use { out ->
            synchronized(heard) { heard.forEach { out.println("${it.atMs}	${if (it.final) 1 else 0}	${it.words.joinToString(" ")}") } }
        }
        val engine = PrompterEngine(script)
        engine.start(0)
        val timeline = ArrayList<Pair<Long, Int>>()
        val events = ArrayList<Pair<Long, AlignEvent>>()
        synchronized(heard) {
            for (h in heard) {
                val state = engine.hear(h.words, h.final, h.atMs)
                timeline += h.atMs to engine.pointer
                state?.event?.let { events += h.atMs to it }
            }
        }
        fun pointerAt(ms: Long) = timeline.lastOrNull { it.first <= ms }?.second ?: 0

        val pauseStart = marks.getValue("pausa_inicio")
        val pauseEnd = marks.getValue("pausa_fim")
        val retakeFrom = marks.getValue("retomada_inicio")
        val retakeTo = marks.getValue("retomada")
        val improvFrom = marks.getValue("improviso")
        val improvTo = marks.getValue("volta")
        val beforePause = pointerAt(pauseStart + LAG_MS)
        val duringPause = pointerAt(pauseEnd)
        val afterPause = pointerAt(pauseEnd + 4_000)
        val resumedAt = timeline.firstOrNull { it.first > pauseEnd && it.second > duringPause }?.first
        val skips = events.count { it.second == AlignEvent.SKIP }
        val relocations = events.count { it.second == AlignEvent.RELOCATED }
        val retakes = events.filter { it.second == AlignEvent.RETAKE }
        val retakeSeen = retakes.any { it.first in retakeFrom..(retakeTo + 5_000) }
        val improvAdvance = pointerAt(improvTo + LAG_MS) - pointerAt(improvFrom)

        val report = """
            palavras do roteiro: ${script.size}
            ponteiro final: ${engine.pointer} (${engine.pointer * 100 / script.size}%)
            resultados do reconhecedor: ${heard.size}, leitura de ${pcmFile.length() / 32_000} s processada em ${elapsed / 1000} s
            pausa: antes $beforePause, no fim da pausa $duringPause, 4 s depois $afterPause; voltou a andar ${resumedAt?.let { "${it - pauseEnd} ms" } ?: "nunca"} depois da fala recomeçar
            retomadas: ${retakes.map { it.first / 1000 }} s; esperada entre ${retakeFrom / 1000} e ${retakeTo / 1000} s -> ${if (retakeSeen) "percebida" else "NÃO percebida"}
            improviso: o ponteiro andou $improvAdvance palavras durante o improviso
            saltos para frente: $skips, relocalizações: $relocations
            eventos: ${events.joinToString { "${it.first / 1000}s ${it.second}" }}
        """.trimIndent()
        report.lines().forEach { Log.i(TAG, it) }
        File(context.filesDir, "voz_relatorio.txt").writeText(report)

        assertTrue("não chegou ao fim:\n$report", engine.pointer >= script.size * 95 / 100)
        assertTrue("andou durante a pausa:\n$report", duringPause - beforePause <= 3)
        assertTrue("não voltou a andar depois da pausa:\n$report", afterPause > duringPause && afterPause - duringPause <= 25)
        assertTrue("saltou para frente sem motivo:\n$report", skips <= 1)
        assertTrue("o improviso empurrou o texto:\n$report", improvAdvance <= 6)
        assertTrue("a frase recomeçada não foi percebida:\n$report", retakeSeen)
    }

    private companion object {
        const val TAG = "FGCineVoz"
        /** O reconhecedor entrega a palavra um pouco depois de ouvi-la. */
        const val LAG_MS = 1_200L
    }
}
