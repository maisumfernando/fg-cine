package com.fgcine.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraRulesTest {
    @Test
    fun aWideImageShowsOnlyTheMiddleOfTheSensor() {
        val (width, height) = SensorGeometry.visible(4f / 3f, 16f / 9f)
        assertEquals(1f, width, 0.001f)
        assertEquals(0.75f, height, 0.001f)
        assertEquals(1f to 1f, SensorGeometry.visible(4f / 3f, 1.3333f))
        assertEquals(0.75f, SensorGeometry.visible(4f / 3f, 1f).first, 0.001f)
    }

    @Test
    fun theNearestWhiteBalancePresetIsChosenByHowTheEyeSeesIt() {
        val all = intArrayOf(1, 2, 3, 5, 6)
        assertEquals(2 to 2_850, WhiteBalance.nearest(2_300, all))
        assertEquals(3 to 4_200, WhiteBalance.nearest(4_000, all))
        assertEquals(5 to 5_500, WhiteBalance.nearest(5_600, all))
        assertEquals(6 to 6_600, WhiteBalance.nearest(9_000, all))
        assertNull(WhiteBalance.nearest(5_000, intArrayOf(1)))
    }

    @Test
    fun theLadderStartsPlainAndEveryStepIsDifferent() {
        val ladder = VendorRecipe.ladder(3840, 2160, 60)
        assertEquals(VendorRecipe.PLAIN, ladder.first())
        assertEquals(ladder.size, ladder.map { it.id }.toSet().size)
        assertEquals(ladder.size, ladder.map { Triple(it.tags, it.manualTiming, it.steady) }.toSet().size)
        assertTrue(ladder.filter { it.tags.isNotEmpty() }.all { it.tags[HuaweiKeys.VIDEO_FPS] == VendorValue.Number(60) })
        assertTrue(ladder.any { it.tags.isEmpty() && !it.steady })
        assertEquals(ladder[3], VendorRecipe.byId(ladder[3].id, 3840, 2160, 60))
    }

    @Test
    fun manualControlsKnowWhatIsStillAutomatic() {
        assertTrue(ManualControls().isAutomatic)
        assertTrue(ManualControls(exposureNs = 20_000_000).halfAutomatic)
        assertTrue(!ManualControls(iso = 100, exposureNs = 20_000_000).halfAutomatic)
    }
}
