package com.fgcine.core.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class SmileRuleTest {
    /** Um rosto de frente: olhos a 100 pontos um do outro. */
    private fun face(mouthWidth: Float, cornerLift: Float, tilt: Double = 0.0): (Int) -> Pair<Float, Float> = { index ->
        val p = when (index) {
            33 -> -50f to 0f
            263 -> 50f to 0f
            61 -> -mouthWidth / 2 to 60f - cornerLift
            291 -> mouthWidth / 2 to 60f - cornerLift
            13 -> 0f to 58f
            else -> 0f to 62f
        }
        (p.first * cos(tilt) - p.second * sin(tilt)).toFloat() to (p.first * sin(tilt) + p.second * cos(tilt)).toFloat()
    }

    @Test
    fun aSeriousFaceDoesNotCount() = assertEquals(0f, SmileRule.score(face(54f, -1f)), 0.01f)

    @Test
    fun aSmileCounts() = assertTrue(SmileRule.score(face(70f, 7f)) > 0.9f)

    @Test
    fun anOpenMouthIsNotASmile() = assertTrue(SmileRule.score(face(56f, -3f)) < 0.2f)

    @Test
    fun aTiltedHeadGivesTheSameAnswer() = assertEquals(SmileRule.score(face(66f, 4f)), SmileRule.score(face(66f, 4f, tilt = 0.4)), 0.01f)
}
