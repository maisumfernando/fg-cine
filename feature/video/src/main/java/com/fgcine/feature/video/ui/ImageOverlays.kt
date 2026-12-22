package com.fgcine.feature.video.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.LocalTurn
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.rememberBlink
import com.fgcine.feature.video.CameraFrames
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraTelemetry
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.Clocks
import com.fgcine.feature.video.Notice
import com.fgcine.feature.video.NoticeKind
import com.fgcine.feature.video.ProScales
import com.fgcine.feature.video.VoiceHeard
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * As margens da parte livre da imagem, no quadro de quem segura o celular.
 * @param top o que a faixa de cima cobre, com a tela em pé.
 * @param bottom o que os controles de baixo cobrem, com a tela em pé.
 */
internal fun freePadding(turn: Int, top: Float, bottom: Float, side: Float = 0f): PaddingValues = when (turn) {
    90 -> PaddingValues(start = top.dp, top = side.dp, end = bottom.dp, bottom = side.dp)
    -90 -> PaddingValues(start = bottom.dp, top = side.dp, end = top.dp, bottom = side.dp)
    180 -> PaddingValues(start = side.dp, top = bottom.dp, end = side.dp, bottom = top.dp)
    else -> PaddingValues(start = side.dp, top = top.dp, end = side.dp, bottom = bottom.dp)
}

/**
 * O que aparece sobre a imagem. Tudo entra numa coluna só, de cima para baixo: um elemento novo empurra os outros em
 * vez de cair em cima deles.
 */
@Composable
internal fun BoxScope.ImageOverlays(state: CameraState, viewModel: CameraViewModel, nav: CameraNav, frames: CameraFrames, helpMode: Boolean, prompter: @Composable BoxScope.(PrompterSpace) -> Unit) {
    val turn = LocalTurn.current
    val controls = if (frames.zoomOnImage) frames.image.bottom - frames.zoomTop + 6f else 0f
    val hidden = frames.hiddenTop
    if (state.mode == CameraMode.PROMPTER) prompter(PrompterSpace(frames.image, frames.band, frames.zoomTop.takeIf { frames.zoomOnImage } ?: frames.visibleBottom))

    Box(Modifier.fillMaxSize().padding(freePadding(turn, hidden, controls))) {
        if (state.settings.level) LevelLine(viewModel, Modifier.align(Alignment.Center))
        Column(
            // No teleprompter, o texto ocupa o alto da imagem: os avisos ficam embaixo dele.
            Modifier.align(if (state.mode == CameraMode.PROMPTER) Alignment.BottomCenter else Alignment.TopCenter).fillMaxWidth().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusPill(state, viewModel)
            HelpBanner(helpMode, nav.toggleHelp)
            VoicePill(state.voiceHeard)
            NoticeCard(state.notice, viewModel, nav)
            if (state.mode != CameraMode.PROMPTER) Instruments(state, viewModel)
        }
        Countdown(state.countdown, Modifier.align(Alignment.Center))
        CameraProblem(state.cameraProblem.takeIf { !state.opening && !state.standby && state.hasCameraPermission }, viewModel::retryCamera, Modifier.align(Alignment.Center))
        OpeningPill(state.opening && state.hasCameraPermission && !state.standby && state.search == null, Modifier.align(Alignment.Center))
    }
}

/** O estado da câmera numa pílula: o tempo gravando, o nível do som antes de gravar, ou o que o modo precisa dizer. */
@Composable
private fun StatusPill(state: CameraState, viewModel: CameraViewModel) {
    val hint = rememberHint(state)
    // A dica que está saindo de cena sai com o texto dela, e não vazia.
    val lastHint = remember { arrayOf("") }
    if (hint != null) lastHint[0] = hint
    val kind = when {
        state.recording -> Pill.RECORDING
        state.lightRunning -> Pill.LIGHT
        state.burstCount > 0 -> Pill.BURST
        state.nightProgress != null -> Pill.NIGHT
        hint != null -> Pill.HINT
        meterVisible(state) -> Pill.METER
        else -> Pill.NONE
    }
    AnimatedContent(
        kind,
        transitionSpec = { (fadeIn(FgMotion.fade()) + scaleIn(FgMotion.snappy(), 0.9f)) togetherWith fadeOut(FgMotion.fade(120)) },
        contentAlignment = Alignment.TopCenter,
        label = "estado",
    ) { shown ->
        when (shown) {
            Pill.RECORDING -> RecordingPill(state, viewModel)
            Pill.LIGHT -> Plate { Dot(FgColors.Amber); Text(Clocks.counter(state.lightElapsedMs), style = CLOCK) }
            Pill.BURST -> Plate { Text(if (state.burstCount == 1) "1 foto" else "${state.burstCount} fotos", style = CLOCK) }
            Pill.NIGHT -> Plate { Text("Segure firme", style = FgType.Label) }
            Pill.HINT -> Plate { Text(hint ?: lastHint[0], style = FgType.Secondary.copy(color = FgColors.TextPrimary), textAlign = TextAlign.Center) }
            Pill.METER -> MeterPill(viewModel) { viewModel.open(CameraPanel.SOUND) }
            Pill.NONE -> Spacer(Modifier.size(1.dp))
        }
    }
}

