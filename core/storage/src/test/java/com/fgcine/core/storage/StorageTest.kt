package com.fgcine.core.storage

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class StorageTest {
    @Test
    fun clipNameFollowsTheSpecification() {
        // Exemplo da seção 21.1.
        assertEquals("A001_C003_20261104_FG", ClipNaming.baseName(1, 3, LocalDate.of(2026, 11, 4)))
    }

    @Test
    fun photoNameTellsWhenItWasTaken() {
        val zone = ZoneId.of("America/Araguaina")
        val at = LocalDateTime.of(2026, 12, 21, 9, 5, 7, 42_000_000)
        val taken = at.atZone(zone).toInstant().toEpochMilli()
        val name = ClipNaming.withProject(ClipNaming.photoName(at), "TV TCL")
        assertEquals("TV_TCL_IMG_20261221_090507_042_FG", name)
        // Publicada dias depois: o Android conta como nova, e o nome diz a data certa.
        assertEquals(taken, ClipNaming.takenAt("$name.jpg", 0, taken + 5 * 86_400_000L, zone))
        assertEquals(taken, ClipNaming.takenAt("${name}_03.jpg", taken + 9_000, taken + 9_000, zone))
        // O nome do vídeo só diz o dia: vale a data do arquivo, e sem ela a de entrada na galeria.
        assertEquals(7L, ClipNaming.takenAt("A001_C003_20261104_FG.mp4", 7, 9, zone))
        assertEquals(9L, ClipNaming.takenAt("A001_C003_20261104_FG.mp4", 0, 9, zone))
        // Um nome com números que não são uma data não derruba a lista.
        assertEquals(9L, ClipNaming.takenAt("IMG_20269999_999999_999.jpg", 0, 9, zone))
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
