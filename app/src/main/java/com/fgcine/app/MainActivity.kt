package com.fgcine.app

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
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
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.app.diagnostics.DiagnosticReport
import com.fgcine.app.diagnostics.DiagnosticScreen
import com.fgcine.app.diagnostics.DiagnosticUiState
import com.fgcine.app.diagnostics.DiagnosticViewModel
import com.fgcine.app.gallery.GalleryScreen
import com.fgcine.app.gallery.GalleryViewModel
import com.fgcine.app.gallery.MediaItem
import com.fgcine.app.voice.VoiceControlViewModel
import com.fgcine.core.capabilities.probe.DisplaySnapshot
import com.fgcine.core.help.HelpCatalog
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgTheme
import com.fgcine.designsystem.HelpSheet
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.RotatedFrame
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.library.ScriptDoc
import com.fgcine.feature.teleprompter.ui.PrompterOverlay
import com.fgcine.feature.teleprompter.ui.PrompterSheets
import com.fgcine.feature.teleprompter.ui.ScriptEditorScreen
import com.fgcine.feature.teleprompter.ui.ScriptLibraryScreen
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.ui.CameraNav
import com.fgcine.feature.video.ui.CameraScreen

/** As telas do app. O número diz para que lado a troca desliza: para dentro ou de volta. */
enum class Route(val depth: Int) { CAMERA(0), SCRIPTS(1), EDITOR(2), GALLERY(1), DIAGNOSTICS(1), PROBE(1) }

class MainActivity : ComponentActivity() {
    private val probe: ProbeViewModel by viewModels()
    private val camera: CameraViewModel by viewModels()
    private val prompter: TeleprompterViewModel by viewModels()
    private val diagnostics: DiagnosticViewModel by viewModels()
    private val gallery: GalleryViewModel by viewModels()
    private val voice: VoiceControlViewModel by viewModels()

    private var route by mutableStateOf(Route.CAMERA)
    private var galleryOpensLatest by mutableStateOf(false)
    private var editing by mutableStateOf<ScriptDoc?>(null)

    /** A sonda roda com ou sem permissão: o que faltar aparece no relatório como "sem permissão". */
    private val probePermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { probe.start(readDisplaySnapshot()) }

    /** Sem microfone o vídeo grava mudo e o teleprompter não ouve; sem câmera, a tela explica o que falta. */
    private val cameraPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { camera.onForeground() }

