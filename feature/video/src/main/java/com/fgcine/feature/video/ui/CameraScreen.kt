package com.fgcine.feature.video.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.color.Look
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgAsk
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FixedChrome
import com.fgcine.designsystem.LocalQuiet
import com.fgcine.designsystem.RotatedFrame
import com.fgcine.designsystem.rememberFgHaptics
import com.fgcine.feature.video.Area
import com.fgcine.feature.video.CameraLayout
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.DisplayModes
import com.fgcine.feature.video.NoticeAction
import com.fgcine.feature.video.ProParam
import com.fgcine.feature.video.TvState

/** O que a câmera abre fora dela. Quem monta o app decide para onde cada uma leva. */
class CameraNav(
    val openProbe: () -> Unit,
    val openDiagnostics: () -> Unit,
    val openGallery: () -> Unit,
    val openScripts: () -> Unit,
    /** A miniatura da última captura: abre a galeria já nela, em tela cheia. */
    val openLatest: () -> Unit,
    val requestPermissions: () -> Unit,
    val toggleHelp: () -> Unit,
    /** Os ajustes do teleprompter, que são de outro módulo. */
    val openPrompterSettings: () -> Unit,
    /** A partir do Android 17, falar com aparelhos da casa pede uma permissão. Com ela dada, faz o que foi pedido. */
    val useLocalNetwork: (then: () -> Unit) -> Unit,
)

/** Coloca algo num retângulo calculado pelo [CameraLayout]. */
internal fun Modifier.at(area: Area): Modifier = offset(area.left.dp, area.top.dp).size(area.width.dp, area.height.dp)

/** O que o teleprompter precisa saber da câmera para se desenhar no lugar certo. */
class PrompterSpace(val image: Area, val band: Float, val visibleBottom: Float)

/**
 * A câmera: imagem, modos, disparador e ajustes.
 * @param prompter o teleprompter, desenhado sobre a imagem no modo dele, já no quadro girado com o celular.
 */
