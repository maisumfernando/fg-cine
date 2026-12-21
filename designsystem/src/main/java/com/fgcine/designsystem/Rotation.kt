package com.fgcine.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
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
fun Modifier.quarterTurn(turn: Int, animatedDegrees: Float = turn.toFloat()): Modifier =
    if (turn == 90 || turn == -90) {
        layout { measurable, constraints ->
            val swapped = Constraints(constraints.minHeight, constraints.maxHeight, constraints.minWidth, constraints.maxWidth)
            val placeable = measurable.measure(swapped)
            layout(placeable.height, placeable.width) {
                placeable.placeWithLayer((placeable.height - placeable.width) / 2, (placeable.width - placeable.height) / 2) { rotationZ = animatedDegrees }
            }
        }
    } else {
        graphicsLayer { rotationZ = animatedDegrees }
    }

/**
 * Um quadro que acompanha o celular: em pé fica como está; deitado, gira e vira um quadro deitado.
 * @param orientation a do celular (0, 90, -90, 180), a mesma que gira os ícones.
 */
@Composable
fun RotatedFrame(orientation: Int, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val turn = turnFor(orientation)
    val degrees by animateFloatAsState(turn.toFloat(), FgMotion.snappy(), label = "giro do quadro")
    CompositionLocalProvider(LocalTurn provides turn) {
        Box(modifier.quarterTurn(turn, degrees), content = content)
    }
}

/** Gira no lugar, sem mudar o espaço que ocupa: para ícones e textos curtos dentro de um quadrado. */
fun Modifier.turned(degrees: Float): Modifier = if (degrees == 0f) this else graphicsLayer { rotationZ = degrees }
