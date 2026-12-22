package com.fgcine.core.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class TextureMathTest {
    private fun assertPoint(expected: Pair<Float, Float>, actual: Pair<Float, Float>) {
        assertEquals(expected.first, actual.first, 1e-5f)
        assertEquals(expected.second, actual.second, 1e-5f)
    }

    @Test
    fun withoutRotationTheTopOfTheOutputIsTheFirstRowOfTheBuffer() {
        assertPoint(0f to 0f, TextureMath.map(0, false, 0f, 1f))
        assertPoint(1f to 1f, TextureMath.map(0, false, 1f, 0f))
    }

    @Test
    fun aSensorAtNinetyDegreesIsTurnedUprightInTheViewfinder() {
        // Topo-esquerdo da tela em pé vem do canto de baixo à esquerda do buffer deitado.
        assertPoint(0f to 1f, TextureMath.map(90, false, 0f, 1f))
        assertPoint(1f to 0f, TextureMath.map(90, false, 1f, 0f))
    }

    @Test
    fun theFrontCameraIsMirrored() {
        val plain = TextureMath.map(270, false, 0.2f, 0.7f)
        val mirrored = TextureMath.map(270, true, 0.8f, 0.7f)
        assertPoint(plain, mirrored)
    }

    @Test
    fun theShaderMatrixMatchesTheMapping() {
        for (rotation in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            val m = TextureMath.transform(rotation, mirror)
            for ((u, v) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 0.3f to 0.6f)) {
                val s = m[0] * u + m[4] * v + m[12]
                val t = m[1] * u + m[5] * v + m[13]
                assertPoint(TextureMath.map(rotation, mirror, u, v), s to t)
            }
        }
    }

    @Test
    fun aCropKeepsTheCenterAndTheEdgesMoveIn() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val m = TextureMath.transform(rotation, false, 1f, 0.75f)
            assertPoint(0.5f to 0.5f, (m[0] * 0.5f + m[4] * 0.5f + m[12]) to (m[1] * 0.5f + m[5] * 0.5f + m[13]))
        }
        // Sem giro, o topo do quadro recortado começa 12,5% para dentro do buffer.
        assertPoint(0f to 0.125f, TextureMath.mapCropped(0, false, 1f, 0.75f, 0f, 1f))
    }

    @Test
    fun aTouchInTheCenterFocusesTheCenterOfTheSensor() {
        for (rotation in listOf(0, 90, 180, 270)) {
            assertPoint(0.5f to 0.5f, TextureMath.viewToSensor(rotation, false, 0.5f, 0.5f))
        }
    }

    @Test
    fun fileRotationFollowsTheDeviceForBothCameras() {
        assertEquals(90, TextureMath.recordingRotation(90, 0, isFront = false))
        assertEquals(180, TextureMath.recordingRotation(90, 90, isFront = false))
        assertEquals(270, TextureMath.recordingRotation(270, 0, isFront = true))
        assertEquals(180, TextureMath.recordingRotation(270, 90, isFront = true))
    }

    @Test
    fun aPointOfTheSensorComesBackToTheSamePlaceInTheView() {
        for (rotation in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) for ((x, y) in listOf(0.2f to 0.7f, 0.5f to 0.5f, 0.9f to 0.1f)) {
            val (sx, sy) = TextureMath.viewToSensor(rotation, mirror, x, y, 0.8f, 0.5f)
            val (vx, vy) = TextureMath.sensorToView(rotation, mirror, sx, sy, 0.8f, 0.5f)
            assertEquals("$rotation $mirror x", x, vx, 1e-4f)
            assertEquals("$rotation $mirror y", y, vy, 1e-4f)
        }
    }

    @Test
    fun anImageAlreadyDrawnForTheViewTurnsIntoTheOneForTheTv() {
        for (view in listOf(0, 90, 180, 270)) for (tv in listOf(0, 90, 180, 270)) for (viewMirror in listOf(false, true)) for (tvMirror in listOf(false, true)) {
            val m = TextureMath.between(TextureMath.transform(tv, tvMirror, 0.8f, 0.5f), TextureMath.transform(view, viewMirror, 0.8f, 0.5f))
            for ((u, v) in listOf(0.2f to 0.7f, 0.5f to 0.5f, 0.9f to 0.1f)) {
                val inView = m[0] * u + m[4] * v + m[12] to m[1] * u + m[5] * v + m[13]
                assertPoint(TextureMath.map(tv, tvMirror, u, v), TextureMath.map(view, viewMirror, inView.first, inView.second))
            }
        }
    }
}
