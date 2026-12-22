package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.FormatKnowledge
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.RateState
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.capabilities.options.ZoomModel
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Os formatos e o zoom calculados sobre o perfil medido no Pura 80 Pro. */
class FormatRulesTest {
    private val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
    private val profile: DeviceProfile = json.decodeFromString(
        checkNotNull(javaClass.getResourceAsStream("/perfil_pura80pro.json")).bufferedReader().use { it.readText() },
    )
    private val main: CameraFacts get() = checkNotNull(profile.mainBack)
    private val front: CameraFacts get() = checkNotNull(profile.mainFront)
    private val nothing = FormatKnowledge()

    private fun states(camera: CameraFacts, w: Int, h: Int, known: FormatKnowledge = nothing, gpu: Boolean = false) =
        FormatRules.rates(profile, camera, w, h, known, gpu).associate { it.fps to it.state }

    @Test
    fun theFrontCameraOffersFourKToBeTested() {
        assertTrue("4K" in FormatRules.sizes(profile, front, nothing).map { it.label })
        assertEquals(mapOf(30 to RateState.TESTAR, 60 to RateState.TESTAR), states(front, 3840, 2160))
    }

    @Test
    fun onceProvenFourKSixtyIsReadyOnTheFrontCamera() {
        val known = FormatKnowledge(mapOf("3840x2160@60" to FormatRoute(RouteKind.DIRETO, recipe = "video_fixo", onlyMime = Mime.AVC)))
        assertEquals(RateState.PRONTA, states(front, 3840, 2160, known)[60])
        val chosen = FormatRules.coerce(VideoSettings(fps = 60), profile, front, known)
        assertEquals(listOf(3840, 2160, 60), listOf(chosen.width, chosen.height, chosen.fps))
        assertEquals(Mime.AVC, chosen.mime)
        // Um look precisa da GPU: o formato continua na lista, mas impedido, e a gravação desce para um que aceita.
        assertEquals(RateState.IMPEDIDA, states(front, 3840, 2160, known, gpu = true)[60])
        val withLook = FormatRules.coerce(VideoSettings(fps = 60, lookId = "x"), profile, front, known)
        assertEquals(2720 to 30, withLook.width to withLook.fps)
    }

    @Test
    fun aRefusedFormatIsNotOfferedAsIfItWorked() {
        val refused = FormatKnowledge(refused = setOf("3840x2160@60", "3840x2160@30"))
        assertEquals(mapOf(30 to RateState.RECUSADA, 60 to RateState.RECUSADA), states(front, 3840, 2160, refused))
        assertTrue("4K" !in FormatRules.sizes(profile, front, refused).map { it.label })
    }

    @Test
    fun fullHdAtSixtyOnTheFrontComesFromTheHighSpeedCamera() {
        val route = checkNotNull(FormatRules.route(front, 1920, 1080, 60, nothing))
        assertEquals(RouteKind.ALTA_VELOCIDADE, route.kind)
        assertEquals(120, route.cameraFps)
        assertEquals(RateState.PRONTA, states(front, 1920, 1080)[60])
        // Passa pela GPU: look e proporção continuam valendo.
        assertEquals(RateState.PRONTA, states(front, 1920, 1080, gpu = true)[60])
        // A traseira anuncia 60 de verdade: não precisa disso.
        assertEquals(RouteKind.GPU, FormatRules.route(main, 1920, 1080, 60, nothing)?.kind)
    }

    @Test
    fun sixtyNeverComesFromTheTwoHundredAndFortyCamera() {
        // A frontal tem 720p só a 240: com a imagem passando pela GPU, a câmera do sistema caiu (diagnóstico de 22/12/2026).
        assertNull(FormatRules.route(front, 1280, 720, 60, nothing))
        assertTrue(60 !in states(front, 1280, 720))
    }