private enum class Pill { NONE, METER, HINT, RECORDING, LIGHT, BURST, NIGHT }

private val CLOCK = FgType.Mono.copy(fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)

private fun meterVisible(state: CameraState): Boolean =
    state.ready && state.settings.soundMeter && state.hasAudioPermission && !state.photoCapture && !state.lapse && !state.slow && state.mode != CameraMode.PROMPTER

/** O que o modo precisa dizer: por alguns segundos ao entrar nele, ou enquanto for preciso. */
@Composable
private fun rememberHint(state: CameraState): String? {
    val text = when (state.mode) {
        CameraMode.LUZ -> state.lightScene.hint
        CameraMode.NOITE -> "Segure firme ou apoie o celular."
        CameraMode.LAPSO -> lapseHint(state.settings.lapseSpeed)
        CameraMode.LENTA -> {
            val chosen = state.offer.slow.firstOrNull { it.fps == state.settings.slowFps } ?: state.offer.slow.firstOrNull()
            if (chosen == null) "Esta câmera não faz câmera lenta." else "O vídeo toca ${chosen.factor} vezes mais devagar."
        }
        CameraMode.RETRATO -> if (state.seesPerson) null else "Aponte para uma pessoa."
        else -> null
    }
    var fresh by remember { mutableStateOf(true) }
    LaunchedEffect(text) {
        fresh = true
        delay(HINT_MS)
        fresh = false
    }
    val stays = state.mode == CameraMode.RETRATO || state.mode == CameraMode.LENTA && state.offer.slow.isEmpty() && state.ready
    return text?.takeIf { fresh || stays }
}

internal fun lapseHint(speed: Int): String {
    val seconds = 3_600 / speed
    return "Uma hora vira ${if (seconds >= 60) "${(seconds / 60f).roundToInt()} min" else "$seconds s"} de vídeo."
}

