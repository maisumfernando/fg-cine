package com.fgcine.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SpeechAudioTest {
    private fun stereoTone(hz: Double, seconds: Double, amplitude: Double = 0.5): ShortArray {
        val n = (48_000 * seconds).toInt()
        return ShortArray(n * 2) { i -> (sin(2 * PI * hz * (i / 2) / 48_000.0) * amplitude * 32767).toInt().toShort() }
    }

    private fun rms(samples: ShortArray, count: Int, skip: Int = 100): Double {
        var sum = 0.0
        for (i in skip until count) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / (count - skip)) / 32768.0
    }

    @Test
    fun voiceFrequenciesPassAndHighFrequenciesAreRemoved() {
        val down = SpeechDownsampler()
        val out = ShortArray(20_000)
        val voice = down.process(stereoTone(1_000.0, 1.0), stereoTone(1_000.0, 1.0).size, out)
        assertTrue("amostras: $voice", voice in 15_998..16_002)
        assertTrue("1 kHz deveria passar", rms(out, voice) > 0.3)

        val high = SpeechDownsampler()
        val hiss = stereoTone(14_000.0, 1.0)
        val n = high.process(hiss, hiss.size, out)
        assertTrue("14 kHz deveria ser cortado", rms(out, n) < 0.05)
    }

    @Test
    fun theVoiceDetectorFollowsSpeechAndStopsWithin300Ms() {
        val vad = VoiceActivity()
        val random = Random(1)
        fun noise(ms: Int, amp: Double) = ShortArray(16 * ms) { (random.nextDouble(-amp, amp) * 32767).toInt().toShort() }
        fun voice(ms: Int) = ShortArray(16 * ms) { i -> (sin(2 * PI * 220 * i / 16_000.0) * 0.3 * 32767).toInt().toShort() }

        // Ambiente com um pouco de ruído: aprende o piso e não confunde com fala.
        noise(1_000, 0.003).let { vad.feed(it, it.size) }
        assertFalse(vad.speaking)
        voice(400).let { vad.feed(it, it.size) }
        assertTrue(vad.speaking)
        // Parou de falar: em até 300 ms o detector solta.
        var stoppedAt = -1
        for (step in 1..30) {
            noise(20, 0.003).let { vad.feed(it, it.size) }
            if (!vad.speaking) {
                stoppedAt = step * 20
                break
            }
        }
        assertTrue("parou em $stoppedAt ms", stoppedAt in 1..300)
    }

    @Test
    fun aFanThatTurnsOnIsNotSpeech() {
        val vad = VoiceActivity()
        val random = Random(2)
        var bass = 0.0
        /** Ventilador: quase só graves, com um pouco de chiado. */
        fun fan(ms: Int, voice: Double = 0.0) = ShortArray(16 * ms) { i ->
            bass = 0.94 * bass + 0.06 * random.nextDouble(-1.0, 1.0)
            val spoken = voice * sin(2 * PI * 500 * i / 16_000.0) * (0.6 + 0.4 * sin(2 * PI * 4 * i / 16_000.0))
            ((bass * 0.25 + random.nextDouble(-0.004, 0.004) + spoken) * 32767).toInt().toShort()
        }
        fan(4_000).let { vad.feed(it, it.size) }
        assertFalse("o ventilador passou por voz", vad.speaking)
        fan(600, voice = 0.2).let { vad.feed(it, it.size) }
        assertTrue("não ouviu a voz por cima do ventilador", vad.voiced)
        // Quem para de falar é notado em menos de dois décimos de segundo, mesmo com o ventilador ligado.
        fan(180).let { vad.feed(it, it.size) }
        assertFalse(vad.voiced)
    }

    @Test
    fun theFilterIsNormalized() {
        assertEquals(1.0, SpeechDownsampler.lowPass(31, 0.15f).sum().toDouble(), 1e-4)
        assertTrue(abs(SpeechDownsampler.lowPass(31, 0.15f)[15]) > 0.1f)
    }
}