    @Test
    fun aRateDeliveredByHalfTakesAnotherPath() {
        val half = FormatKnowledge(halved = setOf("1920x1080@60"))
        assertEquals(RouteKind.DIRETO, FormatRules.route(main, 1920, 1080, 60, half)?.kind)
        // Com look, só um caminho pela GPU serve: a câmera lenta de 120, usada pela metade.
        assertEquals(RouteKind.ALTA_VELOCIDADE, FormatRules.route(main, 1920, 1080, 60, half, needsGpu = true)?.kind)
        assertEquals(RateState.PRONTA, states(main, 1920, 1080, half, gpu = true)[60])
        val refused = half.copy(refused = setOf("1920x1080@60"))
        assertEquals(RouteKind.ALTA_VELOCIDADE, FormatRules.route(main, 1920, 1080, 60, refused)?.kind)
        // Uma lente sem câmera lenta: o direto serve sem look; com look, a taxa fica impedida em vez de sair pela metade.
        val tele = profile.cameras.first { it.id == "2" }
        assertEquals(RateState.IMPEDIDA, states(tele, 1920, 1080, half, gpu = true)[60])
        assertNull(FormatRules.route(tele, 1920, 1080, 60, refused))
        // Os 30 da mesma resolução continuam como sempre.
        assertEquals(RouteKind.GPU, FormatRules.route(main, 1920, 1080, 30, half)?.kind)
    }

    @Test
    fun theFormatOnlyGoesDownWhenItHasTo() {
        assertEquals(1920 to 60, FormatRules.coerce(VideoSettings(width = 1920, height = 1080, fps = 60), profile, front, nothing).let { it.width to it.fps })
        val fallback = FormatRules.coerce(VideoSettings(fps = 60), profile, front, nothing)
        assertEquals(2720 to 30, fallback.width to fallback.fps)
        assertEquals(30, FormatRules.coerce(VideoSettings(fps = 60), profile, main, nothing).fps)
    }

    @Test
    fun slowMotionExistsOnBothCameras() {
        for (camera in listOf(main, front)) {
            val options = FormatRules.slowMotion(camera)
            assertEquals(listOf("4×", "8×"), options.map { it.label })
            assertTrue(options.all { it.width == 1920 && it.height == 1080 })
        }
        assertTrue(FormatRules.slowMotion(profile.cameras.first { it.id == "4" }).isEmpty())
    }

    @Test
    fun aTimeLapseOfTenTimesTakesThreeFramesASecond() {
        assertEquals(333_333_333L, FormatRules.lapseIntervalNs(10))
        assertEquals(10_000_000_000L, FormatRules.lapseIntervalNs(300))
    }

    @Test
    fun theZoomIsOneRulerAcrossTheLenses() {
        val zoom = ZoomModel.back(VideoOptions.backLenses(profile, 4f), main, digital = true)
        assertEquals(listOf("0,6×", "1×", "2×", "4×", "10×"), zoom.stops.map { ZoomModel.label(it.zoom) })
        // O ângulo da ultra-angular diz 0,654: com 0,6 cravado, a imagem mudaria de tamanho ao trocar de lente.
        assertEquals(0.654f, zoom.wideFactor, 0.002f)
        assertEquals("4", zoom.locate(zoom.min).cameraId)
        assertEquals(1f, zoom.locate(zoom.min).ratio, 0.001f)
        assertEquals(0.9f / zoom.wideFactor, zoom.locate(0.9f).ratio, 0.001f)
        assertEquals(0.64f, ZoomModel.back(VideoOptions.backLenses(profile, 4f), main, digital = true, measuredWide = 0.64f).min, 0f)
        assertEquals("0", zoom.locate(1f).cameraId)
        assertEquals("0", zoom.locate(5.5f).cameraId)
        val far = zoom.locate(25f)
        assertEquals(10f, far.ratio, 0.001f)
        assertEquals(2.5f, far.crop, 0.001f)
        assertEquals(30f, zoom.max, 0.001f)
        assertEquals(10f, ZoomModel.back(VideoOptions.backLenses(profile, 4f), main, digital = false).max, 0.001f)
        assertEquals(3, zoom.stopFor(5f))
        assertEquals(0, zoom.stopFor(0.8f))
        for (z in listOf(0.7f, 1f, 2.3f, 9f, 30f)) assertEquals(z, zoom.atPosition(zoom.position(z)), z * 0.001f)
    }

    @Test
    fun theZoomIsWrittenAsPeopleReadIt() {
        assertEquals(listOf("0,6×", "1×", "1,4×", "4×", "4,2×", "10×", "12×"), listOf(0.6f, 1f, 1.44f, 4f, 4.2f, 10f, 12.34f).map { ZoomModel.label(it) })
    }

    @Test
    fun aCameraWithNothingOffersNothing() {
        val empty = CameraFacts(id = "9")
        assertNull(FormatRules.route(empty, 1920, 1080, 30, nothing))
        assertTrue(FormatRules.slowMotion(empty).isEmpty())
    }
}
