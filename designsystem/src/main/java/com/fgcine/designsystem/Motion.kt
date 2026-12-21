package com.fgcine.designsystem

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset

/**
 * O movimento do app: molas em vez de tempos fixos, para tudo parecer ter peso e responder ao toque.
 * Os mesmos valores em todo lugar dão a sensação de um sistema só.
 */
object FgMotion {
    /** Respostas a toque: rápidas e com um pequeno balanço. */
    fun <T> snappy(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)

    /** Painéis e folhas: firmes, sem balanço exagerado. */
    fun <T> sheet(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow)

    /** Indicadores que deslizam (segmentados, carrossel de modos). */
    fun <T> slide(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)

    val sheetOffset = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow, visibilityThreshold = IntOffset(1, 1))

    fun <T> fade(millis: Int = 220): FiniteAnimationSpec<T> = tween(millis, easing = FastOutSlowInEasing)

    const val PRESSED_SCALE = 0.94f
}

/**
 * Pisca trocando de estado duas vezes por período. Uma animação infinita faz a tela inteira ser
 * redesenhada a cada quadro (60 vezes por segundo) enquanto grava, e isso esquenta o aparelho.
 */
@Composable
fun rememberBlink(periodMs: Long = 1_400L): State<Boolean> {
    val on = remember { mutableStateOf(true) }
    LaunchedEffect(periodMs) {
        while (true) {
            delay(periodMs / 2)
            on.value = !on.value
        }
    }
    return on
}

/** Encolhe um pouco enquanto o dedo está em cima, e volta com mola: o toque se sente. */
fun Modifier.pressScale(interaction: InteractionSource, pressed: Float = FgMotion.PRESSED_SCALE): Modifier = composed {
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) pressed else 1f, FgMotion.snappy(), label = "pressionado")
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
