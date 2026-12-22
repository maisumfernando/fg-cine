package com.fgcine.feature.video.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.capabilities.options.ZoomModel
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconBack
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgRuler
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.turned
import com.fgcine.feature.video.CameraFrames
import com.fgcine.feature.video.CameraLayout
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.ProParam
import com.fgcine.feature.video.ProScale
import com.fgcine.feature.video.ProScales
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Adjusting { ZOOM_STOPS, ZOOM_RULER, PRO }

/**
 * A linha entre a imagem e os modos: os botões de zoom, a régua do zoom ou a régua do controle Pro aberto. Um de cada
 * vez, sempre no mesmo lugar.
 * @param zoomRuler zero é fechada; cada número novo a mantém aberta por mais um tempo.
 * @param visible some enquanto outro painel ocupa este lugar.
 */
@Composable
internal fun AdjustZone(state: CameraState, viewModel: CameraViewModel, frames: CameraFrames, turn: Float, param: ProParam?, zoomRuler: Int, visible: Boolean, onZoomRuler: (Boolean) -> Unit) {
    val zooms = state.zoomModel.max > state.zoomModel.min && !state.macroActive
    LaunchedEffect(zoomRuler) {
        if (zoomRuler > 0) {
            delay(RULER_REST_MS)
            onZoomRuler(false)
        }
    }
    val showing = when {
        param != null && state.mode == CameraMode.PRO -> Adjusting.PRO
        zoomRuler > 0 && zooms -> Adjusting.ZOOM_RULER
        else -> Adjusting.ZOOM_STOPS
    }
    // As réguas são mais altas que a linha dos botões. Fora da imagem, usam também a folga que há embaixo.
    val stops = frames.zoomTop + CameraLayout.ZOOM
    val bottom = if (frames.zoomOnImage) stops else minOf(stops + RULER_DROP, (if (state.mode.hasStrip) frames.stripTop else frames.carouselTop) - 2f)
    // De um modo para outro a linha muda de altura: ela desliza até lá, em vez de pular.
    val settled by animateFloatAsState(bottom, FgMotion.snappy(), label = "altura do ajuste")
    AnimatedVisibility(
        visible,
        Modifier.fillMaxWidth().offset { IntOffset(0, (settled - ZONE_HEIGHT).dp.roundToPx()) }.height(ZONE_HEIGHT.dp),
        enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade(140)),
    ) {
        // O dedo que começa em cima dos botões já anda com o zoom: a régua aparece embaixo dele, sem precisar soltar e pegar de novo.
        val slides = zooms && showing != Adjusting.PRO
        Box(Modifier.fillMaxSize().then(if (slides) Modifier.zoomDrag(state, viewModel) { onZoomRuler(true) } else Modifier), contentAlignment = Alignment.BottomCenter) {
            AnimatedContent(
                showing,
                transitionSpec = { (fadeIn(FgMotion.fade(160)) + scaleIn(FgMotion.snappy(), 0.94f)) togetherWith (fadeOut(FgMotion.fade(120)) + scaleOut(FgMotion.fade(120), 0.96f)) using SizeTransform(clip = false) },
                contentAlignment = Alignment.BottomCenter,
                label = "ajuste",
            ) { which ->
                when (which) {
                    Adjusting.ZOOM_STOPS -> Box(Modifier.padding(bottom = (bottom - stops).coerceAtLeast(0f).dp)) { ZoomStops(state, viewModel, turn, frames.zoomOnImage) { onZoomRuler(true) } }
                    Adjusting.ZOOM_RULER -> ZoomRuler(state, viewModel, turn, frames.zoomOnImage) { onZoomRuler(true) }
                    Adjusting.PRO -> ProRuler(state, viewModel, param ?: ProParam.ISO, turn, frames.zoomOnImage)
                }
            }
        }
    }
}

/** Uma placa atrás de algo que está sobre a imagem; fora dela, o preto da tela basta. */
private fun Modifier.plate(onImage: Boolean): Modifier = if (onImage) clip(FgShapes.Large).background(FgColors.Glass) else this