    /** O que fazer quando a pessoa deixar o app falar com aparelhos da rede. */
    private var afterNetwork: (() -> Unit)? = null
    private val networkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) afterNetwork?.invoke() else camera.showNotice("Sem essa permissão, o Android não deixa o app encontrar a TV.")
        afterNetwork = null
    }

    /** Ler a galeria inteira só serve para ver clipes de uma instalação anterior do app. */
    private val mediaPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { gallery.refresh() }

    /** Arquivos de outra instalação só saem com a confirmação do próprio Android; a galeria continua com a resposta. */
    private val systemDelete = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result -> gallery.onConsentResult(result.resultCode == RESULT_OK) }

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) camera.deviceOrientation = degrees
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // O fundo é sempre escuro: as barras do sistema não seguem o tema claro do aparelho.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        // O teleprompter e os comandos de voz ouvem pela mesma captura de som da câmera. Eles recebem funções do
        // ViewModel, nunca da Activity, que pode ser recriada.
        val cam = camera
        prompter.bind(cam.audioHub, { cam.clockIsBootTime }, cam::addMarker)
        voice.bind(cam.audioHub, { cam.clockIsBootTime }, cam::onVoiceCommand)
        // Fora da câmera (galeria, vídeo tocando), os botões de volume mexem no som de mídia, não no toque.
        volumeControlStream = AudioManager.STREAM_MUSIC
        if (savedInstanceState == null) handleIncoming(intent)

        setContent {
            val context = LocalContext.current
            val catalog = remember { HelpCatalog.load(context) }
            var helpId by remember { mutableStateOf<String?>(null) }
            var helpMode by rememberSaveable { mutableStateOf(false) }
            val probeState by probe.state.collectAsStateWithLifecycle()
            val diagnosticState by diagnostics.state.collectAsStateWithLifecycle()
            ListenForCommands()
            AskAndroidToDelete()
            FitWindow(busy = route == Route.PROBE && probeState is ProbeUiState.Running || route == Route.DIAGNOSTICS && diagnosticState is DiagnosticUiState.Running)
            LaunchedEffect(Unit) {
                val missing = missing(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                if (missing.isNotEmpty()) cameraPermissions.launch(missing)
            }

            FgTheme {
                CompositionLocalProvider(LocalHelpRequest provides { helpId = it }, LocalHelpMode provides helpMode) {
                    AnimatedContent(
                        route,
                        // Uma tela entra por cima da que fica, e na volta sai de cima dela. A de baixo não se mexe: a imagem
                        // da câmera é uma camada à parte do sistema, que não desliza nem some junto com o resto.
                        transitionSpec = {
                            val forward = targetState.depth >= initialState.depth
                            val slide = tween<IntOffset>(PAGE_MS, easing = FastOutSlowInEasing)
                            val stays = fadeOut(tween(PAGE_MS), targetAlpha = 0.99f)
                            val move = if (forward) slideInHorizontally(slide) { it } togetherWith stays else EnterTransition.None togetherWith slideOutHorizontally(slide) { it }
                            move.apply { targetContentZIndex = targetState.depth.toFloat() }
                        },
                        modifier = Modifier.fillMaxSize().background(FgColors.Black),
                        label = "tela",
                    ) { screen ->
                        when (screen) {
                            Route.CAMERA -> CameraRoute(helpMode, onToggleHelp = { helpMode = !helpMode })
                            Route.SCRIPTS -> ScriptLibraryScreen(
                                prompter, onBack = { route = Route.CAMERA }, onUse = ::openPrompter,
                                onEdit = { doc ->
                                    editing = doc
                                    route = Route.EDITOR
                                },
                            )
                            Route.EDITOR -> ScriptEditorScreen(prompter, editing, onDone = { route = Route.SCRIPTS }, onUse = ::openPrompter)
                            Route.GALLERY -> GalleryScreen(gallery, newest = camera.state.collectAsStateWithLifecycle().value.latestCapture, startAtNewest = galleryOpensLatest, onBack = { route = Route.CAMERA }, onOpen = ::openMedia, onShare = ::shareMedia)
                            Route.DIAGNOSTICS -> {
                                BackHandler { if (!diagnostics.running) route = Route.CAMERA }
                                DiagnosticScreen(diagnostics, onBack = { route = Route.CAMERA }, onShare = ::shareDiagnostic)
                            }
                            Route.PROBE -> {
                                val partial by probe.partialMessage.collectAsStateWithLifecycle()
                                BackHandler { if (probeState !is ProbeUiState.Running) route = Route.CAMERA }
                                ProbeScreen(
                                    probeState, partial,
                                    onStart = { probePermissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                                    onShare = ::shareReport, onExportPartial = probe::exportPartial, onClearSkips = probe::clearSkips, onBack = { route = Route.CAMERA },
                                )
                            }
                        }
                    }
                    val turn by camera.orientation.collectAsStateWithLifecycle()
                    RotatedFrame(if (route == Route.CAMERA) turn else 0, Modifier.fillMaxSize()) { HelpSheet(helpId?.let { catalog[it] }) { helpId = null } }
                    BackHandler(enabled = helpId != null) { helpId = null }
                }
            }
        }
    }

    /** Comandos de voz: só com a câmera na tela, o app em primeiro plano e a opção ligada. */
    @Composable
    private fun ListenForCommands() {
        val wanted = camera.state.collectAsStateWithLifecycle().value.settings.voiceCommands
        val lifecycleState by lifecycle.currentStateFlow.collectAsState()
        val visible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
        LaunchedEffect(route, wanted, visible) { voice.setListening(wanted && visible && route == Route.CAMERA) }
        val status by voice.status.collectAsState()
        val error by voice.error.collectAsState()
        LaunchedEffect(status, error) {
            camera.setVoiceStatus(
                when (status) {
                    VoiceControlViewModel.Status.DESLIGADO -> null
                    VoiceControlViewModel.Status.CARREGANDO -> "Carregando o reconhecimento de voz…"
                    VoiceControlViewModel.Status.OUVINDO -> "Ouvindo os comandos."
                    VoiceControlViewModel.Status.ERRO -> error ?: "Os comandos de voz não funcionaram."
                },
            )
        }
    }

    @Composable
    private fun AskAndroidToDelete() {
        val consent by gallery.consent.collectAsStateWithLifecycle()
        LaunchedEffect(consent) {
            consent?.let { request -> runCatching { systemDelete.launch(IntentSenderRequest.Builder(request.sender).build()) }.onFailure { gallery.onConsentResult(false) } }
        }
    }

    /**
     * A câmera fica em retrato e gira só o que está por cima, como nas câmeras do sistema: a imagem não pisca nem
     * encolhe ao deitar o celular. A barra de status some nela, para a imagem ir até o alto. As outras telas giram de
     * verdade e mostram a barra. Os ajustes, que são uma página inteira por cima da câmera, também a mostram; deitados,
     * não: ela ficaria de lado.
     */
    @Composable
    private fun FitWindow(busy: Boolean) {
        val onCamera = route == Route.CAMERA
        val settings = camera.state.collectAsStateWithLifecycle().value.panel == CameraPanel.SETTINGS
        val upright = camera.orientation.collectAsStateWithLifecycle().value == 0
        val bare = onCamera && !(settings && upright)
        LaunchedEffect(onCamera) { requestedOrientation = if (onCamera) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_FULL_USER }
        LaunchedEffect(bare) {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (bare) hide(WindowInsetsCompat.Type.statusBars()) else show(WindowInsetsCompat.Type.statusBars())
            }
        }
        LaunchedEffect(busy) { if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    @Composable
    private fun CameraRoute(helpMode: Boolean, onToggleHelp: () -> Unit) {
        val nav = remember(onToggleHelp) {
            CameraNav(
                openProbe = { leaveCamera(Route.PROBE) },
                openDiagnostics = { leaveCamera(Route.DIAGNOSTICS) },
                openGallery = { leaveCamera(Route.GALLERY) },
                openScripts = { leaveCamera(Route.SCRIPTS) },
                openLatest = { leaveCamera(Route.GALLERY, latest = true) },
                requestPermissions = ::requestCameraPermissions,
                toggleHelp = onToggleHelp,
                openPrompterSettings = { prompter.setSettingsOpen(true) },
                useLocalNetwork = ::useLocalNetwork,
            )
        }
        Box(Modifier.fillMaxSize()) {
            CameraScreen(camera, helpMode, nav) { space ->
                PrompterOverlay(prompter, lens = (space.band - space.image.top).coerceAtLeast(0f).dp, controls = (space.image.bottom - space.visibleBottom).coerceAtLeast(0f).dp, onOpenScripts = { leaveCamera(Route.SCRIPTS) })
            }
            val recording = camera.state.collectAsStateWithLifecycle().value.recording
            LaunchedEffect(recording) { prompter.onRecording(recording) }
            val turn by camera.orientation.collectAsStateWithLifecycle()
            RotatedFrame(turn, Modifier.fillMaxSize()) { PrompterSheets(prompter, recording, onOpenScripts = { leaveCamera(Route.SCRIPTS) }) }
            val open = prompter.state.collectAsStateWithLifecycle().value
            BackHandler(enabled = open.stats != null && !recording) { prompter.dismissStats() }
            BackHandler(enabled = open.settingsOpen) { prompter.setSettingsOpen(false) }
        }
    }

    /**
     * Sair da câmera fecha o que está aberto nela; gravando, não sai, e o aviso diz por quê.
     * @param latest a galeria abre já na captura mais nova, em tela cheia (toque na miniatura).
     */
    private fun leaveCamera(target: Route, latest: Boolean = false) {
        if (camera.state.value.recording) {
            camera.showNotice("Pare a gravação para sair da câmera.")
            return
        }
        // Quem saiu pelos ajustes volta para eles, na mesma página.
        if (camera.state.value.panel != CameraPanel.SETTINGS) camera.closePanel()
        prompter.setSettingsOpen(false)
        if (target == Route.GALLERY) askMediaPermission()
        galleryOpensLatest = latest
        route = target
    }

    private fun missing(vararg wanted: String): Array<String> = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    /**
     * O botão Permitir. Enquanto o Android ainda pergunta, pede de novo; quando ele não pergunta mais (negado duas
     * vezes), abre a tela do app nos ajustes do celular, onde a permissão é liberada.
     */
    private fun requestCameraPermissions() {
        val missing = missing(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        when {
            missing.isEmpty() -> camera.onForeground()
            missing.any { androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(this, it) } -> cameraPermissions.launch(missing)
            else -> runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
        }
    }

    private fun useLocalNetwork(then: () -> Unit) {
        if (Build.VERSION.SDK_INT < 37 || missing(LOCAL_NETWORK).isEmpty()) return then()
        afterNetwork = then
        networkPermission.launch(LOCAL_NETWORK)
    }

    private fun openPrompter() {
        route = Route.CAMERA
        camera.closePanel()
        camera.setMode(CameraMode.PROMPTER)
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
                stream != null -> prompter.import(stream) { doc -> if (doc != null) openPrompter() }
                !intent.getStringExtra(Intent.EXTRA_TEXT).isNullOrBlank() -> {
                    if (prompter.createFromText(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), intent.getStringExtra(Intent.EXTRA_SUBJECT)) != null) openPrompter()
                }
            }
            Intent.ACTION_VIEW -> intent.data?.let { uri -> prompter.import(uri) { doc -> if (doc != null) openPrompter() } }
        }
    }

    /**
     * Botões físicos na câmera. Volume fotografa ou grava, como nas câmeras dos fabricantes. No teleprompter, volume e
     * controles de apresentação andam pelo texto, e espaço, enter ou play começa e pausa.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!cameraKey(keyCode)) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) {
            val reading = camera.state.value.mode == CameraMode.PROMPTER
            when {
                reading && keyCode in PLAY_KEYS -> prompter.toggleRunning()
                reading -> prompter.remoteStep(keyCode in FORWARD_KEYS)
                else -> camera.hardwareShutter()
            }
        }
        return true
    }

    /** O soltar da tecla também é da câmera: senão o volume do sistema mudaria junto. */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = cameraKey(keyCode) || super.onKeyUp(keyCode, event)

    private fun cameraKey(code: Int): Boolean {
        // Com um campo de texto ou uma página aberta por cima, as teclas são de quem está digitando.
        if (route != Route.CAMERA || camera.state.value.panel == CameraPanel.SETTINGS) return false
        return if (camera.state.value.mode == CameraMode.PROMPTER) code in FORWARD_KEYS || code in BACKWARD_KEYS || code in PLAY_KEYS else code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
    }

    override fun onResume() {
        super.onResume()
        if (orientation.canDetectOrientation()) orientation.enable()
    }

    override fun onPause() {
        super.onPause()
        orientation.disable()
    }

    private fun askMediaPermission() {
        val missing = if (Build.VERSION.SDK_INT >= 33) missing(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES) else missing(Manifest.permission.READ_EXTERNAL_STORAGE)
        // Uma vez só: as capturas desta instalação aparecem sem ela, e repetir a pergunta a cada visita cansa.
        val asked = getSharedPreferences("galeria", MODE_PRIVATE)
        if (missing.isEmpty() || asked.getBoolean("permissao_pedida", false)) return
        asked.edit().putBoolean("permissao_pedida", true).apply()
        mediaPermissions.launch(missing)
    }

    private fun openMedia(item: MediaItem) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(item.uri, if (item.isVideo) "video/*" else "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(view) }
    }

    private fun shareMedia(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val videos = items.count { it.isVideo }
        val kind = if (videos == items.size) "video/mp4" else if (videos == 0) "image/jpeg" else "*/*"
        val send = if (items.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, items[0].uri)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.uri }))
        }
        send.setType(kind).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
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
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, probe.shareUris(state.export))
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
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

        /** Quanto dura a troca de tela. */
        const val PAGE_MS = 320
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