@Composable
private fun Plate(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier.clip(CircleShape).background(FgColors.Glass).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun Dot(color: Color, blinks: Boolean = true) {
    val on by rememberBlink()
    Box(Modifier.size(9.dp).alpha(if (!blinks || on) 1f else 0.25f).clip(CircleShape).background(color))
}

@Composable
private fun RecordingPill(state: CameraState, viewModel: CameraViewModel) {
    val live by viewModel.telemetry.collectAsStateWithLifecycle()
    Plate(Modifier.semantics { contentDescription = if (state.paused) "Gravação pausada" else "Gravando" }) {
        Dot(if (state.paused) FgColors.Amber else FgColors.RecRed, blinks = !state.paused)
        Text(Clocks.counter(live.elapsedMs), style = CLOCK.copy(color = if (state.paused) FgColors.Amber else FgColors.TextPrimary))
        when {
            state.paused -> Text("Pausado", style = FgType.Secondary.copy(color = FgColors.Amber))
            state.lapse || state.slow -> Text("vídeo ${Clocks.counter(live.fileMs)}", style = FgType.Secondary)
            state.hasAudioPermission -> Meter(live.peakLeft, live.peakRight)
            else -> Text("sem som", style = FgType.Secondary)
        }
        // A câmera está entregando menos do que o pedido: isso fica à vista enquanto durar.
        if (live.fpsIsLow && live.realFps > 0 && !state.paused) {
            Text("${live.realFps.roundToInt()} de ${state.settings.fps} fps", style = FgType.Secondary.copy(color = FgColors.Amber), maxLines = 1, softWrap = false)
        }
    }
}

/** O nível do som antes de gravar. Toque abre os ajustes de som. */
@Composable
private fun MeterPill(viewModel: CameraViewModel, onOpen: () -> Unit) {
    val live by viewModel.telemetry.collectAsStateWithLifecycle()
    Plate(Modifier.semantics { contentDescription = "Nível do som" }.fgControl(HelpIds.VIDEO_HUD_AUDIO, onClick = onOpen)) {
        Icon(FgIcons.Mic, null, tint = FgColors.TextPrimary, modifier = Modifier.size(15.dp))
        Meter(live.peakLeft, live.peakRight)
    }
}

/** Dois canais. Verde é bom, âmbar está alto, vermelho estourou. */
@Composable
private fun Meter(left: Float, right: Float) {
    val l by animateFloatAsState(loudness(left), FgMotion.fade(90), label = "esquerdo")
    val r by animateFloatAsState(loudness(right), FgMotion.fade(90), label = "direito")
    Canvas(Modifier.size(76.dp, 11.dp)) {
        val line = 3.5.dp.toPx()
        val cells = 19
        val gap = 1.dp.toPx()
        val cell = (size.width - gap * (cells - 1)) / cells
        listOf(l to 1.dp.toPx(), r to size.height - line - 1.dp.toPx()).forEach { (level, y) ->
            for (i in 0 until cells) {
                val at = (i + 1f) / cells
                val on = at <= level + 0.001f
                val color = if (at > 0.94f) FgColors.RecRed else if (at > 0.78f) FgColors.Amber else FgColors.Green
                drawRoundRect(if (on) color else Color.White.copy(alpha = 0.22f), Offset(i * (cell + gap), y), Size(cell, line), CornerRadius(1.dp.toPx()))
            }
        }
    }
}

/** Do pico linear para a escala do ouvido: −50 dB é nada, 0 dB é o limite. */
private fun loudness(peak: Float): Float = if (peak <= 0.0001f) 0f else ((20f * kotlin.math.log10(peak) + 50f) / 50f).coerceIn(0f, 1f)

/** Enquanto o modo ajuda está ligado, todo toque explica: isso precisa estar escrito, com a saída ao lado. */
@Composable
private fun HelpBanner(visible: Boolean, onClose: () -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(FgMotion.fade()) + expandVertically(FgMotion.snappy()), exit = fadeOut(FgMotion.fade()) + shrinkVertically(FgMotion.snappy())) {
        Row(
            Modifier.widthIn(max = 380.dp).clip(FgShapes.Medium).background(NOTICE_BACK).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(FgIcons.Help, null, tint = FgColors.Amber, modifier = Modifier.size(18.dp))
            Text("Toque num controle para saber o que ele faz.", style = FgType.Secondary.copy(color = FgColors.TextPrimary), modifier = Modifier.weight(1f, fill = false))
            FgIconButton(FgIcons.Close, HelpIds.VIDEO_HELP_MODE, "Sair do modo ajuda", onClose, ignoresHelpMode = true)
        }
    }
}

/** O comando de voz que o app entendeu. */
@Composable
private fun VoicePill(heard: VoiceHeard?) {
    var shown by remember { mutableStateOf<VoiceHeard?>(null) }
    LaunchedEffect(heard) {
        if (heard == null || System.currentTimeMillis() - heard.atMs > VOICE_FRESH_MS) return@LaunchedEffect
        shown = heard
        delay(VOICE_MS)
        shown = null
    }
    val last = remember { arrayOfNulls<VoiceHeard>(1) }
    shown?.let { last[0] = it }
    AnimatedVisibility(shown != null, enter = fadeIn(FgMotion.fade()) + expandVertically(FgMotion.snappy()), exit = fadeOut(FgMotion.fade()) + shrinkVertically(FgMotion.snappy())) {
        val what = last[0] ?: return@AnimatedVisibility
        Plate {
            Icon(if (what.done) FgIcons.Check else FgIcons.Close, null, tint = if (what.done) FgColors.Green else FgColors.TextSecondary, modifier = Modifier.size(16.dp))
            Text(what.label.replaceFirstChar { it.uppercase() }, style = FgType.Label)
        }
    }
}

/**
 * O aviso da vez. Uma informação sai sozinha depois do tempo de ler. Um problema fica, com o X à vista, até um toque ou
 * até a pessoa seguir para outra coisa.
 */
