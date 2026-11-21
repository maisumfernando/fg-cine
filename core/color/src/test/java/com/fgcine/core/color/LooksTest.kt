package com.fgcine.core.color

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LooksTest {
    @Test
    fun anEmptyRecipeChangesNothing() {
        val lut = Lut.fromRecipe(LookRecipe(), 17)
        val out = FloatArray(3)
        for (v in listOf(0f, 0.18f, 0.5f, 0.83f, 1f)) {
            lut.sample(v, v * 0.5f, 1f - v, out)
            assertEquals(v, out[0], 0.01f)
            assertEquals(v * 0.5f, out[1], 0.01f)
            assertEquals(1f - v, out[2], 0.01f)
        }
    }

    @Test
    fun everyBuiltInLookStaysInRangeAndKeepsBlackAndWhiteOrder() {
        for (look in BuiltInLooks.all) {
            val recipe = checkNotNull(look.recipe)
            val black = LookMath.apply(recipe, 0f, 0f, 0f)
            val white = LookMath.apply(recipe, 1f, 1f, 1f)
            val gray = LookMath.apply(recipe, 0.5f, 0.5f, 0.5f)
            val all = black.toList() + white.toList() + gray.toList()
            assertTrue("${look.name} fora da faixa: $all", all.all { it in 0f..1f })
            assertTrue("${look.name} inverteu preto e branco", LookMath.luma(white[0], white[1], white[2]) > LookMath.luma(black[0], black[1], black[2]) + 0.5f)
            assertTrue("${look.name} sem descrição", look.description.length > 20)
        }
        assertEquals(BuiltInLooks.all.size, BuiltInLooks.all.map { it.id }.toSet().size)
    }

    @Test
    fun blackAndWhiteLooksHaveNoColor() {
        val recipe = checkNotNull(BuiltInLooks.byId("pb_classico")?.recipe)
        val out = LookMath.apply(recipe, 0.8f, 0.2f, 0.1f)
        assertTrue(abs(out[0] - out[1]) < 0.01f && abs(out[1] - out[2]) < 0.01f)
    }

    @Test
    fun aCubeFileRoundTrips() {
        val lut = Lut.fromRecipe(checkNotNull(BuiltInLooks.byId("cinema_ambar")?.recipe), 9)
        val parsed = CubeFile.parse(CubeFile.write(lut, "teste"))
        assertEquals(lut.size, parsed.size)
        for (i in lut.data.indices) assertEquals(lut.data[i], parsed.data[i], 0.0001f)
    }

    @Test
    fun aCubeWithAnotherDomainIsRescaled() {
        val text = buildString {
            appendLine("LUT_3D_SIZE 2")
            appendLine("DOMAIN_MIN 0 0 0")
            appendLine("DOMAIN_MAX 2 2 2")
            for (b in 0..1) for (g in 0..1) for (r in 0..1) appendLine("${r * 2} ${g * 2} ${b * 2}")
        }
        val lut = CubeFile.parse(text)
        assertEquals(1f, lut.data[lut.data.size - 1], 0.0001f)
    }

    @Test(expected = CubeFile.CubeException::class)
    fun a1dCubeIsRefusedWithAClearMessage() {
        CubeFile.parse("LUT_1D_SIZE 4\n0 0 0\n")
    }

    @Test
    fun tetrahedralSamplingHitsTheGridExactly() {
        val lut = Lut.fromRecipe(checkNotNull(BuiltInLooks.byId("verao")?.recipe), 5)
        val out = FloatArray(3)
        lut.sample(0.25f, 0.5f, 0.75f, out)
        val expected = LookMath.apply(checkNotNull(BuiltInLooks.byId("verao")?.recipe), 0.25f, 0.5f, 0.75f)
        for (k in 0..2) assertEquals(expected[k], out[k], 0.002f)
    }
}
