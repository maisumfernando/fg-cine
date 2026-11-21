package com.fgcine.app

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.app.diagnostics.DiagnosticReport
import com.fgcine.app.diagnostics.DiagnosticScreen
import com.fgcine.app.diagnostics.DiagnosticViewModel
import com.fgcine.app.gallery.GalleryScreen
import com.fgcine.app.gallery.GalleryViewModel
import com.fgcine.app.gallery.MediaItem
import com.fgcine.core.capabilities.probe.DisplaySnapshot
import com.fgcine.core.help.HelpCatalog
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgTheme
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.HelpCard
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.RotatedFrame
import com.fgcine.designsystem.quarterTurn
import com.fgcine.designsystem.turnFor
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.library.ScriptDoc
import com.fgcine.feature.teleprompter.ui.PrompterLayout
import com.fgcine.feature.teleprompter.ui.PrompterOverlay
import com.fgcine.feature.teleprompter.ui.PrompterSheets
import com.fgcine.feature.teleprompter.ui.ScriptEditorScreen
import com.fgcine.feature.teleprompter.ui.ScriptLibraryScreen
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraNav
import com.fgcine.feature.video.VideoScreen
import com.fgcine.feature.video.VideoViewModel

/** As telas do app. A ordem diz para que lado a troca desliza: para dentro ou de volta. */
enum class Route(val depth: Int) { CAMERA(0), SCRIPTS(1), EDITOR(2), GALLERY(1), DIAGNOSTICS(1), PROBE(1) }

class MainActivity : ComponentActivity() {
    private val probeViewModel: ProbeViewModel by viewModels()
    private val videoViewModel: VideoViewModel by viewModels()
    private val prompterViewModel: TeleprompterViewModel by viewModels()
    private val diagnosticViewModel: DiagnosticViewModel by viewModels()
    private val galleryViewModel: GalleryViewModel by viewModels()
    private val voiceViewModel: com.fgcine.app.voice.VoiceControlViewModel by viewModels()

    private var route by mutableStateOf(Route.CAMERA)
    private var galleryOpensLatest by mutableStateOf(false)
    private var editing by mutableStateOf<ScriptDoc?>(null)

