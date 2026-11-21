package com.fgcine.core.color

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/** Ajuste de uma faixa de cor (vermelhos, laranjas, verdes...): girar a cor, saturar, clarear. */
data class HueBand(val centerDeg: Float, val hueShiftDeg: Float = 0f, val saturation: Float = 0f, val lightness: Float = 0f, val widthDeg: Float = 40f)

/**
 * Uma receita de cor, em RGB de 0 a 1. Cada look embutido do app é uma destas: nada aqui vem de um
 * arquivo de outra marca. As receitas descrevem estilos (filme de cromo, negativo, cinema) com
 * ferramentas comuns de correção de cor.
 */
data class LookRecipe(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val blackLift: Float = 0f,
    val whiteRoll: Float = 0f,
    val saturation: Float = 1f,
    val vibrance: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val shadowTone: FloatArray = floatArrayOf(0f, 0f, 0f),
    val highlightTone: FloatArray = floatArrayOf(0f, 0f, 0f),
    val bands: List<HueBand> = emptyList(),
    val mono: FloatArray? = null,
    val monoTone: FloatArray = floatArrayOf(0f, 0f, 0f),
)

data class Look(val id: String, val name: String, val description: String, val recipe: LookRecipe? = null, val imported: Boolean = false)

object LookMath {
    fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b

    /** Curva em S que mantém preto, meio-tom e branco no lugar: contraste sem estourar. */
    private fun sCurve(x: Float, amount: Float): Float {
        if (amount == 0f) return x
        val a = (1f + amount * 1.6f).coerceAtLeast(0.2f)
        val c = x.coerceIn(0f, 1f)
        val num = c.pow(a)
        return num / (num + (1f - c).pow(a))
    }

    /** Altas luzes entram devagar no branco, como em filme. */
    private fun roll(x: Float, amount: Float): Float {
        if (amount <= 0f) return x
        val knee = 1f - 0.45f * amount
        if (x <= knee) return x
        val span = 1f - knee
        return knee + span * tanh((x - knee) / span)
    }

