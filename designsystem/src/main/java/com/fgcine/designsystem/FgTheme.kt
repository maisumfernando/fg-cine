package com.fgcine.designsystem

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Paleta do FG Cine: preto em volta do visor, superfícies de vidro escuro em camadas, âmbar para o que
 * está ativo e vermelho só para gravação (seção 7.2).
 */
object FgColors {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF0B0B0D)
    val Card = Color(0xFF17171A)
    val CardHigh = Color(0xFF232327)
    val Glass = Color(0xA6131315)
    val GlassLight = Color(0x2EFFFFFF)
    val Scrim = Color(0x99000000)
    val Amber = Color(0xFFFFB547)
    val AmberSoft = Color(0x33FFB547)
    val RecRed = Color(0xFFFF3B30)
    val Green = Color(0xFF30D158)
    val Blue = Color(0xFF64A8FF)
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFF9D9DA4)
    val TextTertiary = Color(0xFF66666D)
    val Hairline = Color(0x1FFFFFFF)
}

/** Fontes livres da seção 7.2: Inter nos textos, JetBrains Mono nos números do HUD. */
object FgFonts {
    private fun inter(weight: FontWeight) =
        Font(R.font.inter, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

    private fun mono(weight: FontWeight) =
        Font(R.font.jetbrains_mono, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

    val Inter = FontFamily(inter(FontWeight.Normal), inter(FontWeight.Medium), inter(FontWeight.SemiBold), inter(FontWeight.Bold))
    val Mono = FontFamily(mono(FontWeight.Normal), mono(FontWeight.SemiBold))
}

object FgType {
    /** Números do HUD: largura fixa para não "pularem". */
    val Mono = TextStyle(fontFamily = FgFonts.Mono, fontSize = 13.sp, color = FgColors.TextSecondary)
    val Display = TextStyle(fontFamily = FgFonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp, color = FgColors.TextPrimary)
    val Title = TextStyle(fontFamily = FgFonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = FgColors.TextPrimary)
    val Section = TextStyle(fontFamily = FgFonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = FgColors.TextPrimary)
    val Body = TextStyle(fontFamily = FgFonts.Inter, fontSize = 15.sp, lineHeight = 22.sp, color = FgColors.TextPrimary)
    val Label = TextStyle(fontFamily = FgFonts.Inter, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = FgColors.TextPrimary)
    val Secondary = TextStyle(fontFamily = FgFonts.Inter, fontSize = 13.sp, lineHeight = 19.sp, color = FgColors.TextSecondary)
    val Caption = TextStyle(fontFamily = FgFonts.Inter, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.6.sp, color = FgColors.TextTertiary)
    val Mode = TextStyle(fontFamily = FgFonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 1.2.sp)
}

@Composable
fun FgTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = FgColors.Amber,
            onPrimary = FgColors.Black,
            background = FgColors.Black,
            surface = FgColors.Surface,
            onBackground = FgColors.TextPrimary,
            onSurface = FgColors.TextPrimary,
            error = FgColors.RecRed,
        ),
        typography = Typography(),
    ) {
        CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = FgFonts.Inter), content = content)
    }
}
