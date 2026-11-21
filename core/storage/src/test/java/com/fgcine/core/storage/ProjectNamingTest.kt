package com.fgcine.core.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectNamingTest {
    @Test
    fun theProjectGoesInFrontAndTheDefaultStays() {
        assertEquals("TV_TCL_A001_C003_20261104_FG", ClipNaming.withProject("A001_C003_20261104_FG", "TV TCL"))
        assertEquals("Galaxy_S27_Ultra_A001_C001_20261104_FG", ClipNaming.withProject("A001_C001_20261104_FG", "  Galaxy   S27 Ultra "))
        assertEquals("A001_C001_20261104_FG", ClipNaming.withProject("A001_C001_20261104_FG", ""))
        assertEquals("Revisão_A001_C001_20261104_FG", ClipNaming.withProject("A001_C001_20261104_FG", "Revisão/?"))
    }

    @Test
    fun foldersBecomeAlbums() {
        assertEquals("DCIM/FGCine/Fotos", ClipNaming.photoRelativePath(""))
        assertEquals("DCIM/FGCine/TV TCL/Fotos", ClipNaming.photoRelativePath("TV TCL"))
        assertEquals("TV TCL", ClipNaming.albumOf("TV TCL/Fotos"))
        assertEquals("TV TCL", ClipNaming.albumOf("TV TCL"))
        assertEquals("Geral", ClipNaming.albumOf("Fotos"))
        assertEquals("Geral", ClipNaming.albumOf("Geral"))
    }
}
