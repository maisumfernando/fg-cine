package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPlansTest {
    /** Os tamanhos de foto da câmera principal do Pura 80 Pro. */
    private val main = listOf(7600 to 5700, 7456 to 5592, 5760 to 4320, 4320 to 4320, 4096 to 3072, 3840 to 2160, 3264 to 2448)

    @Test
    fun theNormalPhotoIsTheBinnedOneAndTheHighResolutionIsTheWholeSensor() {
        assertEquals(4096 to 3072, PhotoSizes.standard(main))
        assertEquals(7600 to 5700, PhotoSizes.largest(main))
        assertEquals(43, PhotoSizes.highResMegapixels(main))
        assertNull(PhotoSizes.highResMegapixels(listOf(3584 to 2688, 1920 to 1080)))
    }

    @Test
    fun aDarkSceneInTheHandTakesManyShortFrames() {
        val hand = NightPlan.of(light = 200_000.0, steady = false, isoTop = 6_400, isoBottom = 50)
        val tripod = NightPlan.of(light = 200_000.0, steady = true, isoTop = 6_400, isoBottom = 50)
        assertTrue(hand.exposureNs <= 100_000_000)
        assertTrue(tripod.exposureNs > hand.exposureNs)
        // Apoiado, a mesma luz vem de um ISO bem menor.
        assertTrue(tripod.iso < hand.iso)
        assertTrue(hand.frames > 8)
    }

    @Test
    fun aBrightSceneDoesNotOverexposeInNightMode() {
        val plan = NightPlan.of(light = 500.0, steady = false, isoTop = 6_400, isoBottom = 50)
        assertTrue("${plan.iso} x ${plan.exposureNs}", plan.iso * plan.exposureNs / 1e6 <= 1_500.0)
    }

    @Test
    fun everyLightSceneHasItsOwnExposure() {
        val iso = 50..6_400
        assertNull(LightPlan.exposure(LightScene.AGUA, 5_000.0, iso))
        val cars = checkNotNull(LightPlan.exposure(LightScene.CARROS, 26_000.0, iso))
        val stars = checkNotNull(LightPlan.exposure(LightScene.ESTRELAS, 400_000.0, iso))
        assertTrue(checkNotNull(cars.exposureNs) <= 250_000_000)
        assertTrue(checkNotNull(stars.exposureNs) > 150_000_000)
        assertTrue(checkNotNull(stars.iso) <= 3_200)
    }
}