/** Arrastar de lado muda o zoom na velocidade do dedo; solto com embalo, ele ainda corre um pouco. */
@Composable
private fun Modifier.zoomDrag(state: CameraState, viewModel: CameraViewModel, onTouched: () -> Unit): Modifier {
    val touched by rememberUpdatedState(onTouched)
    val model by rememberUpdatedState(state.zoomModel)
    val scope = rememberCoroutineScope()
    return pointerInput(Unit) {
        val whole = ZOOM_SPACING.toPx() * ZOOM_STEPS
        var fling: Job? = null
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            fling?.cancel()
            var over = 0f
            // Se foi a régua que pegou o gesto, ou se era só um toque num botão, isto não acontece.
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { pointer, slop ->
                pointer.consume()
                over = slop
            } ?: return@awaitEachGesture
            val tracker = VelocityTracker()
            var at = model.position(viewModel.zoomShown.value)
            fun move(delta: Float) {
                at = (at - delta / whole).coerceIn(0f, 1f)
                touched()
                viewModel.slideZoom(at)
            }
            move(over)
            horizontalDrag(start.id) { pointer ->
                tracker.addPosition(pointer.uptimeMillis, pointer.position)
                move(pointer.positionChange().x)
                pointer.consume()
            }
            val speed = -tracker.calculateVelocity().x / whole
            fling = scope.launch {
                AnimationState(at, speed.coerceIn(-0.8f, 0.8f)).animateDecay(exponentialDecay(frictionMultiplier = 2.2f, absVelocityThreshold = 0.004f)) {
                    touched()
                    viewModel.slideZoom(value.coerceIn(0f, 1f))
                }
            }
        }
    }
}

/** Os botões das lentes, com a macro ao lado. O escolhido cresce e mostra o zoom exato. */
@Composable
private fun ZoomStops(state: CameraState, viewModel: CameraViewModel, turn: Float, onImage: Boolean, onRuler: () -> Unit) {
    val shown by viewModel.zoomShown.collectAsStateWithLifecycle()
    val model = state.zoomModel
    val macro = state.macroLens != null && !state.isFront && (state.mode == CameraMode.FOTO || state.mode == CameraMode.VIDEO || state.mode == CameraMode.PRO)
    Row(Modifier.height(CameraLayout.ZOOM.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (macro) {
            FgIconButton(
                FgIcons.Flower, HelpIds.LENS_MACRO, if (state.macroActive) "Sair da macro" else "Macro", viewModel::toggleMacro,
                active = state.macroActive, size = 40.dp, back = if (onImage) FgIconBack.GLASS else FgIconBack.SOLID, rotation = turn,
            )
        }
        if (model.max > model.min && model.stops.isNotEmpty()) {
            val chosen = if (state.macroActive) -1 else model.stopFor(state.zoom)
            Row(
                Modifier
                    .height(CameraLayout.ZOOM.dp)
                    .clip(CircleShape)
                    .background(if (onImage) FgColors.Glass else FgColors.Card)
                    .padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                model.stops.forEachIndexed { index, stop ->
                    val active = index == chosen
                    val reachable = stop.zoom >= state.zoomFloor - 0.01f
                    val size by animateDpAsState(if (active) 38.dp else 30.dp, FgMotion.snappy(), label = "lente")
                    Box(
                        Modifier
                            .size(44.dp)
                            .semantics {
                                contentDescription = "Zoom ${ZoomModel.label(stop.zoom)}"
                                selected = active
                            }
                            .fgControl(HelpIds.VIDEO_LENS) { if (active && abs(state.zoom - stop.zoom) < 0.02f) onRuler() else viewModel.chooseStop(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(size).clip(CircleShape).background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent))
                        Text(
                            if (active) ZoomModel.label(shown) else ZoomModel.label(stop.zoom).removeSuffix("×"),
                            style = FgType.Tiny.copy(color = if (active) FgColors.Amber else FgColors.TextPrimary, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.alpha(if (reachable) 1f else 0.4f).turned(turn),
                        )
                    }
                }
            }
        }
    }
}

/** A régua do zoom, do mais aberto ao mais fechado, com as lentes marcadas. */
@Composable
private fun ZoomRuler(state: CameraState, viewModel: CameraViewModel, turn: Float, onImage: Boolean, onTouched: () -> Unit) {
    val model = state.zoomModel
    val stopAt = remember(model) { model.stops.associate { (model.position(it.zoom) * ZOOM_STEPS).roundToInt() to it.zoom } }
    val shown by viewModel.zoomShown.collectAsStateWithLifecycle()
    val position = model.position(shown) * ZOOM_STEPS
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).plate(onImage).padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(ZoomModel.label(shown), style = FgType.Label.copy(color = FgColors.Amber, fontWeight = FontWeight.SemiBold), modifier = Modifier.turned(if (turn % 180f == 0f) turn else 0f))
        FgRuler(
            count = ZOOM_STEPS + 1,
            index = position.roundToInt(),
            mark = { i -> stopAt[i]?.let { ZoomModel.label(it).removeSuffix("×") } },
            onChange = { i ->
                onTouched()
                // Em cima de uma lente, o zoom é exatamente o dela.
                viewModel.setZoom(stopAt[i] ?: model.atPosition(i / ZOOM_STEPS.toFloat()))
            },
            value = position,
            onMove = { at ->
                onTouched()
                viewModel.slideZoom(at / ZOOM_STEPS)
            },
            description = "Zoom",
            valueText = ZoomModel.label(shown),
            helpId = HelpIds.CAMERA_ZOOM,
            spacing = ZOOM_SPACING,
            labelTurn = turn,
        )
    }
}

