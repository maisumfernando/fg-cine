package com.fgcine.feature.video

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Size
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.audio.MicKind
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalTurn
import com.fgcine.designsystem.RotatedFrame
import com.fgcine.designsystem.SquircleShape
import com.fgcine.designsystem.rememberBlink
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.rememberFgHaptics
import com.fgcine.designsystem.systemBarsAndCutoutPadding
import com.fgcine.designsystem.turnFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** Um aviso fica o tempo de ler: uma base, mais um tanto por letra, até um teto. */
private const val MESSAGE_BASE_MS = 2_500L
private const val MESSAGE_MS_PER_CHAR = 55L
private const val MESSAGE_MAX_MS = 10_000L
private const val FOCUS_RING_MS = 2_400L
private const val ZOOM_BADGE_MS = 1_200L
private const val OPENING_CHIP_DELAY_MS = 350L

/** Quanto o dedo anda para ir do zero ao máximo da compensação de exposição. */
private val EV_TRAVEL = 150.dp
private val GUIDE_BOX = 150.dp
private val GUIDE_SUN = 24.dp
private val GUIDE_TRACK = 104.dp
private const val IDLE_HZ = 60f
private const val MIN_RECORDING_HZ = 30

/** O degradê no alto dos controles de baixo: os avisos podem ficar por cima dele. */
private val CONTROLS_FADE = 20.dp
private const val PHOTO_PREVIEW_FPS = 30

/** O que a tela da câmera abre fora dela. Quem monta o app decide para onde cada uma leva. */
class CameraNav(
    val openProbe: () -> Unit,
    val openDiagnostics: () -> Unit,
    val openGallery: () -> Unit,
    val openScripts: () -> Unit,
    /** A miniatura da última captura: abre a galeria já nela, em tela cheia. */
    val openLatest: () -> Unit = openGallery,
)

/**
 * A câmera (seção 7.3): visor, carrossel de modos, disparador, lentes e ajustes. Modo Foto, Vídeo,
 * Pro e Teleprompter. Tudo com movimento: o que muda, desliza, cresce ou gira com mola.
 * @param prompterOverlay o teleprompter, desenhado sobre o visor no modo PROMPTER.
 * @param prompterBandFraction quanto do alto do visor o texto do teleprompter ocupa: os avisos da câmera vão para baixo dele.
 * @param prompterSideFraction deitado, quanto da largura o texto ocupa do lado da câmera: os avisos ficam do outro lado.
 */