@Composable
fun CameraScreen(viewModel: CameraViewModel, helpMode: Boolean, nav: CameraNav, prompter: @Composable BoxScope.(PrompterSpace) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val orientation by viewModel.orientation.collectAsStateWithLifecycle()
    val tv by viewModel.tv.state.collectAsStateWithLifecycle()
    KeepCameraAlive(viewModel, resting = state.standby)
    MatchDisplayToCamera(state)
    StopHaptics(state.recording)

    val turn by animateFloatAsState(-orientation.toFloat(), FgMotion.snappy(), label = "giro dos ícones")
    var param by rememberSaveable { mutableStateOf<ProParam?>(null) }
    var zoomRuler by remember { mutableIntStateOf(0) }
    var erasing by remember { mutableStateOf<Look?>(null) }
    LaunchedEffect(state.mode) { param = null }

    CompositionLocalProvider(LocalQuiet provides (state.recording && !state.paused)) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(FgColors.Black)
                // Observa todo toque sem consumir: é o que mantém a câmera fora do descanso.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            viewModel.touch()
                        }
                    }
                },
        ) {
            val density = LocalDensity.current
            val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
            val cutout = with(density) { WindowInsets.displayCutout.getTop(density).toDp().value }
            val strip = state.mode.hasStrip
            val frames = remember(maxWidth, maxHeight, bottomInset, cutout, state.viewAspect, strip) {
                CameraLayout.of(maxWidth.value, maxHeight.value, bottomInset, cutout, state.viewAspect, strip)
            }
            val width = maxWidth.value

            Viewfinder(state, viewModel, frames, orientation, onPinch = { zoomRuler++ })
            RotatedFrame(orientation, Modifier.at(frames.image)) {
                ImageOverlays(state, viewModel, nav, frames, helpMode, prompter)
            }

            ControlsBackdrop(frames, width, state)
            val looksOpen = state.panel == CameraPanel.LOOKS
            FixedChrome {
                TopBand(state, tv, turn, frames, viewModel, Modifier.fillMaxWidth().height(frames.band.dp))
                AdjustZone(state, viewModel, frames, turn, param, zoomRuler, visible = !looksOpen, onZoomRuler = { zoomRuler = if (it) zoomRuler + 1 else 0 })
                if (strip) ModeStrip(state, viewModel, turn, param, { param = if (param == it) null else it }, Modifier.at(Area(0f, frames.stripTop, width, CameraLayout.STRIP)))
                ModeCarousel(
                    state.modes,
                    state.mode,
                    enabled = !state.busy,
                    onSelect = viewModel::setMode,
                    onBlocked = { viewModel.showNotice(state.busyText("trocar de modo")) },
                    modifier = Modifier.at(Area(0f, frames.carouselTop, width, CameraLayout.CAROUSEL)),
                )
                ShutterRow(state, viewModel, nav, turn, Modifier.at(Area(0f, frames.shutterTop, width, frames.shutterHeight)))

                // O painel de looks toma o lugar dos controles, da faixa do modo para baixo: nada aparece cortado atrás dele,
                // e a imagem fica à vista para julgar a cor.
                val deckTop = minOf(if (strip) frames.stripTop else frames.carouselTop - LOOKS_RISE, maxHeight.value - bottomInset - LOOKS_HEIGHT)
                AnimatedVisibility(
                    looksOpen,
                    Modifier.at(Area(0f, deckTop, width, maxHeight.value - deckTop)),
                    enter = slideInVertically(FgMotion.sheetOffset) { it } + fadeIn(FgMotion.fade()),
                    exit = slideOutVertically(FgMotion.sheetOffset) { it } + fadeOut(FgMotion.fade()),
                ) { LooksDeck(state, viewModel, orientation, bottomInset) { erasing = it } }
            }

            RotatedFrame(orientation, Modifier.fillMaxSize()) {
                Panels(state, tv, viewModel, nav, helpMode)
                FgAsk(
                    erasing != null, "Apagar “${erasing?.name.orEmpty()}”?", "O look importado sai do app. As fotos e os vídeos já feitos com ele não mudam.", "Apagar",
                    onConfirm = {
                        erasing?.let { viewModel.deleteLook(it.id) }
                        erasing = null
                    },
                    onDismiss = { erasing = null }, helpId = HelpIds.VIDEO_LOOK_IMPORT, danger = true,
                )
            }

            state.search?.let { search -> RotatedFrame(orientation, Modifier.fillMaxSize()) { SearchScreen(search, viewModel::cancelSearch) } }
            AnimatedVisibility(state.screenFlash, enter = fadeIn(tween(60)), exit = fadeOut(tween(160))) { SelfieLight() }
            AnimatedVisibility(state.screenDark, enter = fadeIn(tween(400)), exit = fadeOut(tween(200))) {
                RotatedFrame(orientation, Modifier.fillMaxSize()) { DarkScreen(viewModel) }
            }
            AnimatedVisibility(state.standby, enter = fadeIn(tween(500)), exit = fadeOut(tween(200))) {
                RotatedFrame(orientation, Modifier.fillMaxSize()) { StandbyScreen(viewModel) }
            }
            if (state.permissionsChecked && !state.hasCameraPermission) {
                RotatedFrame(orientation, Modifier.fillMaxSize()) { PermissionScreen(nav.requestPermissions) }
            }

            // O botão Voltar nunca encerra uma gravação nem sai do app no meio de alguma coisa. O último que estiver
            // valendo é o que responde.
            BackHandler(enabled = helpMode) { nav.toggleHelp() }
            BackHandler(enabled = param != null) { param = null }
            BackHandler(enabled = state.recording) { viewModel.showNotice("Pare a gravação antes de sair.") }
            BackHandler(enabled = state.lightRunning) { viewModel.shutter() }
            BackHandler(enabled = state.screenDark) { viewModel.setScreenDark(false) }
            BackHandler(enabled = state.countdown > 0) { viewModel.cancelTimer() }
            BackHandler(enabled = state.search != null) { viewModel.cancelSearch() }
            BackHandler(enabled = state.panel != CameraPanel.NONE && state.panel != CameraPanel.SETTINGS) { viewModel.closePanel() }
            BackHandler(enabled = erasing != null) { erasing = null }
        }
    }
}

/** Quanto o painel de looks sobe além dos controles, para as miniaturas respirarem, e o menos que ele precisa ter. */
private const val LOOKS_RISE = 24f
private const val LOOKS_HEIGHT = 176f

/** Os modos com uma faixa própria de controles logo acima do carrossel. */
internal val CameraMode.hasStrip: Boolean
    get() = this == CameraMode.PRO || this == CameraMode.LUZ || this == CameraMode.LENTA || this == CameraMode.LAPSO || this == CameraMode.RETRATO

