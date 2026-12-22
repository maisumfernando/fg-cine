package com.fgcine.feature.video

import com.fgcine.core.camera.ManualControls
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** Os controles do modo Pro, na ordem da faixa. */
enum class ProParam(val label: String) { ISO("ISO"), OBTURADOR("Obturador"), EV("EV"), BRANCO("Branco"), FOCO("Foco") }

/**
 * A escala de um controle: os valores que a régua percorre e o nome escrito sob os traços maiores.
 * @param marks o nome de cada traço maior, pelo índice.
 */
class ProScale<T>(val values: List<T>, val marks: Map<Int, String>, val text: (T) -> String) {
    val size: Int get() = values.size

    fun label(index: Int): String = values.getOrNull(index)?.let(text).orEmpty()
}

/** As escalas das câmeras de verdade: terços de ponto, com os números de sempre. */
object ProScales {
    private val isoThirds = listOf(25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600)
    private val isoWhole = setOf(25, 50, 100, 200, 400, 800, 1600, 3200, 6400, 12800, 25600)

    fun iso(range: IntRange): ProScale<Int> {
        val inside = isoThirds.filter { it in range }.ifEmpty { listOf(range.first) }
        return ProScale(inside, inside.withIndex().filter { it.value in isoWhole }.associate { it.index to "${it.value}" }) { "$it" }
    }

    /** Frações de segundo, da mais curta para a mais longa. */
    private val shutterThirds = listOf(
        16000, 12800, 10000, 8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250, 200, 160, 125, 100, 80, 60, 50, 48, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4,
    ).map { 1_000_000_000L / it } + listOf(300, 400, 500, 600, 800, 1_000, 1_300, 1_600, 2_000, 2_500, 3_200, 4_000, 5_000, 6_000, 8_000, 10_000, 13_000, 15_000, 20_000, 25_000, 30_000).map { it * 1_000_000L }
    private val shutterWhole = setOf(8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4)

    /**
     * @param fps a taxa do vídeo, ou nulo para foto: no vídeo, o obturador não pode ficar aberto mais que um quadro, e
     * a régua marca o de 180°, o que dá o movimento de cinema.
     */
    fun shutter(rangeNs: LongRange, fps: Int?): ProScale<Long> {
        val longest = if (fps != null) minOf(rangeNs.last, 1_000_000_000L / fps + 1_000L) else rangeNs.last
        val cinema = fps?.let { 1_000_000_000L / (it * 2) }
        val inside = (shutterThirds + listOfNotNull(cinema, fps?.let { 1_000_000_000L / it }))
            .filter { it in rangeNs.first..longest }.distinctBy { denominator(it) ?: it }.sorted().ifEmpty { listOf(rangeNs.first) }
        val marks = HashMap<Int, String>()
        inside.forEachIndexed { i, ns ->
            val fraction = denominator(ns)
            if (fraction != null && fraction in shutterWhole || fraction == null && ns % 1_000_000_000L == 0L && ns / 1_000_000_000L in setOf(1L, 2L, 4L, 8L, 15L, 30L)) marks[i] = shutterLabel(ns)
        }
        if (cinema != null) {
            val at = inside.indices.minByOrNull { abs(inside[it] - cinema) }
            if (at != null && inside[at] == cinema) {
                // Os nomes vizinhos dão lugar ao de 180°: dois rótulos colados não se leem.
                listOf(at - 2, at - 1, at + 1, at + 2).forEach(marks::remove)
                marks[at] = "180°"
            }
        }
        return ProScale(inside, marks, ::shutterLabel)
    }

    /** O número de baixo da fração, para tempos de um quarto de segundo ou menos. */
    private fun denominator(ns: Long): Int? = if (ns <= 251_000_000L) (1e9 / ns).roundToInt() else null

    fun shutterLabel(ns: Long): String {
        denominator(ns)?.let { return "1/$it" }
        val seconds = ns / 1e9
        return if (abs(seconds - seconds.roundToInt()) < 0.05) "${seconds.roundToInt()} s" else "%.1f s".format(Locale.ROOT, seconds).replace('.', ',')
    }

