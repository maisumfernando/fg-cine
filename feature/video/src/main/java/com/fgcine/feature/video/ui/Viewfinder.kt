package com.fgcine.feature.video.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.turnFor
import com.fgcine.feature.video.CameraFrames
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.FocusState
import com.fgcine.feature.video.ProScales
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * A imagem da câmera e o que se faz com o dedo nela: tocar foca, segurar trava, dois dedos dão zoom, arrastar para cima
 * clareia (com o foco num ponto) e para o lado troca de modo.
 */
@Composable
internal fun Viewfinder(state: CameraState, viewModel: CameraViewModel, frames: CameraFrames, orientation: Int, onPinch: () -> Unit) {
    var point by remember { mutableStateOf<Offset?>(null) }
    var touches by remember { mutableIntStateOf(0) }
    var frame by remember { mutableStateOf(IntSize.Zero) }
    val turn = turnFor(orientation)
    val latest by rememberUpdatedState(state)
    val latestTurn by rememberUpdatedState(turn)
    val pinched by rememberUpdatedState(onPinch)
    // O ponto vale enquanto a câmera estiver presa nele.
    LaunchedEffect(state.focus) { if (state.focus == FocusState.FOLLOWING) point = null }

    val flash = remember { Animatable(0f) }
    LaunchedEffect(state.exposureTicks) {
        if (state.exposureTicks > 0) {
            // Um piscar para o preto, como o de um obturador: branco ofusca à noite.
            flash.snapTo(1f)
            flash.animateTo(0f, tween(180))
        }
    }

    Box(Modifier.at(frames.image).onSizeChanged { frame = it }.cornerMask(if (frames.image.top < 1f) 0f else 12f)) {
        AndroidView(
            modifier = Modifier.fillMaxSize().semantics { contentDescription = "Imagem da câmera" },
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = viewModel.onPreviewSurface(holder.surface)
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) = viewModel.onPreviewSurface(null)
                    })
                }
            },
        )
        if (state.settings.grid) Thirds()
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { at ->
                            if (latest.countdown > 0) {
                                viewModel.cancelTimer()
                                return@detectTapGestures
                            }
                            point = at
                            touches++
                            viewModel.focusAt(at.x / size.width, at.y / size.height)
                        },
                        onLongPress = { at ->
                            point = at
                            touches++
                            viewModel.toggleLock(at.x / size.width, at.y / size.height)
                        },
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var travelled = Offset.Zero
                        var intent = Drag.UNDECIDED
                        var carried = 0f
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers >= 2) {
                                intent = Drag.PINCH
                                val zoom = event.calculateZoom()
                                if (zoom != 1f) {
                                    viewModel.pinch(zoom)
                                    pinched()
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                                continue
                            }
                            if (fingers != 1 || intent == Drag.PINCH || intent == Drag.DONE) continue
                            val pan = event.calculatePan()
                            travelled += pan
                            // "Para cima" é o de quem segura o celular: em pé, o alto da tela; deitado, um dos lados.
                            fun up(d: Offset) = when (latestTurn) {
                                90 -> d.x
                                -90 -> -d.x
                                180 -> d.y
                                else -> -d.y
                            }
                            val range = latest.offer.evRange
                            if (intent == Drag.UNDECIDED && travelled.getDistance() > viewConfiguration.touchSlop) {
                                val alongUp = abs(up(travelled)) >= travelled.getDistance() * 0.7f
                                intent = when {
                                    alongUp && point != null && latest.focus != FocusState.FOLLOWING && range.first != range.last -> Drag.LIGHT
                                    abs(travelled.x) > abs(travelled.y) * 1.4f -> Drag.MODE
                                    else -> Drag.DONE
                                }
                            }
                            if (intent == Drag.LIGHT) {
                                val stepPx = LIGHT_TRAVEL.toPx() / maxOf(abs(range.first), abs(range.last), 1)
                                carried += up(pan) / stepPx
                                val whole = carried.toInt()
                                if (whole != 0) {
                                    carried -= whole
                                    viewModel.setExposureSteps(latest.exposureSteps + whole)
                                }
                                touches++
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (intent == Drag.MODE && abs(travelled.x) > MODE_TRAVEL.toPx()) {
                                intent = Drag.DONE
                                val next = CameraMode.entries.getOrNull(latest.mode.ordinal + if (travelled.x < 0) 1 else -1)
                                if (next != null && !latest.busy) viewModel.setMode(next)
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            point?.let { at -> if (state.focus != FocusState.FOLLOWING) FocusMark(at, state, touches, turn, frame) }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = flash.value }.background(Color.Black))
        if (state.recording) Tally(state.paused)
    }
}

private enum class Drag { UNDECIDED, PINCH, LIGHT, MODE, DONE }

/** Quanto o dedo anda para ir do zero ao máximo da exposição. */
private val LIGHT_TRAVEL = 170.dp
private val MODE_TRAVEL = 56.dp

/** Cantos arredondados desenhados por cima: a imagem da câmera é uma camada à parte, que não aceita recorte. */
private fun Modifier.cornerMask(radius: Float): Modifier = if (radius <= 0f) this else drawWithContent {
    drawContent()
    val r = radius.dp.toPx()
    val mask = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(androidx.compose.ui.geometry.Rect(-1f, -1f, size.width + 1f, size.height + 1f))
        addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
    }
    drawPath(mask, FgColors.Black)
}