    fun apply(recipe: LookRecipe, rIn: Float, gIn: Float, bIn: Float): FloatArray {
        val gain = 2f.pow(recipe.exposure)
        var r = rIn * gain * (1f + 0.12f * recipe.temperature)
        var g = gIn * gain * (1f - 0.08f * recipe.tint)
        var b = bIn * gain * (1f - 0.12f * recipe.temperature)

        if (recipe.bands.isNotEmpty() || recipe.vibrance != 0f) {
            val hsl = rgbToHsl(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
            var h = hsl[0]
            var s = hsl[1]
            var l = hsl[2]
            for (band in recipe.bands) {
                val d = hueDistance(h, band.centerDeg)
                val w = exp(-(d * d) / (2f * band.widthDeg * band.widthDeg / 4f)) * s.coerceAtMost(1f)
                h = (h + band.hueShiftDeg * w + 360f) % 360f
                s = (s * (1f + band.saturation * w)).coerceIn(0f, 1f)
                l = (l * (1f + band.lightness * w)).coerceIn(0f, 1f)
            }
            if (recipe.vibrance != 0f) s = (s * (1f + recipe.vibrance * (1f - s))).coerceIn(0f, 1f)
            val rgb = hslToRgb(h, s, l)
            r = rgb[0]; g = rgb[1]; b = rgb[2]
        }

        val y = luma(r, g, b)
        r = y + (r - y) * recipe.saturation
        g = y + (g - y) * recipe.saturation
        b = y + (b - y) * recipe.saturation

        recipe.mono?.let { mix ->
            val m = (r * mix[0] + g * mix[1] + b * mix[2]).coerceIn(0f, 1f)
            r = m + recipe.monoTone[0] * m * (1f - m) * 2f
            g = m + recipe.monoTone[1] * m * (1f - m) * 2f
            b = m + recipe.monoTone[2] * m * (1f - m) * 2f
        }

        r = sCurve(roll(r, recipe.whiteRoll), recipe.contrast)
        g = sCurve(roll(g, recipe.whiteRoll), recipe.contrast)
        b = sCurve(roll(b, recipe.whiteRoll), recipe.contrast)

        val l2 = luma(r, g, b).coerceIn(0f, 1f)
        val shadow = (1f - l2) * (1f - l2)
        val high = l2 * l2
        r += recipe.shadowTone[0] * shadow + recipe.highlightTone[0] * high
        g += recipe.shadowTone[1] * shadow + recipe.highlightTone[1] * high
        b += recipe.shadowTone[2] * shadow + recipe.highlightTone[2] * high

        val lift = recipe.blackLift
        r = lift + r * (1f - lift)
        g = lift + g * (1f - lift)
        b = lift + b * (1f - lift)
        return floatArrayOf(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    }

    private fun hueDistance(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2f - mx - mn) else d / (mx + mn)
        val h = when (mx) {
            r -> ((g - b) / d + (if (g < b) 6f else 0f))
            g -> ((b - r) / d + 2f)
            else -> ((r - g) / d + 4f)
        } * 60f
        return floatArrayOf(h, s, l)
    }

    fun hslToRgb(h: Float, s: Float, l: Float): FloatArray {
        if (s == 0f) return floatArrayOf(l, l, l)
        val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
        val p = 2f * l - q
        fun channel(t0: Float): Float {
            var t = t0
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 1f / 2f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        val hh = h / 360f
        return floatArrayOf(channel(hh + 1f / 3f), channel(hh), channel(hh - 1f / 3f))
    }
}

/** Os looks que vêm no app. Nomes próprios, descrições do que cada um faz. */
object BuiltInLooks {
    private const val RED = 0f
    private const val ORANGE = 30f
    private const val YELLOW = 60f
    private const val GREEN = 120f
    private const val CYAN = 180f
    private const val BLUE = 225f
    private const val MAGENTA = 300f

    val all: List<Look> = listOf(
        Look("cromo_suave", "Cromo Suave", "Cores contidas, sombras firmes e azuis puxados para o ciano. Inspirado em filme de cromo de tons sóbrios: bom para rua e arquitetura.",
            LookRecipe(contrast = 0.22f, saturation = 0.78f, whiteRoll = 0.5f, bands = listOf(HueBand(BLUE, hueShiftDeg = -12f, saturation = -0.1f), HueBand(GREEN, hueShiftDeg = -8f, saturation = -0.25f), HueBand(RED, saturation = -0.1f)), highlightTone = floatArrayOf(0.02f, 0.01f, -0.01f))),
        Look("positivo_vivido", "Positivo Vívido", "Saturação alta e contraste forte, céus profundos e verdes intensos, como filme de slide colorido. Para paisagem com sol.",
            LookRecipe(contrast = 0.3f, saturation = 1.28f, vibrance = 0.15f, bands = listOf(HueBand(BLUE, saturation = 0.15f, lightness = -0.1f), HueBand(GREEN, saturation = 0.12f)))),
        Look("negativo_classico", "Negativo Clássico", "Contraste baixo, pretos levemente levantados e um calor discreto, como negativo colorido escaneado. Tons de pele suaves.",
            LookRecipe(contrast = -0.12f, blackLift = 0.04f, whiteRoll = 0.7f, saturation = 0.9f, temperature = 0.18f, bands = listOf(HueBand(GREEN, hueShiftDeg = 10f, saturation = -0.2f), HueBand(ORANGE, saturation = 0.05f)))),
        Look("cinema_sereno", "Cinema Sereno", "Imagem macia e pouco saturada, sombras levemente frias e altas luzes que entram devagar. Pensado para vídeo com aparência de cinema.",
            LookRecipe(contrast = -0.05f, blackLift = 0.025f, whiteRoll = 0.8f, saturation = 0.76f, shadowTone = floatArrayOf(-0.01f, 0.012f, 0.02f), bands = listOf(HueBand(GREEN, hueShiftDeg = 12f, saturation = -0.3f)))),
        Look("cinema_ambar", "Cinema Âmbar", "Sombras azul-esverdeadas e altas luzes quentes: o contraste de cores de muitos filmes de ação. Pele em destaque.",
            LookRecipe(contrast = 0.15f, saturation = 1.02f, whiteRoll = 0.4f, shadowTone = floatArrayOf(-0.03f, 0.015f, 0.04f), highlightTone = floatArrayOf(0.04f, 0.015f, -0.03f), bands = listOf(HueBand(ORANGE, saturation = 0.08f), HueBand(CYAN, saturation = 0.12f)))),
        Look("retrato_pele", "Retrato Pele", "Pele uniforme e quente, contraste suave e verdes discretos. Para pessoas em luz natural.",
            LookRecipe(contrast = -0.06f, whiteRoll = 0.5f, temperature = 0.1f, bands = listOf(HueBand(ORANGE, saturation = -0.12f, lightness = 0.05f, widthDeg = 50f), HueBand(RED, hueShiftDeg = 6f, saturation = -0.08f), HueBand(GREEN, saturation = -0.15f)))),
        Look("documental", "Documental", "Natural e fiel, com um pouco mais de contraste do que o automático. O look para quando a cena deve parecer como é.",
            LookRecipe(contrast = 0.1f, saturation = 0.95f, whiteRoll = 0.35f)),
        Look("alta_fidelidade", "Alta Fidelidade", "Cores vivas mas naturais: aumenta as cores apagadas sem exagerar as fortes. Bom para comida e produtos.",
            LookRecipe(contrast = 0.12f, vibrance = 0.35f, whiteRoll = 0.3f)),
        Look("noite_neon", "Noite Neon", "Sombras frias e luzes em ciano e magenta mais intensas. Para cidade à noite.",
            LookRecipe(contrast = 0.2f, saturation = 1.1f, temperature = -0.15f, bands = listOf(HueBand(MAGENTA, saturation = 0.25f), HueBand(CYAN, saturation = 0.25f), HueBand(ORANGE, hueShiftDeg = -6f)), shadowTone = floatArrayOf(-0.01f, 0f, 0.035f))),
        Look("verao", "Verão", "Quente, claro e alegre. Para praia, piscina e dias de sol.",
            LookRecipe(exposure = 0.12f, contrast = 0.08f, saturation = 1.12f, temperature = 0.25f, whiteRoll = 0.4f, bands = listOf(HueBand(CYAN, saturation = 0.15f)))),
        Look("inverno", "Inverno", "Frio, limpo e um pouco menos saturado, com brancos claros. Para dias nublados e cenas calmas.",
            LookRecipe(exposure = 0.06f, contrast = 0.05f, saturation = 0.85f, temperature = -0.25f, whiteRoll = 0.4f)),
        Look("vintage_70", "Vintage 70", "Pretos desbotados, um tom amarelo-esverdeado e azuis apagados, como fotos antigas de revelação.",
            LookRecipe(contrast = -0.1f, blackLift = 0.07f, saturation = 0.85f, temperature = 0.12f, tint = -0.15f, bands = listOf(HueBand(BLUE, saturation = -0.35f), HueBand(YELLOW, saturation = 0.1f)), highlightTone = floatArrayOf(0.02f, 0.02f, -0.02f))),
        Look("pb_classico", "P&B Clássico", "Preto e branco com contraste firme e céu escurecido, como com filtro vermelho na lente.",
            LookRecipe(contrast = 0.25f, whiteRoll = 0.3f, mono = floatArrayOf(0.5f, 0.42f, 0.08f))),
        Look("pb_suave", "P&B Suave", "Preto e branco macio, com pretos levantados. Para retratos e cenas delicadas.",
            LookRecipe(contrast = -0.1f, blackLift = 0.05f, whiteRoll = 0.6f, mono = floatArrayOf(0.3f, 0.6f, 0.1f))),
        Look("sepia", "Sépia", "Monocromático quente, de foto antiga.",
            LookRecipe(contrast = 0.05f, blackLift = 0.04f, mono = floatArrayOf(0.35f, 0.55f, 0.1f), monoTone = floatArrayOf(0.12f, 0.04f, -0.08f))),
    )

    fun byId(id: String): Look? = all.firstOrNull { it.id == id }
}