/** A régua de um controle Pro, com o botão que o devolve ao automático. */
@Composable
private fun ProRuler(state: CameraState, viewModel: CameraViewModel, param: ProParam, turn: Float, onImage: Boolean) {
    val offer = state.offer
    val manual = state.manual
    val automatic = ProScales.isAutomatic(param, manual)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).plate(onImage).padding(start = 6.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(48.dp)
                .semantics { contentDescription = if (param == ProParam.EV) "Zerar" else "Automático" }
                .fgControl(param.helpId) { viewModel.updateManual { ProScales.toAutomatic(param, it) } },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (automatic) FgColors.AmberSoft else FgColors.CardHigh), contentAlignment = Alignment.Center) {
                Text(
                    if (param == ProParam.EV) "0" else "Auto",
                    style = FgType.Tiny.copy(color = if (automatic) FgColors.Amber else FgColors.TextPrimary, fontWeight = FontWeight.SemiBold),
                    maxLines = 1, softWrap = false, modifier = Modifier.turned(turn),
                )
            }
        }
        Box(Modifier.weight(1f)) {
            // No automático, a régua parte do que a câmera está usando agora.
            val live by viewModel.telemetry.collectAsStateWithLifecycle()
            when (param) {
                ProParam.ISO -> {
                    val scale = remember(offer.isoRange) { ProScales.iso(offer.isoRange ?: 100..3_200) }
                    Ruler(scale, manual.iso?.let { ProScales.nearestIso(scale, it) } ?: -1, ProScales.nearestIso(scale, live.iso), param, turn) { i -> viewModel.updateManual { it.copy(iso = scale.values[i]) } }
                }
                ProParam.OBTURADOR -> {
                    val fps = state.settings.fps.takeIf { !state.photoCapture }
                    val scale = remember(offer.exposureRangeNs, fps) { ProScales.shutter(offer.exposureRangeNs ?: 100_000L..250_000_000L, fps) }
                    Ruler(scale, manual.exposureNs?.let { ProScales.nearest(scale, it) } ?: -1, ProScales.nearest(scale, live.exposureNs), param, turn) { i -> viewModel.updateManual { it.copy(exposureNs = scale.values[i]) } }
                }
                ProParam.EV -> {
                    val scale = remember(offer.evRange, offer.evStep) { ProScales.ev(offer.evRange, offer.evStep) }
                    Ruler(scale, scale.values.indexOf(manual.evSteps), scale.values.indexOf(0).coerceAtLeast(0), param, turn) { i -> viewModel.updateManual { it.copy(evSteps = scale.values[i]) } }
                }
                ProParam.BRANCO -> {
                    val scale = ProScales.white
                    Ruler(scale, manual.kelvin?.let { k -> scale.values.indexOfFirst { it >= k } } ?: -1, scale.values.indexOf(5_500), param, turn) { i -> viewModel.updateManual { it.copy(kelvin = scale.values[i]) } }
                }
                ProParam.FOCO -> {
                    val scale = remember(offer.nearestFocus) { ProScales.focus(offer.nearestFocus) }
                    Ruler(scale, manual.focusDiopters?.let { ProScales.nearestFocus(scale, it) } ?: -1, 0, param, turn) { i -> viewModel.updateManual { it.copy(focusDiopters = scale.values[i]) } }
                }
            }
        }
    }
}

@Composable
private fun <T> Ruler(scale: ProScale<T>, index: Int, resting: Int, param: ProParam, turn: Float, onChange: (Int) -> Unit) {
    FgRuler(
        count = scale.size,
        index = index,
        mark = { scale.marks[it] },
        onChange = onChange,
        description = param.label,
        valueText = if (index >= 0) scale.label(index) else "Automático",
        helpId = param.helpId,
        resting = resting,
        // O obturador tem os nomes mais compridos ("1/4000"), um a cada três traços: eles precisam caber lado a lado.
        spacing = if (scale.size > 60) 8.dp else if (param == ProParam.OBTURADOR || param == ProParam.ISO) 14.5.dp else 12.dp,
        labelTurn = turn,
    )
}

internal val ProParam.helpId: String
    get() = when (this) {
        ProParam.ISO -> HelpIds.PRO_ISO
        ProParam.OBTURADOR -> HelpIds.PRO_SHUTTER
        ProParam.EV -> HelpIds.PRO_EV
        ProParam.BRANCO -> HelpIds.PRO_WB
        ProParam.FOCO -> HelpIds.PRO_FOCUS
    }

private const val ZONE_HEIGHT = 96f
private const val RULER_DROP = 16f
private const val ZOOM_STEPS = 120
private val ZOOM_SPACING = 8.dp
private const val RULER_REST_MS = 1_800L