/** A borda da gravação: dá para ver de longe se está gravando. */
@Composable
private fun Tally(paused: Boolean) {
    val color = if (paused) FgColors.Amber else FgColors.RecRed
    Canvas(Modifier.fillMaxSize()) {
        val line = 2.dp.toPx()
        drawRect(color, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), style = Stroke(line))
    }
}

@Composable
private fun Thirds() {
    Canvas(Modifier.fillMaxSize()) {
        val line = Color.White.copy(alpha = 0.38f)
        for (i in 1..2) {
            drawLine(line, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1.dp.toPx())
            drawLine(line, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1.dp.toPx())
        }
    }
}

/**
 * O ponto de foco: quatro cantos que fecham em volta do toque, e o sol ao lado, que sobe e desce com a exposição. Fica
 * discreto depois de um tempo, mas não some: enquanto está ali, a câmera está presa naquele ponto.
 */
@Composable
private fun FocusMark(point: Offset, state: CameraState, touches: Int, turn: Int, frame: IntSize) {
    val density = LocalDensity.current
    var fresh by remember { mutableStateOf(true) }
    LaunchedEffect(touches) {
        fresh = true
        delay(MARK_FRESH_MS)
        fresh = false
    }
    val locked = state.focus == FocusState.LOCKED
    val alpha by animateFloatAsState(if (fresh || locked) 1f else 0.5f, FgMotion.fade(400), label = "presença")
    val color = if (locked) FgColors.Amber else Color.White
    val steps = state.exposureSteps
    val range = state.offer.evRange
    val span = maxOf(abs(range.first), abs(range.last), 1)
    // Do lado direito de quem olha; perto da borda direita, passa para o esquerdo.
    val across = when (turn) {
        90 -> if (frame.height > 0) point.y / frame.height else 0f
        -90 -> if (frame.height > 0) 1f - point.y / frame.height else 0f
        180 -> if (frame.width > 0) 1f - point.x / frame.width else 0f
        else -> if (frame.width > 0) point.x / frame.width else 0f
    }
    val side = if (across > 0.7f) -1f else 1f
    Box(
        Modifier
            .offset(with(density) { point.x.toDp() } - MARK_BOX / 2, with(density) { point.y.toDp() } - MARK_BOX / 2)
            .size(MARK_BOX)
            .graphicsLayer {
                rotationZ = turn.toFloat()
                this.alpha = alpha
            },
        contentAlignment = Alignment.Center,
    ) {
        key(point) {
            val closing = remember { Animatable(1.35f) }
            LaunchedEffect(Unit) { closing.animateTo(1f, FgMotion.snappy()) }
            Canvas(Modifier.size(72.dp).graphicsLayer { scaleX = closing.value; scaleY = closing.value }) {
                val line = 1.75.dp.toPx()
                val arm = 16.dp.toPx()
                val r = 8.dp.toPx()
                for (x in listOf(0f, 1f)) for (y in listOf(0f, 1f)) {
                    val sx = if (x == 0f) 1 else -1
                    val sy = if (y == 0f) 1 else -1
                    val cx = size.width * x
                    val cy = size.height * y
                    val corner = Path().apply {
                        moveTo(cx, cy + sy * arm)
                        lineTo(cx, cy + sy * r)
                        quadraticTo(cx, cy, cx + sx * r, cy)
                        lineTo(cx + sx * arm, cy)
                    }
                    drawPath(corner, color, style = Stroke(line, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
            }
        }
        if (locked) Icon(FgIcons.Lock, "Foco e luz travados", tint = FgColors.Amber, modifier = Modifier.size(18.dp))
        if (range.first != range.last) {
            val level by animateFloatAsState((steps.toFloat() / span).coerceIn(-1f, 1f), FgMotion.snappy(), label = "luz")
            val sun = if (steps == 0) Color.White else FgColors.Amber
            Canvas(Modifier.offset(x = 56.dp * side).size(2.dp, SUN_TRACK)) {
                val gap = 15.dp.toPx()
                val center = size.height / 2 - (size.height / 2 - gap) * level
                drawRect(sun.copy(alpha = 0.6f), Offset.Zero, Size(size.width, (center - gap).coerceAtLeast(0f)))
                drawRect(sun.copy(alpha = 0.6f), Offset(0f, center + gap), Size(size.width, (size.height - center - gap).coerceAtLeast(0f)))
            }
            Icon(FgIcons.Sun, "Luz", tint = sun, modifier = Modifier.offset(x = 56.dp * side, y = -(SUN_TRACK / 2 - 15.dp) * level).size(22.dp))
            if (steps != 0) {
                Text(
                    ProScales.evLabel(steps, state.offer.evStep),
                    style = FgType.Mono.copy(color = FgColors.Amber, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.offset(x = 56.dp * side, y = SUN_TRACK / 2 + 12.dp),
                )
            }
        }
    }
}

private val MARK_BOX = 170.dp
private val SUN_TRACK = 112.dp
private const val MARK_FRESH_MS = 2_600L
