package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class AspectsTest {
    @Test
    fun widerTargetsCutTheHeightAndNarrowerOnesTheWidth() {
        val (w1, h1) = Aspects.crop(4f / 3f, 16f / 9f)
        assertEquals(1f, w1, 1e-5f)
        assertEquals(0.75f, h1, 1e-5f)
        val (w2, h2) = Aspects.crop(16f / 9f, 1f)
        assertEquals(0.5625f, w2, 1e-5f)
        assertEquals(1f, h2, 1e-5f)
    }

    @Test
    fun videoFilesHaveEncoderFriendlySizes() {
        assertEquals(3840 to 1648, Aspects.croppedSize(3840, 2160, 21f / 9f))
        assertEquals(2880 to 2160, Aspects.croppedSize(3840, 2160, 4f / 3f))
        assertEquals(2160 to 2160, Aspects.croppedSize(3840, 2160, 1f))
        assertEquals(1920 to 1080, Aspects.croppedSize(1920, 1080, 16f / 9f))
    }

    @Test
    fun theFileSizeFollowsTheChosenAspect() {
        val wide = VideoOptions.output(VideoSettings(width = 3840, height = 2160, videoAspect = "21:9"))
        assertEquals(3840, wide.width)
        assertEquals(1648, wide.height)
        assertEquals(VideoSettings(), VideoOptions.output(VideoSettings()))
    }
}
