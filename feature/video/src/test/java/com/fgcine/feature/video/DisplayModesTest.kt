package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayModesTest {
    // Modos reais do Pura 80 Pro, do relatório da sonda.
    private val modes = listOf(1 to 120.00001f, 2 to 90f, 3 to 72.00001f, 4 to 60.000004f, 5 to 45f, 6 to 40f, 7 to 36.000004f, 8 to 30.000002f)

    @Test
    fun viewfinderDoesNotNeedMoreThanSixty() {
        assertEquals(4, DisplayModes.lowestAtLeast(modes, 60f))
    }

    @Test
    fun recordingAtTwentyFourUsesTheLowestMode() {
        assertEquals(8, DisplayModes.lowestAtLeast(modes, 30f))
    }

    @Test
    fun recordingAtSixtyStaysAtSixty() {
        assertEquals(4, DisplayModes.lowestAtLeast(modes, 60f))
    }

    @Test
    fun nothingFitsMeansNoPreference() {
        assertEquals(null, DisplayModes.lowestAtLeast(listOf(1 to 60f), 90f))
        assertEquals(null, DisplayModes.lowestAtLeast(emptyList(), 30f))
    }

    @Test
    fun cinemaRatesGetAScreenRateThatKeepsEveryFrameTheSameTime() {
        assertEquals(3, DisplayModes.forCamera(modes, 24, 60f)) // 72 Hz: 3 atualizações por quadro
        assertEquals(3, DisplayModes.forCamera(modes, 24, 30f))
        assertEquals(4, DisplayModes.forCamera(modes, 30, 60f))
        assertEquals(8, DisplayModes.forCamera(modes, 30, 30f))
        assertEquals(4, DisplayModes.forCamera(modes, 60, 60f))
        // 25 fps não tem múltiplo nesta tela: ao menos o dobro.
        assertEquals(4, DisplayModes.forCamera(modes, 25, 30f))
    }
}
