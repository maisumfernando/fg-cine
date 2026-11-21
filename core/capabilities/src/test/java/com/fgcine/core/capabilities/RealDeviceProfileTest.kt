package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.FeatureCatalog
import com.fgcine.core.capabilities.model.FeatureLevel
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vereditos sobre o perfil medido no Pura 80 Pro em 4 de novembro de 2026. */
class RealDeviceProfileTest {
    private val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
    private val profile: DeviceProfile = json.decodeFromString(
        checkNotNull(javaClass.getResourceAsStream("/perfil_pura80pro.json")).bufferedReader().use { it.readText() },
    )
    private val verdicts = FeatureCatalog.evaluate(profile).associateBy { it.id }

    private fun level(id: String) = verdicts.getValue(id).level
    private fun reason(id: String) = verdicts.getValue(id).reason

    @Test
    fun mainCameraIsTheLogicalOne() {
        assertEquals("0", profile.mainBack?.id)
        assertEquals("1", profile.mainFront?.id)
    }

    @Test
    fun bitrateVerdictUsesTheTestThatRanNotTheRefusedOne() {
        // Bug do relatório: dizia "indisponível" por ler a tentativa de 10 bits, que não gerou quadros.
        assertEquals(FeatureLevel.LIMITADO, level("video.150mbps"))
        assertTrue(reason("video.150mbps"), reason("video.150mbps").contains("100 Mbps"))
        assertTrue(reason("video.150mbps"), reason("video.150mbps").contains("300/300"))
    }

    @Test
    fun tenBitIsNotConfirmed() {
        assertEquals(FeatureLevel.LIMITADO, level("video.hevc10"))
        assertTrue(reason("video.hevc10"), reason("video.hevc10").contains("5 formas"))
    }

    @Test
    fun thirtyFpsCarriesTheWarmWarning() {
        assertEquals(FeatureLevel.LIMITADO, level("video.4k30"))
        assertTrue(reason("video.4k30"), reason("video.4k30").contains("nível de calor 2"))
    }

    @Test
    fun whatWorkedOnTheDeviceIsAvailable() {
        for (id in listOf("video.24_native", "video.1080p60", "video.1080p120", "video.1080p240", "unlock.listed_lenses", "unlock.zoom_switch", "mode.slowmo", "video.dual")) {
            assertEquals(id, FeatureLevel.DISPONIVEL, level(id))
        }
    }

    @Test
    fun whatTheDeviceDoesNotOfferIsUnavailable() {
        for (id in listOf("video.4k60", "video.hlg", "photo.raw", "video.av1", "video.cq")) {
            assertEquals(id, FeatureLevel.INDISPONIVEL, level(id))
        }
    }
}
