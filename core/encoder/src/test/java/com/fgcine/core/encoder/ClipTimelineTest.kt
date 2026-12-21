package com.fgcine.core.encoder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipTimelineTest {
    private val frame = 33_333L

    @Test
    fun theFirstFrameIsZeroAndEarlierSoundStaysOut() {
        val timeline = ClipTimeline(30)
        assertEquals(ClipTimeline.DROP, timeline.audio(1_000_000))
        assertEquals(0, timeline.video(2_000_000))
        assertEquals(ClipTimeline.DROP, timeline.audio(1_999_000))
        assertEquals(10_000, timeline.audio(2_010_000))
    }

    @Test
    fun aPauseLeavesNoHoleInTheImageNorInTheSound() {
        val timeline = ClipTimeline(30)
        for (i in 0..9L) timeline.video(i * frame)
        timeline.pause()
        // Dois quadros já estavam a caminho: entram colados.
        assertEquals(10 * frame, timeline.video(10 * frame))
        assertEquals(11 * frame, timeline.video(11 * frame))
        assertTrue(timeline.waiting)
        // O som durante a pausa espera até se saber quando a imagem volta.
        assertEquals(ClipTimeline.HOLD, timeline.audio(5_000_000))
        assertEquals(12 * frame, timeline.video(8_000_000))
        assertFalse(timeline.waiting)
        assertEquals(ClipTimeline.DROP, timeline.audio(5_000_000))
        assertEquals(12 * frame, timeline.audio(8_000_000))
        assertEquals(12 * frame + 500_000, timeline.audio(8_500_000))
        // O som de antes da pausa continua no lugar.
        assertEquals(5 * frame, timeline.audio(5 * frame))
        assertEquals(12 * frame, timeline.durationUs)
    }

    @Test
    fun aPauseTooShortToOpenAHoleIsForgotten() {
        val timeline = ClipTimeline(30)
        for (i in 0..5L) timeline.video(i * frame)
        timeline.pause()
        timeline.resume()
        for (i in 6..14L) assertEquals(i * frame, timeline.video(i * frame))
        assertFalse(timeline.waiting)
        assertEquals(20 * frame, timeline.audio(20 * frame))
        assertEquals(0L, timeline.pausedUs)
    }

    @Test
    fun severalPausesAddUp() {
        val timeline = ClipTimeline(60)
        timeline.video(0)
        repeat(3) { n ->
            timeline.pause()
            assertEquals((n + 1) * 16_666L, timeline.video((n + 1) * 10_000_000L))
        }
        assertEquals(30_000_000L - 3 * 16_666L, timeline.pausedUs)
    }

    @Test
    fun aSlowCameraDoesNotHideThePause() {
        // A câmera devia fazer 30 e está fazendo 5: cada quadro já chega longe do anterior.
        val slow = 200_000L
        val timeline = ClipTimeline(30)
        for (i in 0..19L) timeline.video(i * slow)
        timeline.pause()
        // Um quadro atrasado, de antes da pausa, não pode ser tomado pela volta.
        assertEquals(20 * slow, timeline.video(20 * slow))
        assertTrue(timeline.waiting)
        timeline.resume()
        timeline.video(20 * slow + 5_000_000)
        assertFalse(timeline.waiting)
        assertEquals(20 * slow + frame, timeline.durationUs)
    }
}
