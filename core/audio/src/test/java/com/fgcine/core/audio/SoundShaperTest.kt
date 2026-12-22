package com.fgcine.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SoundShaperTest {
    private fun tone(hz: Double, level: Double, frames: Int = 48_000) = ShortArray(frames * 2) { i -> (sin(2 * PI * hz * (i / 2) / 48_000) * level).toInt().toShort() }

    /** O maior valor na segunda metade, depois de o filtro assentar. */
    private fun peak(samples: ShortArray) = samples.drop(samples.size / 2).maxOf { abs(it.toInt()) }.toDouble()

    @Test
    fun withoutGainAndFilterNothingIsTouched() {
        val before = tone(440.0, 9_000.0)
        val after = before.copyOf()
        SoundShaper(48_000, 2).apply(after, after.size)
        assertTrue(before.contentEquals(after))
    }

    @Test
    fun theGainDoublesTheSoundAtSixDecibels() {
        val samples = tone(440.0, 5_000.0)
        SoundShaper(48_000, 2).apply { gainDb = 6 }.apply(samples, samples.size)
        assertEquals(9_976.0, peak(samples), 60.0)
    }

    @Test
    fun aLoudSoundIsBentInsteadOfCut() {
        val samples = tone(440.0, 30_000.0)
        SoundShaper(48_000, 2).apply { gainDb = 12 }.apply(samples, samples.size)
        assertTrue(peak(samples) in 28_000.0..32_760.0)
        // Cortado, tudo que passa do limite viraria o mesmo valor. Dobrado, o desenho da onda continua lá em cima.
        assertTrue(samples.filter { it > 28_000 }.toSet().size > 40)
    }

    @Test
    fun theWindGoesAndTheVoiceStays() {
        val wind = tone(30.0, 8_000.0)
        SoundShaper(48_000, 2).apply { windCut = true }.apply(wind, wind.size)
        assertTrue("vento ${peak(wind)}", peak(wind) < 1_200)
        val voice = tone(300.0, 8_000.0)
        SoundShaper(48_000, 2).apply { windCut = true }.apply(voice, voice.size)
        assertTrue("voz ${peak(voice)}", peak(voice) > 7_600)
    }
}
