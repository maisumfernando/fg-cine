package com.fgcine.feature.video.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fadingEdges
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.rememberFgHaptics
import com.fgcine.feature.video.CameraMode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Os modos numa fita só, com o escolhido sempre no meio. Dá para tocar num nome ou arrastar a fita; nas pontas os nomes
 * somem aos poucos, para ficar claro que há mais.
 */
@Composable
internal fun ModeCarousel(modes: List<CameraMode>, selected: CameraMode, enabled: Boolean, onSelect: (CameraMode) -> Unit, onBlocked: () -> Unit, modifier: Modifier) {
    val here = modes.indexOf(selected).coerceAtLeast(0)
    val scope = rememberCoroutineScope()
    val haptics = rememberFgHaptics()
    val position = remember { Animatable(here.toFloat()) }
    var centers by remember { mutableStateOf(FloatArray(0)) }
    var dragging by remember { mutableStateOf(false) }
    val choose by rememberUpdatedState(onSelect)
    LaunchedEffect(here) { if (!dragging) position.animateTo(here.toFloat(), FgMotion.slide()) }

    fun dragBy(pixels: Float) {
        if (centers.size < 2) return
        // Quanto vale um pixel depende da distância entre os dois nomes em volta: a fita anda junto com o dedo.
        val at = floor(position.value).toInt().coerceIn(0, modes.size - 2)
        val gap = (centers[at + 1] - centers[at]).coerceAtLeast(1f)
        val next = (position.value - pixels / gap).coerceIn(-0.35f, modes.size - 0.65f)
        if (next.roundToInt() != position.value.roundToInt()) haptics.tick()
        // Já, e não no próximo quadro: dois movimentos no mesmo quadro partiriam do mesmo lugar e um deles se perderia.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { position.snapTo(next) }
    }

    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .fadingEdges(start = 48.dp, end = 48.dp)
            .clipToBounds()
            .draggable(
                rememberDraggableState { dragBy(it) },
                Orientation.Horizontal,
                enabled = enabled,
                onDragStarted = { dragging = true },
                onDragStopped = { velocity ->
                    dragging = false
                    val pushed = position.value - velocity / FLING_PER_MODE
                    val target = pushed.roundToInt().coerceIn(0, modes.size - 1).coerceIn(position.value.roundToInt() - 2, position.value.roundToInt() + 2)
                    scope.launch { position.animateTo(target.toFloat(), FgMotion.slide()) }
                    if (target != here) choose(modes[target])
                },
            ),
    ) {
        Layout(
            content = {
                modes.forEachIndexed { index, mode ->
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .semantics { this.selected = mode == selected }
                            .fgControl(HelpIds.MODE_CAROUSEL, role = Role.Tab) { if (enabled) onSelect(mode) else onBlocked() }
                            .padding(horizontal = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val near = (1f - abs(position.value - index)).coerceIn(0f, 1f)
                        Text(mode.label, style = FgType.Mode.copy(color = lerp(FgColors.TextPrimary, FgColors.Amber, near)), maxLines = 1, softWrap = false)
                    }
                }
            },
        ) { measurables, constraints ->
            val placeables = measurables.map { it.measure(Constraints(maxHeight = constraints.maxHeight, minHeight = constraints.maxHeight)) }
            val middles = FloatArray(placeables.size)
            var x = 0
            placeables.forEachIndexed { i, placeable ->
                middles[i] = x + placeable.width / 2f
                x += placeable.width
            }
            if (!middles.contentEquals(centers)) centers = middles
            layout(constraints.maxWidth, constraints.maxHeight) {
                val at = position.value
                val low = floor(at).toInt().coerceIn(0, middles.size - 1)
                val high = (low + 1).coerceAtMost(middles.size - 1)
                // Além das pontas, a fita ainda cede um pouco sob o dedo.
                val overshoot = at - at.coerceIn(0f, middles.size - 1f)
                val center = middles[low] + (middles[high] - middles[low]) * (at - low).coerceIn(0f, 1f) + overshoot * EDGE_GIVE.toPx()
                var left = (constraints.maxWidth / 2f - center).roundToInt()
                placeables.forEach { placeable ->
                    placeable.placeRelative(left, 0)
                    left += placeable.width
                }
            }
        }
    }
}

/** A velocidade do dedo, em pixels por segundo, que vale um modo a mais. */
private const val FLING_PER_MODE = 2_600f
private val EDGE_GIVE = 60.dp
