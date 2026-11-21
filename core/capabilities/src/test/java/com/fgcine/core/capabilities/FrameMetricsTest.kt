package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.probe.CropFrame
import com.fgcine.core.capabilities.probe.FrameMetrics
import com.fgcine.core.capabilities.probe.FrameSample
import com.fgcine.core.capabilities.probe.IspVerdicts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FrameMetricsTest {
    private val size = 64

    private fun flat(value: Int) = ByteArray(size * size) { value.toByte() }

    private fun checker(amplitude: Int): ByteArray = ByteArray(size * size) { i ->
        val x = i % size
        val y = i / size
        (128 + if ((x + y) % 2 == 0) amplitude else -amplitude).toByte()
    }

    private fun sample(luma: ByteArray, u: Double = 128.0, v: Double = 128.0, next: ByteArray? = null): FrameSample =
        FrameMetrics.aggregate(listOfNotNull(CropFrame(luma, size, size, u, v), next?.let { CropFrame(it, size, size, u, v) }))

    @Test
    fun flatImageHasNoSharpness() {
        assertEquals(0.0, FrameMetrics.laplacianVariance(flat(100), size, size), 0.0)
    }

    @Test
    fun strongerDetailMeansHigherLaplacianVariance() {
        val weak = FrameMetrics.laplacianVariance(checker(5), size, size)
        val strong = FrameMetrics.laplacianVariance(checker(50), size, size)
        assertTrue(strong > weak * 10)
    }

    @Test
    fun histogramCountsEveryPixel() {
        val bins = FrameMetrics.histogram(flat(200))
        assertEquals(size * size, bins[200])
        assertEquals(size * size, bins.sum())
    }

    @Test
    fun brightValuesAreNotReadAsNegative() {
        assertEquals(250.0, FrameMetrics.mean(flat(250)), 0.0)
    }

    @Test
    fun histogramDistanceGoesFromZeroToOne() {
        val a = FrameMetrics.histogram(flat(10))
        val b = FrameMetrics.histogram(flat(240))
        assertEquals(0.0, FrameMetrics.histogramDistance(a, a), 0.0)
        assertEquals(1.0, FrameMetrics.histogramDistance(a, b), 1e-9)
    }

    @Test
    fun temporalNoiseIsTheMeanAbsoluteDifference() {
        assertEquals(20.0, FrameMetrics.temporalNoise(flat(100), flat(120)), 0.0)
    }

    @Test
    fun tenBitLevelsSeeTheTwoExtraBits() {
        // P010 guarda 10 bits nos bits altos de cada amostra de 16 bits.
        val real = ShortArray(1024) { (it shl 6).toShort() }
        val (levels, lowBits) = FrameMetrics.tenBitLevels(real)
        assertEquals(1024, levels)
        assertEquals(0.75, lowBits, 0.01)

        val upconverted = ShortArray(1024) { ((it / 4) shl 8).toShort() }
        val (fakeLevels, fakeLowBits) = FrameMetrics.tenBitLevels(upconverted)
        assertEquals(256, fakeLevels)
        assertEquals(0.0, fakeLowBits, 0.0)
    }

    @Test
    fun darkCurveDetectsTheCurveEvenOnABrightScene() {
        // Caso real: a curva que clareia encostou no branco e o teste antigo ficou ambíguo.
        val honored = IspVerdicts.tonemapDark(sample(flat(240)), sample(flat(200)), sample(flat(241)), 130.0)
        assertEquals(true, honored.honored)
        assertTrue(honored.detail.contains("sem curva 130.0"))
        assertEquals(false, IspVerdicts.tonemapDark(sample(flat(130)), sample(flat(130)), sample(flat(131)), null).honored)
    }

    @Test
    fun darkCurveTestWithUnstableImageIsInconclusive() {
        val verdict = IspVerdicts.tonemapDark(sample(flat(100)), sample(flat(60)), sample(flat(180)), null)
        assertNull(verdict.honored)
        assertTrue(verdict.inconclusive)
    }

    @Test
    fun isoNeedsToBrightenTheImage() {
        assertEquals(true, IspVerdicts.manualIso(sample(flat(60)), sample(flat(150)), echoOk = true).honored)
        assertEquals(false, IspVerdicts.manualIso(sample(flat(100)), sample(flat(101)), echoOk = true).honored)
    }

    @Test
    fun tonemapHonoredWhenTheHistogramMoves() {
        val verdict = IspVerdicts.tonemap(sample(flat(60)), sample(flat(170)))
        assertEquals(true, verdict.honored)
    }

    @Test
    fun tonemapIgnoredWhenTheImagesMatch() {
        val verdict = IspVerdicts.tonemap(sample(flat(120)), sample(flat(120)))
        assertEquals(false, verdict.honored)
        assertFalse(verdict.inconclusive)
    }

    @Test
    fun tonemapOnBlackSceneIsInconclusiveNotIgnored() {
        val verdict = IspVerdicts.tonemap(sample(flat(2)), sample(flat(2)))
        assertNull(verdict.honored)
        assertTrue(verdict.inconclusive)
    }

    @Test
    fun edgeOffDetectedOnlyWhenSharpnessChanges() {
        assertEquals(true, IspVerdicts.sharpness(sample(checker(40)), sample(checker(20)), sample(checker(40))).honored)
        assertEquals(false, IspVerdicts.sharpness(sample(checker(40)), sample(checker(40)), sample(checker(40))).honored)
    }

    @Test
    fun differenceSmallerThanTheRepeatIsNotAnEffect() {
        // Caso real do emulador: cena em movimento mudava 10% entre medidas iguais.
        val on1 = sample(checker(40))
        val on2 = sample(checker(42))
        val off = sample(checker(45))
        assertEquals(false, IspVerdicts.sharpness(on1, off, on2).honored)
    }

    @Test
    fun sceneThatChangesDuringTheTestIsInconclusive() {
        val verdict = IspVerdicts.sharpness(sample(checker(20)), sample(checker(10)), sample(checker(40)))
        assertNull(verdict.honored)
        assertTrue(verdict.inconclusive)
    }

    @Test
    fun edgeTestOnFlatSceneIsInconclusive() {
        val verdict = IspVerdicts.sharpness(sample(flat(120)), sample(flat(120)), sample(flat(120)))
        assertTrue(verdict.inconclusive)
    }

    @Test
    fun noiseReductionDetectedByTemporalNoiseAlone() {
        val random = Random(1)
        val base = checker(30)
        fun withNoise(amount: Int) = ByteArray(base.size) { ((base[it].toInt() and 0xFF) + random.nextInt(-amount, amount + 1)).toByte() }
        val on1 = sample(base, next = withNoise(2))
        val off = sample(base, next = withNoise(8))
        val on2 = sample(base, next = withNoise(2))
        assertEquals(true, IspVerdicts.noise(on1, off, on2).honored)
    }

    @Test
    fun whiteBalanceHonoredWhenChromaFollowsTheGains() {
        val warm = sample(flat(120), u = 110.0, v = 150.0)
        val cool = sample(flat(120), u = 150.0, v = 110.0)
        assertEquals(true, IspVerdicts.whiteBalance(warm, cool).honored)
        assertEquals(false, IspVerdicts.whiteBalance(sample(flat(120)), sample(flat(120))).honored)
    }

    @Test
    fun manualExposureRequiresEchoAndDarkerImage() {
        assertEquals(true, IspVerdicts.manualExposure(sample(flat(160)), sample(flat(60)), echoOk = true).honored)
        assertEquals(false, IspVerdicts.manualExposure(sample(flat(160)), sample(flat(60)), echoOk = false).honored)
        assertEquals(false, IspVerdicts.manualExposure(sample(flat(160)), sample(flat(158)), echoOk = true).honored)
    }

    @Test
    fun tenBitVerdict() {
        assertEquals(true, IspVerdicts.tenBit(700, 0.7).honored)
        assertEquals(true, IspVerdicts.tenBit(120, 0.6).honored)
        assertEquals(false, IspVerdicts.tenBit(240, 0.0).honored)
    }
}