@Composable
fun VideoScreen(
    viewModel: VideoViewModel,
    helpMode: Boolean,
    onToggleHelpMode: () -> Unit,
    nav: CameraNav,
    onRequestPermissions: () -> Unit = {},
    prompterBandFraction: Float = 0.5f,
    prompterSideFraction: Float = 0.6f,
    prompterOverlay: @Composable BoxScope.(recording: Boolean) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val orientation by viewModel.orientation.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    var showLooks by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onForeground()
                Lifecycle.Event.ON_STOP -> viewModel.onBackground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        // A tela não apaga com o visor aberto, principalmente gravando.
        view.keepScreenOn = true
        onDispose {
            lifecycle.removeObserver(observer)
            view.keepScreenOn = false
            viewModel.onBackground()
        }
    }

    // Tela a 120 Hz gasta bateria e esquenta à toa: parado, o visor fica perto de 60; gravando, no mínimo
    // possível. Em qualquer caso, numa taxa múltipla da câmera, para o movimento não tremer.
    val activity = LocalActivity.current
    val cameraFps = if (state.photoCapture) PHOTO_PREVIEW_FPS else state.settings.fps
    LaunchedEffect(state.recording, cameraFps) {
        val window = activity?.window ?: return@LaunchedEffect
        val display = if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
        val modes = display?.supportedModes.orEmpty().map { it.modeId to it.refreshRate }
        val minHz = if (state.recording) maxOf(cameraFps, MIN_RECORDING_HZ).toFloat() else IDLE_HZ
        window.attributes = window.attributes.apply { preferredDisplayModeId = DisplayModes.forCamera(modes, cameraFps, minHz) ?: 0 }
    }

    // Aviso sem problema sai sozinho, para não ficar sobre o visor: fica o tempo de ler. Com problema, fica até um toque.
    LaunchedEffect(state.message, state.messageStays) {
        val message = state.message
        if (message != null && !state.messageStays) {
            delay((MESSAGE_BASE_MS + message.length * MESSAGE_MS_PER_CHAR).coerceAtMost(MESSAGE_MAX_MS))
            viewModel.dismissMessage()
        }
    }
    // Os looks abertos mostram a cena de agora, na posição em que o celular está.
    LaunchedEffect(showLooks, orientation) { if (showLooks) viewModel.loadLookThumbnails() }
    // A vibração de parar toca depois que a gravação fechou: antes disso, ela entraria no fim do som do vídeo.
    val stopHaptics = rememberFgHaptics()
    var wasRecording by remember { mutableStateOf(false) }
    LaunchedEffect(state.recording) {
        if (wasRecording && !state.recording) stopHaptics.recordStop()
        wasRecording = state.recording
    }

    val iconRotation by animateFloatAsState(-orientation.toFloat(), FgMotion.snappy(), label = "giro dos ícones")
    val landscape = orientation == 90 || orientation == -90
    val tallyWidth by animateDpAsState(if (state.recording) 3.dp else 0.dp, FgMotion.snappy(), label = "borda de gravação")

    Box(
        Modifier
            .fillMaxSize()
            .background(FgColors.Black)
            // Observa todo toque sem consumir: é o que mantém a câmera fora da espera.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        viewModel.touch()
                    }
                }
            },
    ) {
        // Só as barras do sistema e o recorte da tela: o teclado (numa folha por cima) não mexe na câmera.
        Column(Modifier.fillMaxSize().systemBarsAndCutoutPadding()) {
            // No teleprompter a barra de cima some: o texto sobe para perto da câmera frontal e o olhar fica na lente.
            AnimatedVisibility(state.mode != CameraMode.PROMPTER, enter = expandVertically(FgMotion.snappy()) + fadeIn(), exit = shrinkVertically(FgMotion.snappy()) + fadeOut()) {
                TopBar(state, helpMode, iconRotation, landscape, onToggleHelpMode, onFlash = viewModel::cycleFlash, onLooks = { showLooks = !showLooks }, onSettings = { viewModel.setShowSettings(true) })
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // A imagem vai por trás dos controles de baixo; os avisos ficam só na parte que se vê.
                var controlsHeight by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val visible = maxHeight - with(density) { controlsHeight.toDp() } + CONTROLS_FADE
                Viewfinder(state, viewModel, Modifier.align(Alignment.TopCenter), orientation, visible, prompterBandFraction, prompterSideFraction, onSettings = { viewModel.setShowSettings(true) }, onRequestPermissions, prompterOverlay)
                BottomArea(state, viewModel, nav, iconRotation, Modifier.align(Alignment.BottomCenter).onSizeChanged { controlsHeight = it.height })
            }
        }
        if (tallyWidth > 0.dp) {
            // Borda vermelha da gravação (tally): visível de longe.
            Box(Modifier.fillMaxSize().border(tallyWidth, FgColors.RecRed))
        }
        // O botão Voltar do sistema nunca encerra uma gravação nem sai do app no meio de alguma coisa.
        // O último da lista que estiver valendo é o que responde.
        BackHandler(enabled = helpMode) { onToggleHelpMode() }
        BackHandler(enabled = state.recording) { viewModel.showNotice("Gravando. Pare a gravação antes de sair.") }
        BackHandler(enabled = state.screenDark) { viewModel.setScreenDark(false) }
        BackHandler(enabled = state.countdown > 0) { viewModel.cancelTimer() }
        BackHandler(enabled = state.showSettings) { viewModel.setShowSettings(false) }
        BackHandler(enabled = showLooks) { showLooks = false }
        // Folhas e painéis giram com o celular: deitado, sobem do lado que fica embaixo para quem segura.
        RotatedFrame(orientation, Modifier.fillMaxSize()) {
            CameraSettingsSheet(state, viewModel, nav, visible = state.showSettings) { viewModel.setShowSettings(false) }
            // Os looks não escurecem o visor: a imagem mostra o look como vai sair. Em pé ficam embaixo; deitado,
            // numa tira estreita do lado dos controles (o de baixo da tela em retrato), sem tapar a imagem.
            val turn = LocalTurn.current
            val sideways = turn == 90 || turn == -90
            val controlsAtEnd = turn == 90
            AnimatedVisibility(
                showLooks,
                modifier = Modifier.align(if (!sideways) Alignment.BottomCenter else if (controlsAtEnd) Alignment.CenterEnd else Alignment.CenterStart),
                enter = (if (sideways) slideInHorizontally(FgMotion.sheetOffset) { if (controlsAtEnd) it else -it } else slideInVertically(FgMotion.sheetOffset) { it }) + fadeIn(),
                exit = (if (sideways) slideOutHorizontally(FgMotion.sheetOffset) { if (controlsAtEnd) it else -it } else slideOutVertically(FgMotion.sheetOffset) { it }) + fadeOut(),
            ) {
                LooksPanel(state, viewModel, sideways, if (sideways) Modifier else Modifier.widthIn(max = 620.dp)) { showLooks = false }
            }
        }
        AnimatedVisibility(state.screenDark, enter = fadeIn(tween(400)), exit = fadeOut(tween(200))) {
            RotatedFrame(orientation, Modifier.fillMaxSize()) { DarkScreen(viewModel) { viewModel.setScreenDark(false) } }
        }
        AnimatedVisibility(state.standby, enter = fadeIn(tween(500)), exit = fadeOut(tween(200))) {
            RotatedFrame(orientation, Modifier.fillMaxSize()) { StandbyScreen(viewModel) }
        }
    }
}

/** A câmera em espera: um toque em qualquer lugar volta. */
@Composable
private fun StandbyScreen(viewModel: VideoViewModel) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xF2000000))
            .fgControl(HelpIds.VIDEO_STANDBY, ignoresHelpMode = true, pressScale = 1f) { viewModel.touch() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(FgIcons.Moon, null, tint = FgColors.Amber, modifier = Modifier.size(40.dp))
            Text("Câmera em espera", style = FgType.Title)
            Text("Ficou parada por 3 minutos: desliguei para poupar bateria e calor.\nToque para voltar.", style = FgType.Secondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/**
 * Tela apagada durante a gravação: preto puro, brilho mínimo e nenhum desenho do visor.
 * O tempo fica pequeno e se move para não marcar a tela.
 */
@Composable
private fun DarkScreen(viewModel: VideoViewModel, onWake: () -> Unit) {
    val timecode = viewModel.telemetry.collectAsStateWithLifecycle().value.timecode
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        val window = activity?.window
        window?.attributes = window?.attributes?.apply { screenBrightness = 0.01f }
        onDispose {
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(FgColors.Black)
            .fgControl(HelpIds.VIDEO_SCREEN_OFF, ignoresHelpMode = true, pressScale = 1f, onClick = onWake),
    ) {
        val seconds = timecode.split(":").getOrNull(1)?.toIntOrNull() ?: 0
        Text(
            "REC ${timecode.substringBeforeLast(":")}  toque para acender",
            style = FgType.Mono.copy(color = Color(0xFF555555), fontSize = 12.sp),
            modifier = Modifier.align(Alignment.Center).offset(y = (seconds % 5 * 40).dp),
        )
    }
}

/**
 * Em pé: o formato à esquerda (encolhe se faltar espaço) e os botões à direita, que nunca saem da tela.
 * O tempo de gravação fica dentro do visor, que tem a largura toda.
 * @param landscape celular deitado: o formato também passa para dentro do visor, que gira junto; aqui ficam
 * só os ícones redondos, que giram no lugar sem ocupar mais espaço.
 */
@Composable
private fun TopBar(
    state: VideoUiState,
    helpMode: Boolean,
    rotation: Float,
    landscape: Boolean,
    onToggleHelpMode: () -> Unit,
    onFlash: () -> Unit,
    onLooks: () -> Unit,
    onSettings: () -> Unit,
) {
    val lookActive = state.settings.lookId != null
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            androidx.compose.animation.AnimatedVisibility(!landscape, enter = fadeIn(), exit = fadeOut()) { FormatChip(state, onSettings) }
        }
        if (state.hasFlash) Rotating(rotation) { FlashButton(state, onFlash) }
        Rotating(rotation) { FgIconButton(FgIcons.Looks, HelpIds.VIDEO_LOOKS, "Looks de cor", onLooks, active = lookActive, size = 40.dp) }
        Rotating(rotation) { FgIconButton(FgIcons.Help, HelpIds.VIDEO_HELP_MODE, "Modo ajuda", onToggleHelpMode, active = helpMode, size = 40.dp, ignoresHelpMode = true) }
        Rotating(rotation) { FgIconButton(FgIcons.Settings, HelpIds.VIDEO_SETTINGS, "Ajustes de vídeo", onSettings, size = 40.dp) }
    }
}

