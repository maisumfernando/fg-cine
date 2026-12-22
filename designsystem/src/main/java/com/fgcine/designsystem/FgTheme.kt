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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * As cores do FG Cine. Preto em volta da imagem; superfícies em três alturas. Cada cor de destaque tem um sentido só:
 * âmbar é o que está escolhido ou ligado, vermelho é gravação ou apagar, verde é certo.
 */
object FgColors {
    val Black = Color(0xFF000000)

    /** O fundo das páginas. */
    val Surface = Color(0xFF0D0D0F)

    /** Um grupo de ajustes sobre a página. */
    val Card = Color(0xFF19191C)

    /** Um controle sobre o cartão. */
    val CardHigh = Color(0xFF29292E)

    /** O que está escolhido dentro de um controle. */
    val Raised = Color(0xFF3B3B42)

    /** Sobre a imagem da câmera: escuro o bastante para ler em cima de um céu branco. */
    val Glass = Color(0xB8101012)
    val Scrim = Color(0x99000000)
    val Hairline = Color(0x1AFFFFFF)
    val Amber = Color(0xFFFFB547)
    val AmberSoft = Color(0x29FFB547)
    val RecRed = Color(0xFFFF4539)
    val Green = Color(0xFF34C759)
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFFB2B2BA)
    val TextTertiary = Color(0xFF8B8B94)
}

/** As medidas que se repetem. Tudo encosta nas mesmas margens. */
object FgSpace {
    /** Da borda da tela ao conteúdo, nas páginas e nas folhas. */
    val Page = 20.dp

    /** Da borda da tela ao conteúdo, na câmera. */
    val Camera = 16.dp

    /** Entre grupos. */
    val Group = 24.dp

    /** O menor alvo de toque. */
    val Touch = 48.dp
}

/** Inter nos textos; JetBrains Mono só no tempo e nas medidas, que mudam sem parar e não podem pular de lugar. */
object FgFonts {
    private fun inter(weight: FontWeight) =
        Font(R.font.inter, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

    private fun mono(weight: FontWeight) =
        Font(R.font.jetbrains_mono, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

    val Inter = FontFamily(inter(FontWeight.Normal), inter(FontWeight.Medium), inter(FontWeight.SemiBold), inter(FontWeight.Bold))
    val Mono = FontFamily(mono(FontWeight.Normal), mono(FontWeight.Medium), mono(FontWeight.SemiBold))
}

object FgType {
    private val base = TextStyle(fontFamily = FgFonts.Inter, color = FgColors.TextPrimary)

    /** Título de página. */
    val Display = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.4).sp)

    /** Título de folha e de cartão de aviso. */
    val Title = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp)

    /** Título de grupo. */
    val Section = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
    val Body = base.copy(fontSize = 15.sp, lineHeight = 22.sp)
    val Label = base.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
    val Secondary = base.copy(fontSize = 13.sp, lineHeight = 18.sp, color = FgColors.TextSecondary)
    val Caption = base.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, color = FgColors.TextTertiary)

    /** O nome dos modos no carrossel. */
    val Mode = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp)

    /** Rótulos curtos sob ícones e números. */
    val Tiny = base.copy(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, color = FgColors.TextSecondary)

    /** Tempo de gravação e medidas. */
    val Mono = TextStyle(fontFamily = FgFonts.Mono, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp, color = FgColors.TextPrimary)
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
        CompositionLocalProvider(LocalTextStyle provides FgType.Body, content = content)
    }
}