    /** @param stepEv o tamanho de cada passo da câmera, em pontos. */
    fun ev(range: IntRange, stepEv: Float): ProScale<Int> {
        val steps = range.toList()
        val marks = steps.withIndex().filter { abs(it.value * stepEv - (it.value * stepEv).roundToInt()) < 0.02f }
            .associate { it.index to (it.value * stepEv).roundToInt().let { v -> if (v > 0) "+$v" else "$v" } }
        return ProScale(steps, marks) { evLabel(it, stepEv) }
    }

    fun evLabel(steps: Int, stepEv: Float): String {
        val ev = steps * stepEv
        if (abs(ev) < 0.05f) return "0"
        val text = "%.1f".format(Locale.ROOT, abs(ev)).removeSuffix(".0").replace('.', ',')
        return (if (ev > 0) "+" else "−") + text
    }

    val white: ProScale<Int> = (2_300..10_000 step 100).toList().let { all ->
        ProScale(all, all.withIndex().filter { it.value % 1_000 == 0 }.associate { it.index to "${it.value / 1_000}K" }) { "$it K" }
    }

    /**
     * O foco, do infinito ao mais perto que a lente alcança. A régua anda por igual em dioptrias, que é como a nitidez
     * muda.
     */
    fun focus(nearest: Float): ProScale<Float> {
        val all = (0..FOCUS_STEPS).map { nearest * it / FOCUS_STEPS }
        val marks = HashMap<Int, String>()
        marks[0] = "∞"
        var lastMark = 0
        for ((diopters, name) in listOf(1f to "1 m", 2f to "50 cm", 4f to "25 cm", 6.67f to "15 cm", 10f to "10 cm", 20f to "5 cm", 40f to "2,5 cm")) {
            if (diopters > nearest * 1.01f) continue
            val at = (diopters / nearest * FOCUS_STEPS).roundToInt().coerceIn(0, FOCUS_STEPS)
            // Rótulos que cairiam um em cima do outro: fica o primeiro.
            if (at - lastMark < 5) continue
            marks[at] = name
            lastMark = at
        }
        return ProScale(all, marks, ::focusLabel)
    }

    fun focusLabel(diopters: Float): String {
        if (diopters < 0.05f) return "∞"
        val meters = 1f / diopters
        return when {
            meters >= 10f -> "${meters.roundToInt()} m"
            meters >= 1f -> "%.1f m".format(Locale.ROOT, meters).replace('.', ',').replace(",0 m", " m")
            else -> "${(meters * 100).roundToInt()} cm"
        }
    }

    /** O valor da lista mais perto do que a câmera está usando: é de onde a régua parte ao sair do automático. */
    fun nearest(scale: ProScale<Long>, value: Long?): Int = nearestBy(scale.values, value?.toDouble()) { it.toDouble() }

    fun nearestIso(scale: ProScale<Int>, value: Int?): Int = nearestBy(scale.values, value?.toDouble()) { it.toDouble() }

    fun nearestFocus(scale: ProScale<Float>, value: Float?): Int =
        if (value == null) 0 else scale.values.indices.minByOrNull { abs(scale.values[it] - value) } ?: 0

    /** Em proporção, não em diferença: de 100 para 200 é o mesmo passo que de 1600 para 3200. */
    private fun <T> nearestBy(values: List<T>, wanted: Double?, of: (T) -> Double): Int {
        if (wanted == null || wanted <= 0) return values.size / 2
        return values.indices.minByOrNull { abs(ln(of(values[it]) / wanted)) } ?: 0
    }

    fun isAutomatic(param: ProParam, manual: ManualControls): Boolean = when (param) {
        ProParam.ISO -> manual.iso == null
        ProParam.OBTURADOR -> manual.exposureNs == null
        ProParam.EV -> manual.evSteps == 0
        ProParam.BRANCO -> manual.kelvin == null
        ProParam.FOCO -> manual.focusDiopters == null
    }

    fun toAutomatic(param: ProParam, manual: ManualControls): ManualControls = when (param) {
        ProParam.ISO -> manual.copy(iso = null)
        ProParam.OBTURADOR -> manual.copy(exposureNs = null)
        ProParam.EV -> manual.copy(evSteps = 0)
        ProParam.BRANCO -> manual.copy(kelvin = null)
        ProParam.FOCO -> manual.copy(focusDiopters = null)
    }

    private const val FOCUS_STEPS = 60
}
