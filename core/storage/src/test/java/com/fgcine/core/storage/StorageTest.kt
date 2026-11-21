package com.fgcine.core.storage

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class StorageTest {
    @Test
    fun clipNameFollowsTheSpecification() {
        // Exemplo da seção 21.1.
        assertEquals("A001_C003_20261104_FG", ClipNaming.baseName(1, 3, LocalDate.of(2026, 11, 4)))
    }

    @Test
    fun projectFolderIsSafe() {
        assertEquals("DCIM/FGCine/Geral", ClipNaming.videoRelativePath(""))
        assertEquals("DCIM/FGCine/Canal-Review", ClipNaming.videoRelativePath(" Canal/Review "))
        assertEquals("Documents/FGCine/Geral", ClipNaming.metadataRelativePath("Geral"))
    }

    @Test
    fun fourKAtOneHundredMbpsUsesAboutSevenHundredFiftyMegabytesPerMinute() {
        assertEquals(752L, StorageMath.megabytesPerMinute(100_000_000))
    }

    @Test
    fun remainingTimeComesFromTheBitrate() {
        val tenGigabytes = 10_000_000_000L
        assertEquals(797L, StorageMath.remainingSeconds(tenGigabytes, 100_000_000))
        assertEquals(0L, StorageMath.remainingSeconds(-5, 100_000_000))
    }

    @Test
    fun remainingTimeFormat() {
        assertEquals("1h42m", StorageMath.formatRemaining(6_120))
        assertEquals("7m", StorageMath.formatRemaining(450))
        assertEquals("45s", StorageMath.formatRemaining(45))
        assertEquals("0s", StorageMath.formatRemaining(-1))
    }
}