    /** A sonda roda com ou sem permissão: o que faltar aparece no relatório como "sem permissão". */
    private val probePermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        probeViewModel.start(readDisplaySnapshot())
    }

    /** Sem microfone o vídeo grava mudo e o teleprompter não ouve; sem câmera, o visor explica o que falta. */
    private val cameraPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        videoViewModel.onForeground()
    }

    /** Ler a galeria inteira só serve para ver clipes de uma instalação anterior do app. */
    private val mediaPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        galleryViewModel.refresh()
    }

    /** Arquivos de outra instalação só saem com a confirmação do próprio Android; a galeria continua com a resposta. */
    private val systemDelete = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        galleryViewModel.onConsentResult(result.resultCode == android.app.Activity.RESULT_OK)
    }

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) videoViewModel.deviceOrientation = degrees
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // O fundo é sempre preto: as barras do sistema não seguem o tema claro do aparelho.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        // O teleprompter ouve pela mesma captura de som da câmera e marca as retomadas no clipe.
        // Guarda só o ViewModel (não a Activity) nas funções entregues ao teleprompter.
        val video = videoViewModel
        prompterViewModel.bind(video.audioHub, { video.clockIsBootTime }, video::addMarker)
        voiceViewModel.bind(video.audioHub, { video.clockIsBootTime }, video::onVoiceCommand)
        // Fora da câmera (galeria, vídeo tocando), os botões de volume mexem no som de mídia, não no toque.
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        if (savedInstanceState == null) handleIncoming(intent)

        setContent {
            val context = LocalContext.current
            val catalog = remember { HelpCatalog.load(context) }
            var helpId by remember { mutableStateOf<String?>(null) }
            var helpMode by rememberSaveable { mutableStateOf(false) }
            var offerDiagnostic by remember { mutableStateOf(diagnosticViewModel.shouldOffer(versionCode())) }
            val probeState by probeViewModel.state.collectAsStateWithLifecycle()
            // Comandos de voz: só com a câmera na tela, o app em primeiro plano e a opção ligada.
            val voiceOn = videoViewModel.state.collectAsStateWithLifecycle().value.settings.voiceCommands
            val lifecycleState by lifecycle.currentStateFlow.collectAsState()
            val visible = lifecycleState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            LaunchedEffect(route, voiceOn, visible) {
                voiceViewModel.setListening(voiceOn && visible && route == Route.CAMERA)
            }
            val voiceStatus by voiceViewModel.status.collectAsState()
            val voiceError by voiceViewModel.error.collectAsState()
            LaunchedEffect(voiceStatus, voiceError) {
                videoViewModel.setVoiceStatus(
                    when (voiceStatus) {
                        com.fgcine.app.voice.VoiceControlViewModel.Status.DESLIGADO -> null
                        com.fgcine.app.voice.VoiceControlViewModel.Status.CARREGANDO -> "Carregando o reconhecimento de voz…"
                        com.fgcine.app.voice.VoiceControlViewModel.Status.OUVINDO -> "Ouvindo os comandos."
                        com.fgcine.app.voice.VoiceControlViewModel.Status.ERRO -> voiceError ?: "Os comandos de voz não funcionaram."
                    },
                )
            }
            val consent by galleryViewModel.consent.collectAsStateWithLifecycle()
            LaunchedEffect(consent) {
                consent?.let { request ->
                    runCatching { systemDelete.launch(IntentSenderRequest.Builder(request.sender).build()) }
                        .onFailure { galleryViewModel.onConsentResult(false) }
                }
            }
            val diagnosticState by diagnosticViewModel.state.collectAsStateWithLifecycle()

            // A câmera fica em retrato e gira só o que está por cima, como nas câmeras do sistema: a imagem não
            // pisca nem encolhe ao deitar o celular. As outras telas giram de verdade.
            LaunchedEffect(route) {
                requestedOrientation = if (route == Route.CAMERA) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            }
            val deviceTurn by videoViewModel.orientation.collectAsStateWithLifecycle()
            val cameraTurn = if (route == Route.CAMERA) turnFor(deviceTurn) else 0

            val busy = (route == Route.PROBE && probeState is ProbeUiState.Running) ||
                (route == Route.DIAGNOSTICS && diagnosticState is com.fgcine.app.diagnostics.DiagnosticUiState.Running)
            LaunchedEffect(busy) {
                if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            LaunchedEffect(Unit) {
                val missing = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                    .filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isNotEmpty()) cameraPermissions.launch(missing.toTypedArray())
            }

            FgTheme {
                CompositionLocalProvider(LocalHelpRequest provides { helpId = it }, LocalHelpMode provides helpMode) {
                    AnimatedContent(
                        route,
                        transitionSpec = {
                            val forward = targetState.depth >= initialState.depth
                            (slideInHorizontally { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                                (slideOutHorizontally { if (forward) -it / 4 else it / 4 } + fadeOut())
                        },
                        modifier = Modifier.fillMaxSize().background(FgColors.Black),
                        label = "tela",
                    ) { screen ->
                        when (screen) {
                            Route.CAMERA -> CameraRoute(helpMode, onToggleHelp = { helpMode = !helpMode })
                            Route.SCRIPTS -> ScriptLibraryScreen(
                                prompterViewModel,
                                onBack = { route = Route.CAMERA },
                                onUse = ::openPrompter,
                                onEdit = { doc ->
                                    editing = doc
                                    route = Route.EDITOR
                                },
                            )
                            Route.EDITOR -> ScriptEditorScreen(
                                prompterViewModel,
                                editing,
                                onDone = { route = Route.SCRIPTS },
                                onUse = ::openPrompter,
                            )
                            Route.GALLERY -> GalleryScreen(
                                galleryViewModel,
                                startAtLatest = galleryOpensLatest,
                                onBack = { route = Route.CAMERA },
                                onOpen = ::openMedia,
                                onShare = ::shareMedia,
                            )
                            Route.DIAGNOSTICS -> {
                                BackHandler { if (!diagnosticViewModel.running) route = Route.CAMERA }
                                DiagnosticScreen(diagnosticViewModel, onBack = { route = Route.CAMERA }, onShare = ::shareDiagnostic)
                            }
                            Route.PROBE -> {
                                val partial by probeViewModel.partialMessage.collectAsStateWithLifecycle()
                                BackHandler(enabled = probeState !is ProbeUiState.Running) { route = Route.CAMERA }
                                ProbeScreen(
                                    state = probeState,
                                    partialMessage = partial,
                                    onStart = { probePermissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                                    onShare = ::shareReport,
                                    onExportPartial = probeViewModel::exportPartial,
                                    onClearSkips = probeViewModel::clearSkips,
                                    onBack = { route = Route.CAMERA },
                                )
                            }
                        }
                    }
                    if (offerDiagnostic && route == Route.CAMERA) {
                        OfferDiagnostic(
                            turn = cameraTurn,
                            onRun = {
                                offerDiagnostic = false
                                route = Route.DIAGNOSTICS
                                diagnosticViewModel.start()
                            },
                            onLater = {
                                offerDiagnostic = false
                                diagnosticViewModel.markOffered()
                            },
                        )
                    }
                    helpId?.let { id -> catalog[id]?.let { HelpCard(it, cameraTurn) { helpId = null } } }
                }
            }
        }
    }

    @Composable
    private fun CameraRoute(helpMode: Boolean, onToggleHelp: () -> Unit) {
        val nav = remember {
            CameraNav(
                openProbe = { leaveCamera(Route.PROBE) },
                openDiagnostics = { leaveCamera(Route.DIAGNOSTICS) },
                openGallery = { leaveCamera(Route.GALLERY) },
                openScripts = { leaveCamera(Route.SCRIPTS) },
                openLatest = { leaveCamera(Route.GALLERY, latest = true) },
            )
        }
        Box(Modifier.fillMaxSize()) {
            VideoScreen(
                viewModel = videoViewModel,
                helpMode = helpMode,
                onToggleHelpMode = onToggleHelp,
                nav = nav,
                onRequestPermissions = ::requestCameraPermissions,
                prompterBandFraction = PrompterLayout.BAND_FRACTION,
                prompterSideFraction = PrompterLayout.SIDE_FRACTION,
                prompterOverlay = { _ ->
                    val video by videoViewModel.state.collectAsStateWithLifecycle()
                    val measures by videoViewModel.telemetry.collectAsStateWithLifecycle()
                    PrompterOverlay(
                        prompterViewModel,
                        timecode = if (video.recording) measures.timecode else null,
                        helpMode = helpMode,
                        onToggleHelp = onToggleHelp,
                        onCameraSettings = { videoViewModel.setShowSettings(true) },
                        onOpenScripts = { leaveCamera(Route.SCRIPTS) },
                    )
                },
            )
            val recording = videoViewModel.state.collectAsStateWithLifecycle().value.recording
            val turn by videoViewModel.orientation.collectAsStateWithLifecycle()
            RotatedFrame(turn, Modifier.fillMaxSize()) {
                PrompterSheets(prompterViewModel, recording, onOpenScripts = { leaveCamera(Route.SCRIPTS) })
            }
            BackHandler(enabled = prompterViewModel.state.collectAsStateWithLifecycle().value.settingsOpen) { prompterViewModel.setSettingsOpen(false) }
        }
    }

    /**
     * Sair da câmera fecha as folhas abertas; gravando, não sai (a gravação continua na tela) e avisa por quê.
     * @param latest a galeria abre já na captura mais nova, em tela cheia (toque na miniatura).
     */
    private fun leaveCamera(target: Route, latest: Boolean = false) {
        if (videoViewModel.state.value.recording) {
            videoViewModel.showNotice("Pare a gravação para sair da câmera.")
            return
        }
        videoViewModel.setShowSettings(false)
        prompterViewModel.setSettingsOpen(false)
        if (target == Route.GALLERY) askMediaPermission()
        galleryOpensLatest = latest
        route = target
    }

    /**
     * O botão Permitir do visor. Enquanto o Android ainda pergunta, pede de novo; quando ele não pergunta
     * mais (negado duas vezes), abre a tela do app nos ajustes do celular, onde a permissão é liberada.
     */
    private fun requestCameraPermissions() {
        val missing = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            videoViewModel.onForeground()
            return
        }
        if (missing.any { androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(this, it) }) {
            cameraPermissions.launch(missing.toTypedArray())
        } else {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
    }

    private fun openPrompter() {
        route = Route.CAMERA
        videoViewModel.setMode(CameraMode.PROMPTER)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    /** Texto ou arquivo compartilhado por outro app vira roteiro e abre direto no teleprompter. */
    private fun handleIncoming(intent: Intent?) {
        intent ?: return
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        when (intent.action) {
            Intent.ACTION_SEND -> when {
                stream != null -> prompterViewModel.import(stream) { doc -> if (doc != null) openPrompter() }
                !intent.getStringExtra(Intent.EXTRA_TEXT).isNullOrBlank() -> {
                    if (prompterViewModel.createFromText(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), intent.getStringExtra(Intent.EXTRA_SUBJECT)) != null) openPrompter()
                }
            }
            Intent.ACTION_VIEW -> intent.data?.let { uri -> prompterViewModel.import(uri) { doc -> if (doc != null) openPrompter() } }
        }
    }

    /**
     * Botões físicos na câmera. Volume fotografa ou grava, como nas câmeras dos fabricantes. No
     * teleprompter, volume e controles de apresentação andam pelo texto, e espaço/enter/play começa e pausa.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!cameraKey(keyCode)) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) {
            val prompter = videoViewModel.state.value.mode == CameraMode.PROMPTER
            when {
                prompter && keyCode in PLAY_KEYS -> prompterViewModel.toggleRunning()
                prompter -> prompterViewModel.remoteStep(keyCode in FORWARD_KEYS)
                else -> videoViewModel.hardwareShutter()
            }
        }
        return true
    }

    /** O soltar da tecla também é da câmera: senão o volume do sistema mudaria junto. */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = cameraKey(keyCode) || super.onKeyUp(keyCode, event)

    private fun cameraKey(code: Int): Boolean {
        if (route != Route.CAMERA) return false
        return if (videoViewModel.state.value.mode == CameraMode.PROMPTER) {
            code in FORWARD_KEYS || code in BACKWARD_KEYS || code in PLAY_KEYS
        } else {
            code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
        }
    }

    override fun onResume() {
        super.onResume()
        if (orientation.canDetectOrientation()) orientation.enable()
    }

    override fun onPause() {
        super.onPause()
        orientation.disable()
    }

    private fun versionCode(): Long = runCatching { packageManager.getPackageInfo(packageName, 0).longVersionCode }.getOrDefault(0L)

    private fun askMediaPermission() {
        val needed = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = needed.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) mediaPermissions.launch(missing.toTypedArray())
    }

    private fun openMedia(item: MediaItem) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(item.uri, if (item.isVideo) "video/*" else "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(view) }
    }

    private fun shareMedia(item: MediaItem) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (item.isVideo) "video/mp4" else "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, item.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Compartilhar"))
    }

    private fun shareDiagnostic(report: DiagnosticReport) {
        val uri = report.savedUri ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, "Autodiagnóstico FG Cine")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Compartilhar relatório"))
    }

    private fun shareReport(state: ProbeUiState.Finished) {
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_SUBJECT, "Relatório da sonda FG Cine: ${state.export.baseName}")
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, probeViewModel.shareUris(state.export))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Compartilhar relatório"))
    }

    /** O recorte da câmera frontal só pode ser lido da janela aberta. */
    private fun readDisplaySnapshot(): DisplaySnapshot {
        val insets = window.decorView.rootWindowInsets
        val cutout = insets?.displayCutout
        return DisplaySnapshot(
            cutoutRects = cutout?.boundingRects?.map { it.toShortString() }.orEmpty(),
            safeInsets = cutout?.let { "esq ${it.safeInsetLeft}, topo ${it.safeInsetTop}, dir ${it.safeInsetRight}, base ${it.safeInsetBottom}" }.orEmpty(),
            waterfallInsets = if (Build.VERSION.SDK_INT >= 30) cutout?.waterfallInsets?.toString().orEmpty() else "",
            rotation = @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation,
        )
    }

    private companion object {
        val FORWARD_KEYS = setOf(
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT,
        )
        val BACKWARD_KEYS = setOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )
        val PLAY_KEYS = setOf(
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK,
        )
    }
}

/** Na primeira abertura de uma versão nova, oferece o autodiagnóstico. */
@Composable
private fun OfferDiagnostic(turn: Int, onRun: () -> Unit, onLater: () -> Unit) {
    Dialog(onDismissRequest = onLater) {
        Column(
            Modifier.quarterTurn(turn).clip(FgShapes.Sheet).background(FgColors.Surface).padding(22.dp).width(320.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Versão nova instalada", style = FgType.Title)
            Text(
                "Quer rodar o autodiagnóstico agora? Ele grava e confere sozinho cada formato, a foto, os microfones e o teleprompter, e diz o que não está certo. Leva alguns minutos.",
                style = FgType.Body,
            )
            FgButton("Rodar agora", HelpIds.DIAG_RUN, onRun, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
            FgButton("Depois", HelpIds.GENERAL_BACK, onLater, Modifier.fillMaxWidth(), style = FgButtonStyle.QUIET)
        }
    }
}