/**
 * O flash. No vídeo, a luz contínua (acesa ou apagada). Na foto: apagado, A (automático), aceso, ou L (luz
 * contínua).
 */
@Composable
private fun FlashButton(state: VideoUiState, onClick: () -> Unit) {
    val photo = state.photoCapture
    val mode = state.settings.flash
    val lit = if (photo) mode == PhotoFlash.ON || mode == PhotoFlash.TORCH else state.torch
    val badge = when {
        !photo -> null
        mode == PhotoFlash.AUTO -> "A"
        mode == PhotoFlash.TORCH -> "L"
        else -> null
    }
    val description = if (photo) mode.label else if (state.torch) "Luz ligada" else "Luz desligada"
    Box(contentAlignment = Alignment.Center) {
        FgIconButton(FgIcons.Flash, HelpIds.VIDEO_FLASH, description, onClick, active = lit, size = 40.dp)
        if (badge != null) {
            Text(
                badge,
                color = if (lit) FgColors.Black else FgColors.Amber,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 4.dp),
            )
        }
    }
}

/** O projeto ativo, sempre à vista: evita gravar material novo com o nome antigo. Toque abre os ajustes. */
@Composable
private fun ProjectChip(state: VideoUiState, onSettings: () -> Unit) {
    val project = state.settings.projectName
    AnimatedVisibility(project.isNotBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Row(
            Modifier
                .clip(FgShapes.Small)
                .background(FgColors.Glass)
                .fgControl(HelpIds.PROJECT_NAME, pressScale = 0.96f, onClick = onSettings)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(FgIcons.Folder, null, tint = FgColors.Amber, modifier = Modifier.size(14.dp))
            Text("Projeto: $project", style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/**
 * O formato em uso (resolução, taxa, codec ou proporção da foto). Toque abre os ajustes. Se o espaço for
 * pouco, a letra encolhe até caber: nada é cortado nem empurra os botões.
 */
@Composable
private fun FormatChip(state: VideoUiState, onSettings: () -> Unit) {
    val settings = state.settings
    val resolution = state.resolutions.firstOrNull { it.width == settings.width && it.height == settings.height }?.label ?: "${settings.height}p"
    val codec = state.codecs.firstOrNull { it.mime == settings.mime }?.label ?: ""
    AnimatedContent(state.photoCapture, transitionSpec = { fadeIn(FgMotion.fade()) togetherWith fadeOut(FgMotion.fade()) }, label = "formato") { photo ->
        BasicText(
            if (photo) {
                "FOTO ${settings.photoAspect}"
            } else {
                listOfNotNull(
                    resolution,
                    "${settings.fps}",
                    codec.takeIf { it.isNotBlank() },
                    settings.videoAspect.takeIf { it != "16:9" },
                    "LOG".takeIf { settings.logVideo },
                ).joinToString(" · ")
            },
            style = FgType.Mono.copy(color = FgColors.TextPrimary, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
            modifier = Modifier.clip(FgShapes.Small).background(FgColors.Glass).fgControl(HelpIds.VIDEO_HUD_FORMAT, pressScale = 0.96f, onClick = onSettings).padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun Rotating(degrees: Float, content: @Composable () -> Unit) {
    Box(Modifier.graphicsLayer { rotationZ = degrees }) { content() }
}

/** O tempo de gravação no topo, com o ponto vermelho piscando. */
@Composable
private fun RecordingClock(recording: Boolean, viewModel: VideoViewModel) {
    AnimatedVisibility(recording, enter = scaleIn(FgMotion.snappy()) + fadeIn(), exit = scaleOut(FgMotion.snappy()) + fadeOut()) {
        val timecode = viewModel.telemetry.collectAsStateWithLifecycle().value.timecode
        val blink by rememberBlink()
        val alpha = if (blink) 1f else 0.25f
        Row(
            Modifier.clip(FgShapes.Small).background(Color(0xCCFF3B30)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(8.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(Color.White))
            Text(timecode, style = FgType.Mono.copy(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}

@Composable
private fun Viewfinder(
    state: VideoUiState,
    viewModel: VideoViewModel,
    modifier: Modifier,
    orientation: Int,
    overlayHeight: Dp,
    prompterBandFraction: Float,
    prompterSideFraction: Float,
    onSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    prompterOverlay: @Composable BoxScope.(Boolean) -> Unit,
) {
    var focus by remember { mutableStateOf<Offset?>(null) }
    var focusKey by remember { mutableStateOf(0) }
    var holdKey by remember { mutableIntStateOf(0) }
    // O anel de foco some sozinho; com a trava, fica. Mexer na exposição (arrastar) renova o tempo.
    LaunchedEffect(focusKey, holdKey, state.locked) {
        if (focus != null && !state.locked) {
            delay(FOCUS_RING_MS)
            focus = null
        }
    }
    // A câmera reaberta (troca de modo, de lente ou de ajuste) esquece o ponto de foco: o anel sai junto.
    LaunchedEffect(state.cameraReady) { if (!state.cameraReady) focus = null }
    var zoomKey by remember { mutableIntStateOf(0) }
    var zoomShown by remember { mutableStateOf(false) }
    LaunchedEffect(zoomKey) {
        if (zoomKey == 0) return@LaunchedEffect
        zoomShown = true
        delay(ZOOM_BADGE_MS)
        zoomShown = false
    }
    val turn = turnFor(orientation)
    val latest by rememberUpdatedState(state)
    val latestTurn by rememberUpdatedState(turn)
    var frame by remember { mutableStateOf(IntSize.Zero) }
    // A tela fica em retrato e o sensor deitado: a imagem aparece girada.
    val aspect by animateFloatAsState((1f / state.sensorAspect).coerceIn(0.3f, 1.5f), FgMotion.sheet(), label = "proporção")
    val flash = remember { Animatable(0f) }
    LaunchedEffect(state.lastPhoto) {
        if (state.lastPhoto != null) {
            flash.snapTo(0.85f)
            flash.animateTo(0f, tween(320))
        }
    }
    // A imagem usa a largura toda; se ficar alta demais para a tela (21:9 em pé), encolhe para caber inteira,
    // sem esticar nem cortar.
    Box(modifier.aspectRatio(aspect).clip(SquircleShape(18.dp)).onSizeChanged { frame = it }) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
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
        if (state.settings.grid) GridOverlay()
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { point ->
                            focus = point
                            focusKey++
                            viewModel.focusAt(point.x / size.width, point.y / size.height)
                        },
                        onLongPress = { point ->
                            focus = point
                            focusKey++
                            viewModel.toggleLock(point.x / size.width, point.y / size.height)
                        },
                    )
                }
                .pointerInput(Unit) {
                    // Dois dedos: zoom. Um dedo, com o anel de foco à vista: clarear ou escurecer.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var travelled = Offset.Zero
                        var dragging = false
                        var carried = 0f
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers >= 2) {
                                val zoom = event.calculateZoom()
                                if (zoom != 1f) {
                                    viewModel.pinch(zoom)
                                    zoomKey++
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (fingers == 1) {
                                val pan = event.calculatePan()
                                travelled += pan
                                if (!dragging && travelled.getDistance() > viewConfiguration.touchSlop) dragging = true
                                val range = latest.evRange
                                if (dragging && focus != null && range.first != range.last) {
                                    // "Para cima" é o de quem segura o celular: em pé, o alto da tela; deitado, um dos lados.
                                    val up = when (latestTurn) {
                                        90 -> pan.x
                                        -90 -> -pan.x
                                        180 -> pan.y
                                        else -> -pan.y
                                    }
                                    val stepPx = EV_TRAVEL.toPx() / maxOf(kotlin.math.abs(range.first), kotlin.math.abs(range.last), 1)
                                    carried += up / stepPx
                                    val whole = carried.toInt()
                                    if (whole != 0) {
                                        carried -= whole
                                        viewModel.setExposureSteps(latest.exposureSteps + whole)
                                    }
                                    holdKey++
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            focus?.let { point ->
                FocusRing(point, state.locked, focusKey)
                if (state.evRange.first != state.evRange.last) ExposureGuide(point, state.exposureSteps, state.evRange, state.evStep, turn, frame)
            }
        }
        // Tudo o que fica sobre a imagem gira com o celular e é montado no formato da tela de quem segura:
        // deitado, os avisos ficam num quadro deitado de verdade, sem cobrir uns aos outros.
        RotatedFrame(orientation, Modifier.align(Alignment.TopCenter).fillMaxWidth().heightIn(max = overlayHeight).fillMaxHeight()) {
            val landscape = turn == 90 || turn == -90
            val prompter = state.mode == CameraMode.PROMPTER
            if (prompter) prompterOverlay(state.recording)
            // Deitado com o teleprompter, o texto fica do lado da câmera e os avisos do outro lado.
            val infoModifier = when {
                prompter && landscape -> Modifier
                    .align(if (turn == -90) Alignment.TopStart else Alignment.TopEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(1f - prompterSideFraction)
                prompter -> Modifier.fillMaxWidth().fillMaxHeight()
                else -> Modifier.fillMaxWidth()
            }
            Column(infoModifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Com o teleprompter em pé, os avisos da câmera ficam abaixo do texto, sem cobrir nenhuma linha.
                if (prompter && !landscape) Spacer(Modifier.fillMaxHeight(prompterBandFraction))
                // O tempo de gravação fica aqui dentro (a barra de cima é só dos botões); deitado, o formato também.
                // No teleprompter em pé, o tempo já aparece na faixa do texto.
                if (state.recording && (!prompter || landscape) || landscape && !prompter) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (landscape && !prompter) FormatChip(state, onSettings)
                        RecordingClock(state.recording, viewModel)
                    }
                }
                VitalsRow(state, viewModel, onRequestPermissions)
                ProjectChip(state, onSettings)
                AnimatedVisibility(state.mode != CameraMode.PRO && state.quickEv != 0, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    ExposureChip(state) { viewModel.setExposureSteps(0) }
                }
                AnimatedVisibility(state.recording && !state.screenDark, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    DarkScreenButton(viewModel)
                }
                AnimatedVisibility(LocalHelpMode.current, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Text(
                        "Modo ajuda: toque em um controle para ver o que ele faz.",
                        style = FgType.Secondary.copy(color = FgColors.Black, fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.clip(FgShapes.Small).background(FgColors.Amber).padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                AnimatedVisibility(state.locked, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    Row(
                        Modifier.clip(FgShapes.Small).background(FgColors.Amber).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(FgIcons.Lock, null, tint = FgColors.Black, modifier = Modifier.size(14.dp))
                        Text("FOCO E EXPOSIÇÃO TRAVADOS", style = FgType.Mono.copy(color = FgColors.Black, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
                    }
                }
                VoiceChip(state.voiceHeard)
                MessageCard(state.message, state.messageWarns, onDismiss = viewModel::dismissMessage)
            }
            HistogramOverlay(viewModel, Modifier.align(Alignment.BottomStart).padding(10.dp))
            Countdown(state.countdown, Modifier.align(Alignment.Center))
            OpeningChip(state.opening && state.hasCameraPermission && !state.standby, Modifier.align(Alignment.Center))
            // O zoom da pinça, enquanto os dedos mexem: a frontal não tem bandeja de lentes para mostrar.
            AnimatedVisibility(zoomShown, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), enter = fadeIn(), exit = fadeOut()) {
                Text(
                    VideoOptions.zoomLabel(state.zoomRatio),
                    style = FgType.Mono.copy(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.clip(FgShapes.Small).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            if (state.permissionsChecked && !state.hasCameraPermission) PermissionCard(onRequestPermissions, Modifier.align(Alignment.Center))
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = flash.value }.background(Color.White))
    }
}

/**
 * O sol ao lado do anel de foco: mostra a compensação de exposição e lembra que arrastar o dedo para cima
 * clareia e para baixo escurece. Gira com o celular, como tudo o que fica sobre a imagem.
 */
@Composable
private fun ExposureGuide(point: Offset, steps: Int, range: IntRange, evStep: Float, turn: Int, frame: IntSize) {
    val density = LocalDensity.current
    val span = maxOf(kotlin.math.abs(range.first), kotlin.math.abs(range.last), 1)
    val level by animateFloatAsState((steps.toFloat() / span).coerceIn(-1f, 1f), FgMotion.snappy(), label = "exposição")
    // Do lado direito de quem olha; perto da borda direita, passa para o esquerdo.
    val across = when (turn) {
        90 -> if (frame.height > 0) point.y / frame.height else 0f
        -90 -> if (frame.height > 0) 1f - point.y / frame.height else 0f
        180 -> if (frame.width > 0) 1f - point.x / frame.width else 0f
        else -> if (frame.width > 0) point.x / frame.width else 0f
    }
    val color = if (steps == 0) Color.White else FgColors.Amber
    Box(
        Modifier
            .offset(with(density) { point.x.toDp() } - GUIDE_BOX / 2, with(density) { point.y.toDp() } - GUIDE_BOX / 2)
            .size(GUIDE_BOX)
            .graphicsLayer { rotationZ = turn.toFloat() },
    ) {
        Box(Modifier.align(if (across > 0.72f) Alignment.CenterStart else Alignment.CenterEnd).width(GUIDE_SUN + 16.dp).height(GUIDE_TRACK + 16.dp)) {
            Box(Modifier.align(Alignment.Center).width(1.5.dp).height(GUIDE_TRACK).background(color.copy(alpha = 0.55f)))
            Icon(
                FgIcons.Sun,
                "Exposição",
                tint = color,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = -(GUIDE_TRACK - GUIDE_SUN) / 2 * level)
                    .size(GUIDE_SUN)
                    .clip(CircleShape)
                    .background(Color(0xB3000000))
                    .padding(3.dp),
            )
            if (steps != 0) {
                Text(
                    exposureLabel(steps, evStep),
                    style = FgType.Mono.copy(color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

private fun exposureLabel(steps: Int, evStep: Float): String = "%+.1f".format(Locale.ROOT, steps * evStep)

/** A compensação de exposição em vigor, sempre à vista enquanto valer. Um toque volta a zero. */
@Composable
private fun ExposureChip(state: VideoUiState, onReset: () -> Unit) {
    Row(
        Modifier
            .clip(FgShapes.Small)
            .background(FgColors.Glass)
            .fgControl(HelpIds.VIDEO_EXPOSURE, pressScale = 0.96f, onClick = onReset)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(FgIcons.Sun, null, tint = FgColors.Amber, modifier = Modifier.size(14.dp))
        Text("EV ${exposureLabel(state.quickEv, state.evStep)}", style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
        Icon(FgIcons.Close, "Zerar a exposição", tint = FgColors.TextSecondary, modifier = Modifier.size(12.dp))
    }
}

/** Sem a permissão da câmera não há imagem: o visor explica e oferece o caminho, em vez de ficar preto. */
@Composable
private fun PermissionCard(onRequest: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .padding(20.dp)
            .widthIn(max = 340.dp)
            .clip(FgShapes.Large)
            .background(Color(0xF2151517))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(FgIcons.Camera, null, tint = FgColors.Amber, modifier = Modifier.size(36.dp))
        Text("O FG Cine precisa da câmera", style = FgType.Section, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(
            "Sem essa permissão não há imagem. O microfone é pedido junto, para o vídeo sair com som.",
            style = FgType.Secondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        FgButton("Permitir", HelpIds.CAMERA_PERMISSION, onRequest, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY)
    }
}

/** Anel de foco: aparece grande e se fecha no ponto, como uma lente ajustando. */
@Composable
private fun FocusRing(point: Offset, locked: Boolean, key: Int) {
    val density = LocalDensity.current
    val scale = remember(key) { Animatable(1.6f) }
    LaunchedEffect(key) { scale.animateTo(1f, FgMotion.snappy()) }
    val color by animateColorAsState(if (locked) FgColors.Green else FgColors.Amber, label = "cor do foco")
    Box(
        Modifier
            .offset(with(density) { point.x.toDp() - 34.dp }, with(density) { point.y.toDp() - 34.dp })
            .size(68.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .border(1.6.dp, color, SquircleShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (locked) Icon(FgIcons.Lock, null, tint = color, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val stroke = 1.dp.toPx()
        val color = Color(0x55FFFFFF)
        for (i in 1..2) {
            drawLine(color, Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), stroke)
            drawLine(color, Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), stroke)
        }
    }
}

@Composable
private fun Histogram(bins: IntArray, modifier: Modifier) {
    val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1)
    Canvas(
        modifier
            .width(120.dp)
            .height(54.dp)
            .clip(FgShapes.Small)
            .background(FgColors.Glass)
            .fgControl(HelpIds.VIDEO_HISTOGRAM, pressScale = 1f) { },
    ) {
        val w = size.width / bins.size
        bins.forEachIndexed { i, v ->
            val h = size.height * 0.9f * v / max
            val color = if (i >= bins.size - 2 && v > 0) FgColors.RecRed else Color(0xCCFFFFFF)
            drawRect(color, topLeft = Offset(i * w, size.height - h), size = androidx.compose.ui.geometry.Size(w * 0.9f, h))
        }
    }
}

@Composable
private fun Countdown(seconds: Int, modifier: Modifier) {
    AnimatedContent(seconds, transitionSpec = { (scaleIn(initialScale = 1.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut()) }, modifier = modifier, label = "contagem") { value ->
        if (value > 0) Text("$value", style = FgType.Display.copy(fontSize = 96.sp, color = Color.White))
    }
}

/** O comando de voz entendido aparece por um instante, e o celular vibra (serve também com a tela apagada). */
@Composable
private fun VoiceChip(heard: VoiceHeard?) {
    val haptics = rememberFgHaptics()
    var shown by remember { mutableStateOf<VoiceHeard?>(null) }
    LaunchedEffect(heard) {
        // Só o que acabou de ser ouvido: ao voltar para a câmera, o comando antigo não vibra de novo.
        if (heard == null || System.currentTimeMillis() - heard.atMs > VOICE_FRESH_MS) return@LaunchedEffect
        haptics.tick()
        shown = heard
        delay(VOICE_CHIP_MS)
        shown = null
    }
    AnimatedVisibility(shown != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        var last by remember { mutableStateOf<VoiceHeard?>(null) }
        shown?.let { last = it }
        val item = last ?: return@AnimatedVisibility
        Row(
            Modifier.clip(FgShapes.Small).background(FgColors.Glass).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(FgIcons.Mic, null, tint = if (item.done) FgColors.Amber else FgColors.TextSecondary, modifier = Modifier.size(14.dp))
            Text("“${item.label}”", style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}

private const val VOICE_FRESH_MS = 1_500L
private const val VOICE_CHIP_MS = 1_800L

@Composable
private fun MessageCard(message: String?, warns: Boolean, onDismiss: () -> Unit) {
    AnimatedVisibility(message != null, enter = slideInVertically(FgMotion.sheetOffset) { -it } + fadeIn(), exit = slideOutVertically(FgMotion.sheetOffset) { -it } + fadeOut()) {
        var last by remember { mutableStateOf("") }
        var lastWarns by remember { mutableStateOf(false) }
        if (message != null) {
            last = message
            lastWarns = warns
        }
        val warning = lastWarns || last.startsWith("ATENÇÃO") || last.contains("não ") || last.contains("corromp")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(FgShapes.Medium)
                .background(Color(0xE6151517))
                .border(1.dp, if (warning) Color(0x66FF3B30) else FgColors.Hairline, FgShapes.Medium)
                .fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f, onClick = onDismiss)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(if (warning) FgIcons.Warning else FgIcons.Check, null, tint = if (warning) FgColors.RecRed else FgColors.Green, modifier = Modifier.size(18.dp))
            Text(last, style = FgType.Secondary.copy(color = FgColors.TextPrimary), modifier = Modifier.weight(1f))
        }
    }
}

/** Atalho durante a gravação: é o que mais reduz o calor. */
@Composable
private fun DarkScreenButton(viewModel: VideoViewModel) {
    Row(
        Modifier
            .clip(FgShapes.Small)
            .background(FgColors.Glass)
            .fgControl(HelpIds.VIDEO_SCREEN_OFF) { viewModel.setScreenDark(true) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(FgIcons.Moon, null, tint = FgColors.TextPrimary, modifier = Modifier.size(14.dp))
        Text("APAGAR A TELA", style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** O histograma lê as próprias medições: quando elas mudam, só ele é redesenhado. */
@Composable
private fun HistogramOverlay(viewModel: VideoViewModel, modifier: Modifier) {
    val bins by viewModel.histogram.collectAsStateWithLifecycle()
    bins?.let { Histogram(it, modifier) }
}

/**
 * "Abrindo a câmera": aparece quando a troca de modo, de lente ou de câmera demora mais que um instante,
 * para a pessoa ver que o toque foi aceito. Numa troca rápida não chega a aparecer.
 */
@Composable
private fun OpeningChip(opening: Boolean, modifier: Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(opening) {
        if (opening) delay(OPENING_CHIP_DELAY_MS)
        shown = opening
    }
    AnimatedVisibility(shown, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            "Abrindo a câmera…",
            style = FgType.Mono.copy(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            modifier = Modifier.clip(FgShapes.Small).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun VitalsRow(ui: VideoUiState, viewModel: VideoViewModel, onRequestPermissions: () -> Unit) {
    val state by viewModel.telemetry.collectAsStateWithLifecycle()
    val vitals = state.vitals
    Row(
        Modifier.clip(FgShapes.Small).background(FgColors.Glass).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!ui.photoCapture) {
            val fpsText = if (state.realFps > 0) "%.1f fps".format(Locale.ROOT, state.realFps) else "-- fps"
            Hud(fpsText, HelpIds.VIDEO_HUD_FPS, if (state.fpsIsLow) FgColors.Amber else FgColors.TextPrimary)
        }
        vitals.batteryPercent?.let { Hud("$it%", HelpIds.VIDEO_HUD_BATTERY) }
        vitals.batteryTempC?.let {
            val color = when {
                vitals.thermalStatus >= 4 -> FgColors.RecRed
                vitals.thermalStatus >= 2 -> FgColors.Amber
                else -> FgColors.TextPrimary
            }
            Hud("%.0f°C N%d".format(Locale.ROOT, it, vitals.thermalStatus), HelpIds.VIDEO_HUD_TEMPERATURE, color)
        }
        if (state.storageLeft.isNotEmpty() && !ui.photoCapture) Hud(state.storageLeft, HelpIds.VIDEO_HUD_STORAGE)
        val micKind = ui.mic?.kind ?: MicKind.INTERNAL
        if (!ui.photoCapture) {
            if (ui.permissionsChecked && !ui.hasAudioPermission) {
                // Sem a permissão do microfone o vídeo sai mudo: fica à vista o tempo todo, e o toque pede a permissão.
                Text(
                    "SEM SOM",
                    style = FgType.Mono.copy(color = FgColors.RecRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.fgControl(HelpIds.CAMERA_PERMISSION, pressScale = 0.96f, onClick = onRequestPermissions),
                )
            } else {
                Hud(micKind.shortLabel, HelpIds.VIDEO_HUD_MIC, if (micKind == MicKind.INTERNAL) FgColors.TextPrimary else FgColors.Amber)
            }
        }
        if (ui.recording) AudioMeter(state.peakLeft, state.peakRight)
    }
}

@Composable
private fun Hud(text: String, helpId: String, color: Color = FgColors.TextPrimary) {
    Text(text, style = FgType.Mono.copy(color = color, fontSize = 12.sp), modifier = Modifier.fgControl(helpId, pressScale = 1f) { })
}

/** Medidor dos dois canais. O vermelho avisa que o som está saturando. */
@Composable
private fun AudioMeter(left: Float, right: Float) {
    Column(Modifier.width(44.dp).fgControl(HelpIds.VIDEO_HUD_AUDIO, pressScale = 1f) { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        MeterBar(left)
        MeterBar(right)
    }
}

@Composable
private fun MeterBar(level: Float) {
    val animated by animateFloatAsState(level.coerceIn(0f, 1f), tween(80), label = "nível")
    Box(Modifier.fillMaxWidth().height(3.dp).clip(SquircleShape(2.dp)).background(FgColors.Hairline)) {
        Box(Modifier.fillMaxWidth(animated).height(3.dp).background(if (level > 0.95f) FgColors.RecRed else FgColors.Green))
    }
}

@Composable
private fun BottomArea(state: VideoUiState, viewModel: VideoViewModel, nav: CameraNav, rotation: Float, modifier: Modifier) {
    val haptics = rememberFgHaptics()
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9000000), FgColors.Black)))
            .padding(top = 24.dp, bottom = 12.dp)
            .pointerInput(state.recording, state.mode) {
                // Deslizar para os lados troca de modo, como nas câmeras de sistema.
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        val modes = CameraMode.entries
                        val i = modes.indexOf(state.mode)
                        if (total < -80f && i < modes.lastIndex) viewModel.setMode(modes[i + 1])
                        if (total > 80f && i > 0) viewModel.setMode(modes[i - 1])
                    },
                ) { _, delta -> total += delta }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedVisibility(state.mode == CameraMode.PRO, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            ProPanel(state, viewModel)
        }
        if (!state.isFront && state.lenses.size > 1) LensTray(state, viewModel, rotation)
        // Um toque que não pode trocar de modo agora diz por quê, em vez de não fazer nada.
        ModeCarousel(state.mode, enabled = true) { mode ->
            when {
                state.recording -> viewModel.showNotice("Pare a gravação para trocar de modo.")
                state.photoBusy -> viewModel.showNotice("Salvando a foto: troque de modo em um instante.")
                else -> viewModel.setMode(mode)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Rotating(rotation) { GalleryThumb(state) { if (state.latestCapture != null) nav.openLatest() else nav.openGallery() } }
            Spacer(Modifier.weight(1f))
            Shutter(state, onUnavailable = { viewModel.showNotice(if (state.photoBusy) "Salvando a foto: aguarde um instante." else "A câmera ainda está abrindo: toque de novo em um instante.") }) {
                // A vibração de parar toca quando a gravação fecha (em VideoScreen), para não entrar no som do vídeo.
                if (state.photoCapture) haptics.tick() else if (!state.recording) haptics.recordStart()
                viewModel.shutter()
            }
            Spacer(Modifier.weight(1f))
            if (state.canFlip) FlipButton(rotation, state.isFront) { viewModel.flip() } else Spacer(Modifier.size(52.dp))
        }
    }
}

@Composable
private fun LensTray(state: VideoUiState, viewModel: VideoViewModel, rotation: Float) {
    Row(
        Modifier.clip(SquircleShape(26.dp)).background(FgColors.Glass).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        state.lenses.forEachIndexed { index, lens ->
            val selected = index == state.selectedLens
            val size by animateDpAsState(if (selected) 42.dp else 34.dp, FgMotion.snappy(), label = "lente")
            val background by animateColorAsState(if (selected) Color(0x33FFFFFF) else Color.Transparent, label = "fundo da lente")
            // Com a pinça, a lente escolhida mostra o zoom em que a imagem está de verdade.
            val label = if (selected && kotlin.math.abs(state.zoomRatio - lens.zoomRatio) > 0.05f) VideoOptions.zoomLabel(state.zoomRatio) else lens.label
            Box(
                Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(background)
                    .semantics { contentDescription = "Lente ${lens.label}" }
                    .fgControl(HelpIds.VIDEO_LENS) { viewModel.selectLens(index) }
                    .graphicsLayer { rotationZ = rotation },
                contentAlignment = Alignment.Center,
            ) {
                val color = when {
                    selected -> FgColors.Amber
                    lens.digital -> FgColors.TextSecondary
                    else -> FgColors.TextPrimary
                }
                Text(label, color = color, fontSize = if (selected) 13.sp else 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        state.macroLens?.let {
            val active = state.macroActive
            val background by animateColorAsState(if (active) FgColors.Amber else Color.Transparent, label = "fundo do macro")
            val size by animateDpAsState(if (active) 42.dp else 34.dp, FgMotion.snappy(), label = "macro")
            Box(
                Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(background)
                    .semantics { contentDescription = if (active) "Sair da lente macro" else "Supermacro" }
                    .fgControl(HelpIds.LENS_MACRO, onClick = viewModel::toggleMacro)
                    .graphicsLayer { rotationZ = rotation },
                contentAlignment = Alignment.Center,
            ) {
                Icon(FgIcons.Flower, null, tint = if (active) FgColors.Black else FgColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Carrossel de modos: o modo ativo fica no centro, em âmbar, com um ponto embaixo. Tocar ou deslizar troca,
 * e a fileira corre com mola até centralizar.
 */
@Composable
private fun ModeCarousel(selected: CameraMode, enabled: Boolean, onSelect: (CameraMode) -> Unit) {
    val modes = CameraMode.entries
    val itemWidth = 104.dp
    BoxWithConstraints(Modifier.fillMaxWidth().height(36.dp)) {
        val index = modes.indexOf(selected)
        val offset by animateDpAsState(maxWidth / 2 - itemWidth / 2 - itemWidth * index, FgMotion.slide(), label = "carrossel")
        Row(Modifier.offset(x = offset)) {
            modes.forEach { mode ->
                val active = mode == selected
                val color by animateColorAsState(if (active) FgColors.Amber else FgColors.TextSecondary, FgMotion.fade(), label = "modo")
                val scale by animateFloatAsState(if (active) 1.08f else 0.94f, FgMotion.snappy(), label = "escala do modo")
                Column(
                    Modifier
                        .width(itemWidth)
                        .semantics { contentDescription = "Modo ${mode.label}" }
                        .fgControl(HelpIds.MODE_CAROUSEL, pressScale = 0.94f) { if (enabled) onSelect(mode) }
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(mode.label, style = FgType.Mode.copy(color = color), maxLines = 1, softWrap = false)
                    Spacer(Modifier.height(4.dp))
                    AnimatedVisibility(active, enter = scaleIn(), exit = scaleOut()) {
                        Box(Modifier.size(4.dp).clip(CircleShape).background(FgColors.Amber))
                    }
                }
            }
        }
    }
}

/** Miniatura da última foto ou clipe, que leva à galeria. */
@Composable
private fun GalleryThumb(state: VideoUiState, onOpen: () -> Unit) {
    val context = LocalContext.current
    val uri: Uri? = state.latestCapture
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) {
        bitmap = uri?.let { u ->
            withContext(Dispatchers.IO) {
                runCatching {
                    // Captura privada: o arquivo está dentro do app, fora da galeria do celular.
                    val file = if (u.scheme == "file") java.io.File(u.path.orEmpty()) else null
                    when {
                        file != null && file.extension.equals("mp4", ignoreCase = true) -> android.media.ThumbnailUtils.createVideoThumbnail(file, Size(160, 160), null)
                        file != null -> android.media.ThumbnailUtils.createImageThumbnail(file, Size(160, 160), null)
                        else -> context.contentResolver.loadThumbnail(u, Size(160, 160), null)
                    }
                }.getOrNull()
            }
        }
    }
    Box(
        Modifier
            .size(52.dp)
            .clip(SquircleShape(14.dp))
            .background(FgColors.Glass)
            .border(1.5.dp, Color(0x66FFFFFF), SquircleShape(14.dp))
            .semantics { contentDescription = "Galeria" }
            .fgControl(HelpIds.VIDEO_GALLERY, onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(bitmap, transitionSpec = { (scaleIn(initialScale = 0.6f) + fadeIn()) togetherWith fadeOut() }, label = "miniatura") { image ->
            if (image != null) {
                Image(image.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(FgIcons.Gallery, null, tint = FgColors.TextPrimary, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun FlipButton(rotation: Float, isFront: Boolean, onFlip: () -> Unit) {
    val spin by animateFloatAsState(if (isFront) 180f else 0f, FgMotion.sheet(), label = "girar")
    Box(Modifier.graphicsLayer { rotationZ = rotation + spin }) {
        FgIconButton(FgIcons.Flip, HelpIds.VIDEO_FLIP, "Trocar de câmera", onFlip, size = 52.dp)
    }
}

/**
 * Disparador: no Foto é um disco branco; no Vídeo, um disco vermelho; gravando, o disco vira um
 * quadrado. Na contagem do temporizador também vira um quadrado: tocar cancela. A forma muda com mola,
 * e um anel gira enquanto a foto é salva.
 */
@Composable
private fun Shutter(state: VideoUiState, onUnavailable: () -> Unit, onClick: () -> Unit) {
    val photo = state.photoCapture
    val recording = state.recording
    val counting = state.countdown > 0
    val enabled = state.cameraReady && !state.photoBusy
    val saving = state.photoBusy && !counting
    val square = recording || counting
    val inner by animateDpAsState(if (square) 28.dp else 62.dp, FgMotion.snappy(), label = "disparador")
    val corner by animateDpAsState(if (square) 8.dp else 31.dp, FgMotion.snappy(), label = "cantos")
    val color by animateColorAsState(
        when {
            counting -> Color.White
            !enabled && !recording -> Color(0x55FFFFFF)
            photo -> Color.White
            else -> FgColors.RecRed
        },
        FgMotion.fade(),
        label = "cor do disparador",
    )
    // O anel só existe enquanto a foto é salva: uma animação sem fim acordaria a tela 60 vezes por segundo
    // o tempo todo, e isso esquenta o aparelho.
    val sweep = if (saving) {
        val busy = rememberInfiniteTransition(label = "salvando")
        busy.animateFloat(0f, 360f, infiniteRepeatable(tween(900)), label = "anel").value
    } else {
        0f
    }
    val usable = enabled || recording || counting
    Box(
        Modifier
            .size(80.dp)
            .semantics {
                contentDescription = when {
                    recording -> "Parar gravação"
                    counting -> "Cancelar o temporizador"
                    photo -> "Tirar foto"
                    else -> "Gravar"
                }
            }
            .fgControl(if (photo) HelpIds.PHOTO_SHUTTER else HelpIds.VIDEO_RECORD, pressScale = 0.88f) { if (usable) onClick() else onUnavailable() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            drawCircle(Color.White.copy(alpha = if (usable) 1f else 0.4f), radius = size.minDimension / 2 - stroke / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            if (saving) {
                drawArc(FgColors.Amber, sweep, 90f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            }
        }
        Box(Modifier.size(inner).clip(SquircleShape(corner)).background(color))
    }
}
