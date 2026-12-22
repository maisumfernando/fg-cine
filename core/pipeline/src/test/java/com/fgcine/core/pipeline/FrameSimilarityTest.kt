package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FrameSimilarityTest {
    private val n = FrameSimilarity.SIZE

    /** Uma cena com desenho: um degradê com um quadrado claro fora do centro. */
    private fun scene(): FloatArray = FloatArray(n * n) { i ->
        val r = i / n
        val c = i % n
        val base = 40f + 6f * c
        if (r in 3..9 && c in 14..20) 230f else base
    }

    @Test
    fun theSameSceneMatchesInAnyOrientation() {
        val reference = scene()
        for (rotated in FrameSimilarity.orientations(reference, n)) {
            // O arquivo tem outra escala de brilho (vídeo limitado) e um pouco de ruído de compressão.
            val random = Random(1)
            val decoded = FloatArray(rotated.size) { 16f + rotated[it] * 0.85f + random.nextFloat() * 6f }
            assertEquals(ImageVerdict.CONFERE, FrameSimilarity.judge(0, reference, decoded, n).verdict)
        }
    }

    @Test
    fun garbageIsCorrupted() {
        val random = Random(7)
        // Blocos de lixo como o de um codificador lendo um formato errado.
        val garbage = FloatArray(n * n) { i -> if ((i / 3 + i % 5) % 2 == 0) random.nextFloat() * 255f else 128f }
        val check = FrameSimilarity.judge(0, scene(), garbage, n)
        assertEquals(ImageVerdict.CORROMPIDA, check.verdict)
        assertTrue(check.correlation < 0.25)
    }

    @Test
    fun aFrameThatDoesNotDecodeIsCorrupted() {
        assertEquals(ImageVerdict.SEM_QUADRO, FrameSimilarity.judge(0, scene(), null, n).verdict)
        assertEquals(ImageVerdict.CORROMPIDA, FrameSimilarity.overall(listOf(FrameSimilarity.judge(1, scene(), null, n))))
        // Um quadro bom e um ruim: não condena o clipe nem diz que confere.
        val mixed = listOf(FrameSimilarity.judge(0, scene(), scene(), n), FrameSimilarity.judge(1, scene(), null, n))
        assertEquals(ImageVerdict.INCONCLUSIVA, FrameSimilarity.overall(mixed))
        // A maioria ruim condena.
        val mostlyBad = listOf(FrameSimilarity.judge(0, scene(), scene(), n), FrameSimilarity.judge(1, scene(), null, n), FrameSimilarity.judge(2, scene(), null, n))
        assertEquals(ImageVerdict.CORROMPIDA, FrameSimilarity.overall(mostlyBad))
    }

    @Test
    fun aFlatSceneIsJudgedByNoiseNotByDrawing() {
        val flat = FloatArray(n * n) { 20f }
        assertEquals(ImageVerdict.CONFERE, FrameSimilarity.judge(0, flat, FloatArray(n * n) { 22f }, n).verdict)
        val random = Random(3)
        val noisy = FloatArray(n * n) { random.nextFloat() * 255f }
        assertEquals(ImageVerdict.CORROMPIDA, FrameSimilarity.judge(0, flat, noisy, n).verdict)
    }

    @Test
    fun aTighterFrameIsStillTheSameScene() {
        val wide = scene()
        for (zoom in listOf(1.12, 1.35, 1.7)) {
            val file = FrameSimilarity.closer(wide, n, zoom)
            val check = FrameSimilarity.judge(0, wide, file, n)
            assertEquals("zoom $zoom", ImageVerdict.CONFERE, check.verdict)
            assertEquals(zoom, check.zoom, 0.06)
        }
        // O contrário também: o arquivo mostra mais do que o visor.
        val check = FrameSimilarity.judge(0, FrameSimilarity.closer(wide, n, 1.5), wide, n)
        assertEquals(ImageVerdict.CONFERE, check.verdict)
        assertEquals(1 / 1.5, check.zoom, 0.04)
    }

    @Test
    fun aDifferentSceneIsNotSavedByTheZoom() {
        val other = FloatArray(n * n) { i -> if ((i / n / 3 + i % n / 5) % 2 == 0) 30f else 210f }
        assertTrue(FrameSimilarity.judge(0, scene(), other, n).verdict != ImageVerdict.CONFERE)
        // Meia imagem certa e meia estragada: é assim que um quadro corrompido costuma sair.
        val half = scene().also { values -> for (i in n * n / 2 until n * n) values[i] = if (i % 2 == 0) 240f else 10f }
        assertTrue(FrameSimilarity.judge(0, scene(), half, n).verdict != ImageVerdict.CONFERE)
    }
}