/** O preto atrás dos controles. Onde a imagem passa por baixo deles, some aos poucos. */
@Composable
private fun ControlsBackdrop(frames: com.fgcine.feature.video.CameraFrames, width: Float, state: CameraState) {
    // Por cima da imagem, um escurecido leve deixa os ícones legíveis até num céu claro.
    if (frames.image.top < 1f) {
        Box(
            Modifier.at(Area(frames.image.left, 0f, frames.image.width, frames.band + 32f))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xCC000000), Color(0x99000000), Color.Transparent))),
        )
    }
    val top = if (state.mode.hasStrip) frames.stripTop else frames.carouselTop
    if (frames.image.bottom > top) {
        Box(Modifier.at(Area(0f, top - 28f, width, 28f)).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
        Box(Modifier.at(Area(0f, top, width, frames.image.bottom - top)).background(Color(0x99000000)))
    }
}

/** Os painéis que cobrem a tela, cada um no quadro girado com o celular. */
@Composable
private fun BoxScope.Panels(state: CameraState, tv: TvState, viewModel: CameraViewModel, nav: CameraNav, helpMode: Boolean) {
    QuickPanel(state, tv, viewModel, nav, helpMode, visible = state.panel == CameraPanel.QUICK)
    FormatPanel(state, viewModel, visible = state.panel == CameraPanel.FORMATS)
    SoundPanel(state, viewModel, visible = state.panel == CameraPanel.SOUND)
    TvPanel(tv, viewModel, nav, visible = state.panel == CameraPanel.TV)
    AnimatedVisibility(
        state.panel == CameraPanel.SETTINGS,
        enter = slideInVertically(FgMotion.sheetOffset) { it / 8 } + fadeIn(FgMotion.fade()),
        exit = slideOutVertically(FgMotion.sheetOffset) { it / 8 } + fadeOut(FgMotion.fade()),
    ) { Box(Modifier.fillMaxSize()) { SettingsScreen(state, viewModel, nav) } }
}

/**
 * A câmera abre com a tela e fecha com ela. Enquanto o visor está aberto, a tela não apaga; com a câmera em descanso, o
 * celular pode apagá-la como sempre.
 */
@Composable
private fun KeepCameraAlive(viewModel: CameraViewModel, resting: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onForeground()
                Lifecycle.Event.ON_STOP -> viewModel.onBackground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            viewModel.onBackground()
        }
    }
    DisposableEffect(resting) {
        view.keepScreenOn = !resting
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Tela a 120 Hz gasta bateria e esquenta à toa: parado, o visor fica perto de 60; gravando, no mínimo possível. Em
 * qualquer caso, numa taxa múltipla da câmera, para o movimento não tremer.
 */
@Composable
private fun MatchDisplayToCamera(state: CameraState) {
    val activity = LocalActivity.current
    val cameraFps = if (state.photoCapture || state.slow) PREVIEW_FPS else state.settings.fps
    LaunchedEffect(state.recording, cameraFps) {
        val window = activity?.window ?: return@LaunchedEffect
        val display = if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
        val modes = display?.supportedModes.orEmpty().map { it.modeId to it.refreshRate }
        val minHz = if (state.recording) maxOf(cameraFps, MIN_RECORDING_HZ).toFloat() else IDLE_HZ
        window.attributes = window.attributes.apply { preferredDisplayModeId = DisplayModes.forCamera(modes, cameraFps, minHz) ?: 0 }
    }
}

/** A vibração de parar toca depois que a gravação fechou: antes disso, ela entraria no fim do som do vídeo. */
@Composable
private fun StopHaptics(recording: Boolean) {
    val haptics = rememberFgHaptics()
    var before by remember { mutableStateOf(false) }
    LaunchedEffect(recording) {
        if (before && !recording) haptics.recordStop()
        before = recording
    }
}

/** Para onde leva um toque no aviso. */
internal fun act(action: NoticeAction, viewModel: CameraViewModel, nav: CameraNav) {
    when (action) {
        NoticeAction.OPEN_LATEST -> nav.openLatest()
        NoticeAction.ALLOW -> nav.requestPermissions()
        NoticeAction.OPEN_FORMATS -> viewModel.open(CameraPanel.FORMATS)
    }
}

private const val PREVIEW_FPS = 30
private const val IDLE_HZ = 60f
private const val MIN_RECORDING_HZ = 30
