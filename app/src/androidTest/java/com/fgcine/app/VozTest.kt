package com.fgcine.app

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.core.audio.VoiceActivity
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.PrompterEngine
import com.fgcine.feature.teleprompter.engine.ScriptParser
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign

/**
 * O teleprompter ouvindo de verdade, no tempo de verdade: um minuto de leitura (voz sintética em português, com ventilador ao
 * fundo) entra no ritmo em que o microfone entregaria. Sabe-se quando cada palavra foi dita, e assim se mede a distância
 * entre o texto e a voz. A leitura tem uma pausa, uma conversa fora do roteiro e uma frase recomeçada.
 */
@RunWith(AndroidJUnit4::class)
class VozTest {
    private class Mark(val kind: String, val word: Int, val start: Long, val end: Long)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun asset(name: String): ByteArray = instrumentation.context.assets.open("voz/$name").use { it.readBytes() }

    @Test
    fun oTextoAndaComAVoz() = runBlocking {
        val script = ScriptParser.parse(String(asset("roteiro.txt")))
        val marks = String(asset("tempos.tsv")).lines().filter { it.isNotBlank() }.map { line -> line.split('\t').let { Mark(it[0], it[1].toInt(), it[2].toLong(), it[3].toLong()) } }
        val sound = asset("leitura.ulaw").map { byte ->
            val y = (byte.toInt() and 0xFF) / 127.5 - 1
            (sign(y) * (256.0.pow(abs(y)) - 1) / 255 * 32767).toInt().toShort()
        }.toShortArray()

        val speech = VoskSpeech(instrumentation.targetContext)
        val before = SystemClock.elapsedRealtime()
        assertEquals(null, speech.prepare())
        Log.i(TAG, "modelo pronto em ${SystemClock.elapsedRealtime() - before} ms")
        val engine = PrompterEngine(script)
        val vad = VoiceActivity()
        val lock = Any()
        val path = ArrayList<Pair<Long, Int>>()
        val events = ArrayList<Pair<Long, AlignEvent>>()
        val behind = ArrayList<Long>()
        val zero = System.currentTimeMillis()
        speech.onWords = { words, final, soundMs ->
            synchronized(lock) {
                val now = System.currentTimeMillis()
                behind += now - soundMs
                engine.hear(words, final, now, soundMs)?.event?.let { events += now - zero to it }
                path += now - zero to engine.pointer
            }
        }
        speech.start(script.vocabulary)
        engine.start(zero)
        var at = 0
        var nextTick = 0L
        while (at < sound.size) {
            val clock = System.currentTimeMillis() - zero
            if (at / 16 <= clock) {
                val block = sound.copyOfRange(at, minOf(at + BLOCK, sound.size))
                vad.feed(block, block.size)
                speech.accept(block, block.size)
                at += block.size
            }
            if (clock >= nextTick) {
                nextTick = clock + 33
                synchronized(lock) {
                    engine.tick(System.currentTimeMillis(), vad.speaking, vad.silenceMs, vad.voiced)
                    path += clock to engine.pointer
                }
            }
            if (at / 16 > System.currentTimeMillis() - zero) Thread.sleep(4)
        }
        speech.stop()
        speech.release()

        fun textAt(ms: Long) = path.last { it.first <= maxOf(ms, path.first().first) }.second
        val words = marks.filter { it.kind == "palavra" }
        val pause = marks.first { it.kind == "pausa" }
        val restart = marks.first { it.kind == "recomeco" }
        val aside = marks.first { it.kind == "improviso" }
        val read = words.filter { it.end < aside.start || it.start > restart.end + 2_500 }
        val gaps = read.map { textAt((it.start + it.end) / 2) - it.word }
        val lags = read.mapNotNull { word -> path.firstOrNull { it.first > word.start - 2_000 && it.second > word.word }?.let { it.first - word.end } }.sorted()
        val near = gaps.count { abs(it) <= 1 } * 100 / gaps.size
        val afterPause = words.first { it.start >= pause.end - 50 }
        val report = "perto da voz $near% do tempo; atraso típico ${lags[lags.size / 2]} ms, nove em dez até ${lags[lags.size * 9 / 10]} ms; " +
            "na pausa, a ${textAt(pause.end - 100) - afterPause.word} palavras da próxima; recomeço notado ${events.filter { it.second == AlignEvent.RETAKE }.map { it.first - restart.end }} ms depois; " +
            "fim ${engine.pointer}/${script.size}; o reconhecedor entrega ${behind.sorted().let { it[it.size / 2] }} ms depois do som, no pior caso ${behind.max()} ms; blocos perdidos ${speech.droppedBlocks}; eventos $events"
        Log.i(TAG, report)
        println("@@VOZ $report")
        java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "voz.txt").writeText(report)
        assertTrue(report, near >= 65)
        assertTrue(report, lags[lags.size / 2] in -350..350)
        assertTrue(report, abs(textAt(pause.end - 100) - afterPause.word) <= 1)
        assertTrue(report, events.any { it.second == AlignEvent.RETAKE && it.first - restart.end in 0..3_500 })
        assertTrue(report, engine.pointer >= script.size - 1)
    }

    private companion object {
        const val TAG = "FGVoz"

        /** O mesmo tamanho dos blocos do microfone (1024 amostras a 48 kHz), já em 16 kHz. */
        const val BLOCK = 341
    }
}
