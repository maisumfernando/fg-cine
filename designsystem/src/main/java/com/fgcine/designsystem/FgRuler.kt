package com.fgcine.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A régua das câmeras de cinema: o valor escolhido fica parado no meio, sob a agulha, e a escala corre com o dedo. Cada
 * traço é um clique que se sente.
 * @param count quantos valores.
 * @param index o valor de agora; negativo quando nenhum está escolhido (automático): a régua mostra [resting].
 * @param mark o nome escrito sob os traços maiores; nulo é um traço pequeno. Um nome que cairia em cima do vizinho não é
 *   escrito.
 * @param onChange chamado a cada traço que passa pela agulha, ainda com o dedo na tela.
 * @param value para um valor contínuo, como o zoom: onde a régua está, entre um traço e outro. Ela mostra este ponto, em vez de
 *   [index], e nada a segura num traço.
 * @param onMove com [value], chamado a cada ponto que o dedo anda, na velocidade dele, e enquanto o embalo dura.
 * @param labelTurn quanto girar os nomes: com o celular deitado, a régua fica no lugar e só eles viram.
 */
@Composable
fun FgRuler(
    count: Int,
    index: Int,
    mark: (Int) -> String?,
    onChange: (Int) -> Unit,
    description: String,
    valueText: String,
    helpId: String,
    modifier: Modifier = Modifier,
    resting: Int = 0,
    spacing: Dp = 11.dp,
    enabled: Boolean = true,
    labelTurn: Float = 0f,
    value: Float? = null,
    onMove: ((Float) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberFgHaptics()
    val quiet by rememberUpdatedState(LocalQuiet.current)
    val change by rememberUpdatedState(onChange)
    val glide by rememberUpdatedState(onMove)
    val requestHelp by rememberUpdatedState(LocalHelpRequest.current)
    val helpMode = LocalHelpMode.current
    val last = (count - 1).coerceAtLeast(0)
    val position = remember { Animatable(value ?: (if (index >= 0) index else resting).coerceIn(0, last).toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer(cacheSize = 48)
    val density = LocalDensity.current
    // De lado, um nome ocupa em altura o que ocupava em largura: a régua cresce para ele caber inteiro.
    val sideways = abs(sin(Math.toRadians(labelTurn.toDouble()))).toFloat()
    val names = (0..last).mapNotNull { i -> mark(i)?.let { i to it } }
    val sizes = remember(names, density.density, density.fontScale) { names.map { (i, text) -> i to measurer.measure(text, FgType.Tiny).size } }
    val tallest = with(density) { (LABEL_TOP + (sizes.maxOfOrNull { it.second.width } ?: 0).toDp() + 2.dp).coerceAtLeast(PLAIN_HEIGHT) }
    val height = PLAIN_HEIGHT + (tallest - PLAIN_HEIGHT) * sideways
    val written = remember(sizes, spacing, sideways > 0.5f) {
        val step = with(density) { spacing.toPx() }
        val gap = with(density) { LABEL_GAP.toPx() }
        val out = HashSet<Int>()
        var free = Float.NEGATIVE_INFINITY
        for ((i, size) in sizes) {
            val half = (if (sideways > 0.5f) size.height else size.width) / 2f
            if (i * step - half < free) continue
            out += i
            free = i * step + half + gap
        }
        out
    }

    fun passed(from: Float, to: Float) {
        val before = from.roundToInt()
        val after = to.roundToInt().coerceIn(0, last)
        if (before == after) return
        // Num valor contínuo, só os nomes se sentem: um clique a cada traço viraria um zumbido.
        if (!quiet && (glide == null || mark(after) != null)) haptics.tick()
        if (glide == null) change(after)
    }

    // O valor mudou por fora (automático, outro botão): a régua acompanha, menos com o dedo nela.
    LaunchedEffect(value, dragging) { if (value != null && !dragging) position.snapTo(value.coerceIn(0f, last.toFloat())) }
    LaunchedEffect(index, resting, count) {
        if (value != null) return@LaunchedEffect
        val target = (if (index >= 0) index else resting).coerceIn(0, last).toFloat()
        if (!dragging && abs(position.value - target) > 0.01f) position.animateTo(target, FgMotion.slide())
    }

    val gestures = if (!enabled) Modifier else Modifier.pointerInput(count, helpMode) {
        if (helpMode) {
            awaitEachGesture {
                awaitFirstDown()
                requestHelp(helpId)
            }
            return@pointerInput
        }
        val step = spacing.toPx()
        var settling: Job? = null
        awaitEachGesture {
            val down = awaitFirstDown()
            settling?.cancel()
            val tracker = VelocityTracker()
            var over = 0f
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { pointer, slop ->
                pointer.consume()
                over = slop
            } ?: return@awaitEachGesture
            dragging = true
            var at = position.value
            fun move(delta: Float) {
                val next = (at - delta / step).coerceIn(-0.4f, last + 0.4f)
                passed(at, next)
                at = next
                glide?.invoke(next.coerceIn(0f, last.toFloat()))
                scope.launch { position.snapTo(next) }
            }
            move(over)
            horizontalDrag(start.id) { pointer ->
                tracker.addPosition(pointer.uptimeMillis, pointer.position)
                move(pointer.positionChange().x)
                pointer.consume()
            }
            val velocity = -tracker.calculateVelocity().x / step
            settling = scope.launch {
                position.snapTo(at.coerceIn(0f, last.toFloat()))
                position.updateBounds(0f, last.toFloat())
                // Solta com embalo e para sempre em cima de um traço.
                var before = position.value
                position.animateDecay(velocity.coerceIn(-90f, 90f), exponentialDecay(frictionMultiplier = 2.2f)) {
                    passed(before, this.value)
                    before = this.value
                    glide?.invoke(before)
                }
                val free = glide
                if (free == null) {
                    position.animateTo(position.value.roundToInt().toFloat(), FgMotion.slide())
                } else {
                    // Parou quase em cima de um nome: fica exatamente nele.
                    val near = (position.value.roundToInt() - 1..position.value.roundToInt() + 1).filter { it in 0..last && mark(it) != null }.minByOrNull { abs(it - position.value) }
                    if (near != null && abs(near - position.value) < 1f) {
                        change(near)
                        position.animateTo(near.toFloat(), FgMotion.slide())
                    }
                }
                position.updateBounds(null, null)
                dragging = false
            }
        }
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                contentDescription = description
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo((if (index >= 0) index else resting).toFloat(), 0f..last.toFloat().coerceAtLeast(1f), (count - 2).coerceAtLeast(0))
                setProgress { wanted ->
                    change(wanted.roundToInt().coerceIn(0, last))
                    true
                }
            }
            .fadingEdges(start = 36.dp, end = 36.dp)
            .then(gestures),
    ) {
        val step = spacing.toPx()
        val now = position.value
        val middle = size.width / 2
        val reach = (middle / step).toInt() + 2
        val automatic = index < 0
        val top = 6.dp.toPx()
        val stroke = 1.5.dp.toPx()
        for (i in (now.toInt() - reach).coerceAtLeast(0)..(now.toInt() + reach).coerceAtMost(last)) {
            val x = middle + (i - now) * step
            val text = mark(i)
            val height = (if (text != null) 16.dp else 9.dp).toPx()
            val near = 1f - (abs(x - middle) / middle).coerceIn(0f, 1f) * 0.55f
            val color = (if (text != null) FgColors.TextPrimary else FgColors.TextTertiary).copy(alpha = near * if (automatic) 0.45f else 1f)
            drawRoundRect(color, Offset(x - stroke / 2, top), Size(stroke, height), CornerRadius(stroke / 2))
            if (text != null && i in written) {
                val layout = measurer.measure(text, FgType.Tiny)
                // Em qualquer posição, o nome começa na mesma altura, logo abaixo do traço.
                val middleY = LABEL_TOP.toPx() + (layout.size.height + sideways * (layout.size.width - layout.size.height)) / 2f
                rotate(labelTurn, Offset(x, middleY)) {
                    drawText(layout, color, Offset(x - layout.size.width / 2f, middleY - layout.size.height / 2f))
                }
            }
        }
        val needle = 2.5.dp.toPx()
        drawRoundRect(if (automatic) FgColors.TextTertiary else FgColors.Amber, Offset(middle - needle / 2, 0f), Size(needle, 26.dp.toPx()), CornerRadius(needle / 2))
    }
}

/** A altura da régua com os nomes de pé, onde eles começam e a menor folga entre dois deles. */
private val PLAIN_HEIGHT = 54.dp
private val LABEL_TOP = 26.dp
private val LABEL_GAP = 4.dp
