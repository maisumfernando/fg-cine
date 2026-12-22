package com.fgcine.designsystem

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role

/** Quem desenha um controle chama isto no toque longo para abrir o cartão de ajuda. */
val LocalHelpRequest = compositionLocalOf<(String) -> Unit> { {} }

/** Modo ajuda: com ele ligado, tocar em um controle explica em vez de executar. */
val LocalHelpMode = compositionLocalOf { false }

/** Durante a gravação, o celular não vibra: o motor entraria no som do vídeo. */
val LocalQuiet = compositionLocalOf { false }

/**
 * Comportamento de todo controle visível: toque executa, toque longo explica, e o controle encolhe um pouco sob o dedo
 * e volta com mola.
 * @param ignoresHelpMode só para o que liga e desliga o próprio modo ajuda, ou fecha o que está aberto.
 * @param enabled desligado, o controle não responde nem encolhe, mas o toque longo ainda explica.
 */
fun Modifier.fgControl(
    helpId: String,
    ignoresHelpMode: Boolean = false,
    pressScale: Float = FgMotion.PRESSED_SCALE,
    enabled: Boolean = true,
    role: Role = Role.Button,
    label: String? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val requestHelp = LocalHelpRequest.current
    val helpMode = LocalHelpMode.current
    val view = LocalView.current
    val quiet = LocalQuiet.current
    val interaction = remember { MutableInteractionSource() }
    this
        .then(if (enabled && pressScale < 1f) Modifier.pressScale(interaction, pressScale) else Modifier)
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            role = role,
            onClickLabel = label,
            onLongClickLabel = "Explicar",
            onClick = {
                if (helpMode && !ignoresHelpMode) {
                    requestHelp(helpId)
                } else if (enabled) {
                    if (!quiet) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick()
                }
            },
            onLongClick = {
                if (!quiet) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                requestHelp(helpId)
            },
        )
}

/**
 * Margens das barras do sistema e do recorte da tela, sem o teclado: a câmera não pode encolher nem mudar de lugar
 * quando o teclado abre numa folha por cima dela.
 */
fun Modifier.systemBarsAndCutoutPadding(): Modifier = composed { windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)) }

/** Vibrações distintas de início e fim de gravação: dá para saber sem olhar a tela. */
class FgHaptics(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    fun recordStart() = play(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))

    fun recordStop() = play(VibrationEffect.createWaveform(longArrayOf(0, 35, 70, 35), -1))

    /** Um clique da régua. */
    fun tick() = play(VibrationEffect.createOneShot(8, 70))

    private fun play(effect: VibrationEffect) {
        runCatching { vibrator?.vibrate(effect) }
    }
}

@Composable
fun rememberFgHaptics(): FgHaptics {
    val context = LocalContext.current
    return remember { FgHaptics(context) }
}

/** Ajuda dos botões genéricos (voltar, entendi). */
const val HELP_BACK = com.fgcine.core.help.HelpIds.GENERAL_BACK