@Composable
private fun NoticeCard(notice: Notice?, viewModel: CameraViewModel, nav: CameraNav) {
    LaunchedEffect(notice?.id) {
        if (notice != null) {
            delay(notice.showForMs)
            if (notice.sticky) viewModel.noticeRead(notice.id) else viewModel.dismissNotice(notice.id)
        }
    }
    val last = remember { arrayOfNulls<Notice>(1) }
    if (notice != null) last[0] = notice
    AnimatedVisibility(notice != null, enter = fadeIn(FgMotion.fade()) + expandVertically(FgMotion.snappy()), exit = fadeOut(FgMotion.fade()) + shrinkVertically(FgMotion.snappy())) {
        val shown = last[0] ?: return@AnimatedVisibility
        // Num aviso longo, o botão vai para baixo do texto: ao lado, ele espremeria as linhas.
        val long = shown.text.length > LONG_NOTICE
        val action: @Composable () -> Unit = {
            shown.action?.let { action ->
                FgButton(
                    action.label, HelpIds.VIDEO_MESSAGE,
                    {
                        viewModel.dismissNotice(shown.id)
                        act(action, viewModel, nav)
                    },
                    style = FgButtonStyle.QUIET, compact = true,
                )
            }
        }
        Row(
            Modifier
                .widthIn(max = 380.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f) { viewModel.dismissNotice(shown.id) }
                .clip(FgShapes.Medium)
                .background(NOTICE_BACK)
                .padding(start = 14.dp, end = if (shown.action != null && !shown.sticky) 4.dp else 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val (icon, color) = when (shown.kind) {
                NoticeKind.INFO -> FgIcons.Info to FgColors.TextSecondary
                NoticeKind.DONE -> FgIcons.Check to FgColors.Green
                NoticeKind.WARN -> FgIcons.Warning to FgColors.Amber
            }
            Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(shown.text, style = FgType.Secondary.copy(color = FgColors.TextPrimary), modifier = Modifier.padding(vertical = 6.dp))
                if (long && shown.action != null) Box(Modifier.offset(x = (-14).dp)) { action() }
            }
            if (!long) action()
            if (shown.sticky) Icon(FgIcons.Close, "Fechar o aviso", tint = FgColors.TextSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

/** O histograma à esquerda e as medidas à direita, abaixo dos avisos. */
@Composable
private fun Instruments(state: CameraState, viewModel: CameraViewModel) {
    val bins by viewModel.histogram.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.Top) {
        bins?.let { Histogram(it) }
        Spacer(Modifier.weight(1f))
        if (state.settings.technicalData) TechnicalData(state, viewModel)
    }
}

@Composable
private fun Histogram(bins: IntArray) {
    Canvas(Modifier.size(104.dp, 58.dp).clip(FgShapes.Small).background(FgColors.Glass).padding(6.dp).semantics { contentDescription = "Histograma" }) {
        val top = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        val step = size.width / (bins.size - 1).coerceAtLeast(1)
        val path = Path().apply {
            moveTo(0f, size.height)
            bins.forEachIndexed { i, n -> lineTo(i * step, size.height * (1f - n / top)) }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, Color.White.copy(alpha = 0.85f))
        // Um palito vermelho na ponta diz que há luz ou sombra perdida.
        val total = bins.sum().coerceAtLeast(1)
        if (bins.last() > total * CLIPPED) drawRect(FgColors.RecRed, Offset(size.width - 2.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
        if (bins.first() > total * CLIPPED) drawRect(FgColors.RecRed, Offset.Zero, Size(2.dp.toPx(), size.height))
    }
}

/** As medidas com nome: nada de siglas para decifrar. */
@Composable
private fun TechnicalData(state: CameraState, viewModel: CameraViewModel) {
    val live by viewModel.telemetry.collectAsStateWithLifecycle()
    Column(Modifier.clip(FgShapes.Small).background(FgColors.Glass).padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((name, value, warns) in measures(state, live)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(name, style = FgType.Tiny, modifier = Modifier.widthIn(min = 58.dp))
                Text(value, style = FgType.Mono.copy(fontSize = 11.sp, lineHeight = 14.sp, color = if (warns) FgColors.Amber else FgColors.TextPrimary))
            }
        }
    }
}

private fun measures(state: CameraState, live: CameraTelemetry): List<Triple<String, String, Boolean>> = buildList {
    if (live.realFps > 0) add(Triple("Quadros", "%.1f/s".format(Locale.ROOT, live.realFps).replace('.', ','), live.fpsIsLow))
    live.iso?.let { add(Triple("ISO", "$it", false)) }
    live.exposureNs?.let { add(Triple("Obturador", ProScales.shutterLabel(it), false)) }
    live.vitals.batteryPercent?.let { add(Triple("Bateria", "$it%" + if (live.vitals.charging) " +" else "", it <= 15)) }
    live.vitals.batteryTempC?.let { add(Triple("Calor", "${it.roundToInt()} °C", live.vitals.thermalStatus >= 3)) }
    if (!state.photoCapture && live.remainingSeconds >= 0) add(Triple("Cabem", Clocks.remaining(live.remainingSeconds), live.remainingSeconds < 600))
    if (state.recording && live.gaps > 0) add(Triple("Saltos", "${live.gaps}", true))
}

/** O horizonte: duas pontas fixas e uma linha que gira. Reto, tudo fica verde. */
@Composable
private fun LevelLine(viewModel: CameraViewModel, modifier: Modifier) {
    val reading by viewModel.level.collectAsStateWithLifecycle()
    if (reading.flat) return
    val roll by animateFloatAsState(reading.rollDegrees, FgMotion.fade(120), label = "inclinação")
    val straight = abs(roll) < 0.8f
    val color = if (straight) FgColors.Green else Color.White
    Box(modifier.size(200.dp, 40.dp).semantics { contentDescription = "Nível" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val y = size.height / 2
            val line = 1.5.dp.toPx()
            drawLine(color.copy(alpha = 0.8f), Offset(0f, y), Offset(30.dp.toPx(), y), line)
            drawLine(color.copy(alpha = 0.8f), Offset(size.width - 30.dp.toPx(), y), Offset(size.width, y), line)
        }
        Canvas(Modifier.size(128.dp, 2.dp).graphicsLayer { rotationZ = -roll }) { drawRoundRect(color, cornerRadius = CornerRadius(1.dp.toPx())) }
    }
}

@Composable
private fun Countdown(seconds: Int, modifier: Modifier) {
    AnimatedContent(
        seconds, modifier,
        transitionSpec = { (fadeIn(FgMotion.fade(120)) + scaleIn(FgMotion.snappy(), 1.4f)) togetherWith fadeOut(FgMotion.fade(160)) },
        contentAlignment = Alignment.Center,
        label = "contagem",
    ) { left ->
        if (left > 0) {
            Box(Modifier.size(132.dp).clip(CircleShape).background(FgColors.Glass).semantics { liveRegion = LiveRegionMode.Assertive }, contentAlignment = Alignment.Center) {
                Text("$left", style = FgType.Display.copy(fontSize = 68.sp, lineHeight = 76.sp))
            }
        }
    }
}

/** A câmera não abriu: o motivo e a saída, no lugar da imagem que falta. */
@Composable
private fun CameraProblem(problem: String?, onRetry: () -> Unit, modifier: Modifier) {
    val last = remember { arrayOf("") }
    if (problem != null) last[0] = problem
    AnimatedVisibility(problem != null, modifier, enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade())) {
        Column(
            Modifier.widthIn(max = 340.dp).padding(horizontal = 24.dp).clip(FgShapes.Large).background(NOTICE_BACK).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(FgIcons.Warning, null, tint = FgColors.Amber, modifier = Modifier.size(28.dp))
            Text("A câmera não abriu", style = FgType.Title, textAlign = TextAlign.Center)
            Text(last[0], style = FgType.Body.copy(color = FgColors.TextSecondary), textAlign = TextAlign.Center)
            FgButton("Tentar de novo", HelpIds.VIDEO_MESSAGE, onRetry, Modifier.padding(top = 6.dp), style = FgButtonStyle.PRIMARY)
        }
    }
}

/** Só aparece se a câmera demorar: na troca comum, a imagem desfocada já diz que está mudando. */
@Composable
private fun OpeningPill(opening: Boolean, modifier: Modifier) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(opening) {
        late = false
        if (opening) {
            delay(OPENING_MS)
            late = true
        }
    }
    AnimatedVisibility(late, modifier, enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade())) { Plate { Text("Abrindo a câmera…", style = FgType.Label) } }
}

private val NOTICE_BACK = Color(0xF01C1C20)

/** A partir de quantas letras o botão do aviso vai para baixo do texto. */
private const val LONG_NOTICE = 90
private const val HINT_MS = 4_500L
private const val VOICE_FRESH_MS = 1_500L
private const val VOICE_MS = 1_800L
private const val OPENING_MS = 1_200L

/** Fração dos pontos numa das pontas que já é perda visível. */
private const val CLIPPED = 0.02f
