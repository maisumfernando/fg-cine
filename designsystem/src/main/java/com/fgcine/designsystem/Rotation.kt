package com.fgcine.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints

/**
 * Quanto o conteúdo está girado em relação à tela (0, 90, -90 ou 180). Com o celular deitado, a câmera
 * continua em retrato e o que fica por cima gira: componentes que dependem das bordas da tela (barras
 * do sistema, recorte) usam isto para não aplicar a margem do lado errado.
 */
val LocalTurn = compositionLocalOf { 0 }

/** O giro da interface para o celular nesta orientação: no celular a 90 graus, o conteúdo gira -90. */
fun turnFor(orientation: Int): Int = when (orientation) {
    90 -> -90
    -90, 270 -> 90
    180 -> 180
    else -> 0
}

/**
 * Gira em quartos de volta trocando largura e altura: deitado, o conteúdo é montado num quadro
 * deitado de verdade e ocupa o espaço certo, sem nada se sobrepor.
 */
fun Modifier.quarterTurn(turn: Int): Modifier =
    if (turn == 90 || turn == -90) {
        layout { measurable, constraints ->
            val swapped = Constraints(constraints.minHeight, constraints.maxHeight, constraints.minWidth, constraints.maxWidth)
            val placeable = measurable.measure(swapped)
            layout(placeable.height, placeable.width) {
                placeable.placeWithLayer((placeable.height - placeable.width) / 2, (placeable.width - placeable.height) / 2) { rotationZ = turn.toFloat() }
            }
        }
    } else {
        graphicsLayer { rotationZ = turn.toFloat() }
    }

/**
 * Um quadro que acompanha o celular: em pé fica como está; deitado, vira um quadro deitado. Os ícones giram no lugar; um
 * quadro inteiro girando varreria a tela e passaria por cima de tudo. Ele some, muda de posição e reaparece.
 * @param orientation a do celular (0, 90, -90, 180), a mesma que gira os ícones.
 */
@Composable
fun RotatedFrame(orientation: Int, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val wanted = turnFor(orientation)
    var turn by remember { mutableIntStateOf(wanted) }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(wanted) {
        if (wanted != turn) {
            alpha.animateTo(0f, tween(TURN_OUT_MS))
            turn = wanted
        }
        alpha.animateTo(1f, tween(TURN_IN_MS))
    }
    CompositionLocalProvider(LocalTurn provides turn) {
        Box(modifier.quarterTurn(turn).graphicsLayer { this.alpha = alpha.value }, content = content)
    }
}

private const val TURN_OUT_MS = 110
private const val TURN_IN_MS = 220

/** Gira no lugar, sem mudar o espaço que ocupa: para ícones e textos curtos dentro de um quadrado. */
fun Modifier.turned(degrees: Float): Modifier = if (degrees == 0f) this else graphicsLayer { rotationZ = degrees }
