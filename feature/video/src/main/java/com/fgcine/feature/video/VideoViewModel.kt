package com.fgcine.feature.video

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.MicInput
import com.fgcine.core.audio.MicKind
import com.fgcine.core.audio.MicRoute
import com.fgcine.core.audio.MicRouter
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.color.Look
import com.fgcine.core.color.LookLibrary
import com.fgcine.core.color.PhotoProcessing
import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.options.CodecOption
import com.fgcine.core.capabilities.options.FrameRateOption
import com.fgcine.core.capabilities.options.LensOption
import com.fgcine.core.capabilities.options.ResolutionOption
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.storage.SettingsStore
import com.fgcine.core.storage.StorageMath
import com.fgcine.core.thermal.DeviceVitals
import com.fgcine.core.thermal.VitalsReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Os modos do carrossel da câmera. */
enum class CameraMode(val label: String) {
    FOTO("FOTO"),
    VIDEO("VÍDEO"),
    PRO("PRO"),
    PROMPTER("PROMPTER"),
}

data class VideoUiState(
    val hasCameraPermission: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val cameraReady: Boolean = false,
    val settings: VideoSettings = VideoSettings(),
    val resolutions: List<ResolutionOption> = emptyList(),
    val frameRates: List<FrameRateOption> = emptyList(),
    val codecs: List<CodecOption> = emptyList(),
    val lenses: List<LensOption> = emptyList(),
    val selectedLens: Int = 0,
    val canFlip: Boolean = false,
    val isFront: Boolean = false,
    val zoomRatio: Float = 1f,
    val bitrateBps: Int = 0,
    val megabytesPerMinute: Long = 0,
    /** O limite do codificador do aparelho em Mbps, quando a qualidade mais alta bate nele; 0 se não bate. */
    val bitrateCapMbps: Int = 0,
    val recording: Boolean = false,
    /** A câmera está sendo reaberta (troca de modo, de lente, de câmera ou de ajuste): o toque foi aceito. */
    val opening: Boolean = false,
    val locked: Boolean = false,
    val message: String? = null,
    val messageStays: Boolean = false,
    /** O aviso é de problema (ícone e borda de alerta), não só uma informação. */
    val messageWarns: Boolean = false,
    val lastClipSummary: String? = null,
    val lastClip: Uri? = null,
    val showSettings: Boolean = false,
    val screenDark: Boolean = false,
    val heatMode: Boolean = false,
    val canKeepRate: Boolean = false,
    val mic: MicInput? = null,
    val bluetoothAvailable: Boolean = false,
    val mode: CameraMode = CameraMode.VIDEO,
    /** Largura sobre altura da imagem do sensor no visor. */
    val sensorAspect: Float = 16f / 9f,
    val manual: ManualControls = ManualControls(),
    val evRange: IntRange = 0..0,
    val evStep: Float = 0f,
    val isoRange: IntRange? = null,
    val exposureRangeNs: LongRange? = null,
    val minFocusDiopters: Float = 0f,
    val awbModes: List<Int> = emptyList(),
    val photoBusy: Boolean = false,
    val lastPhoto: Uri? = null,
    val countdown: Int = 0,
    val lastIso: Int? = null,
    val lastExposureNs: Long? = null,
    val looks: List<Look> = emptyList(),
    /** 4K a 60 vai direto ao codificador: o look aparece no visor, mas não no arquivo. */
    val directPath: Boolean = false,
    /** Câmera em espera depois de minutos sem uso: poupa bateria e calor. Um toque volta. */
    val standby: Boolean = false,
    /** A lente que foca mais perto (supermacro), se o aparelho tiver uma. */
    val macroLens: LensOption? = null,
    val macroActive: Boolean = false,
    /** A cena atual passada por cada look, para escolher vendo o resultado. Chave: id do look, ou "" para o natural. */
    val lookThumbs: Map<String, android.graphics.Bitmap> = emptyMap(),
    /** O último comando de voz entendido, para mostrar na tela e vibrar. */
    val voiceHeard: VoiceHeard? = null,
    /** Como estão os comandos de voz (carregando, ouvindo, erro), para os ajustes; nulo se desligados. */
    val voiceStatus: String? = null,
    /** A câmera aberta tem flash. */
    val hasFlash: Boolean = false,
    /** A luz contínua do vídeo está acesa. Apaga ao sair da câmera. */
    val torch: Boolean = false,
    /** Compensação de exposição do toque no visor (em passos da câmera), fora do modo Pro. */
    val quickEv: Int = 0,
    /** A foto ou o vídeo mais novo do app: a miniatura que leva à galeria. */
    val latestCapture: Uri? = null,
    /** As permissões já foram conferidas: antes disso, o visor não acusa a falta de nenhuma. */
    val permissionsChecked: Boolean = false,
)

/**
 * As medições que mudam várias vezes por segundo (taxa, som, tempo, bateria). Ficam fora do [VideoUiState]
 * para a tela inteira não ser refeita a cada medição: só os mostradores leem daqui, e os controles respondem
 * ao toque sem disputar a vez com eles.
 */
data class VideoTelemetry(
    val timecode: String = "00:00:00:00",
    val realFps: Double = 0.0,
    val fpsIsLow: Boolean = false,
    val gaps: Int = 0,
    val peakLeft: Float = 0f,
    val peakRight: Float = 0f,
    val vitals: DeviceVitals = DeviceVitals(0, null, null, false),
    val storageLeft: String = "",
)

/** O flash das fotos. A luz contínua do vídeo é só ligada ou desligada. */
enum class PhotoFlash(val label: String) {
    OFF("Flash desligado"),
    AUTO("Flash automático"),
    ON("Flash ligado"),
    TORCH("Luz contínua ligada"),
}

val VideoSettings.flash: PhotoFlash get() = PhotoFlash.entries.firstOrNull { it.name == photoFlash } ?: PhotoFlash.OFF

/** A compensação de exposição em vigor: a do painel Pro, ou a do toque no visor. */
val VideoUiState.exposureSteps: Int get() = if (mode == CameraMode.PRO) manual.evSteps else quickEv

/** Um comando de voz entendido: [done] diz se foi cumprido (senão a mensagem explica por quê). */
data class VoiceHeard(val label: String, val done: Boolean, val atMs: Long = System.currentTimeMillis())

/** O disparador fotografa: modo Foto, ou Pro com os controles valendo para fotos. */
val VideoUiState.photoCapture: Boolean get() = mode == CameraMode.FOTO || (mode == CameraMode.PRO && settings.proPhoto)

class VideoViewModel(app: Application) : AndroidViewModel(app) {
    /** A captura de som única do app: a gravação e o teleprompter ouvem por ela. */
    val audioHub = AudioHub()
    private val engine = VideoEngine(app, audioHub)

    /** O relógio de carimbos da câmera atual, para quem ouve pelo [audioHub] ficar em sincronia. */
    val clockIsBootTime: Boolean get() = engine.clockIsBootTime

    /** Marca um momento no clipe em gravação (retomada, seção). Sem gravação, não faz nada. */
    fun addMarker(label: String) = engine.addMarker(label)
    private val profiles = DeviceProfileStore(app)
    private val store = SettingsStore(app)
    private val vitalsReader = VitalsReader(app)
    private val mics = MicRouter(app)
    private val health = RouteHealth(app)
    private val proven = ProvenRates(app)
    private val lensPrefs = app.getSharedPreferences("lentes", android.content.Context.MODE_PRIVATE)
    private var calibration: Job? = null
    private var macroByAuto = false
    private var photoJob: Job? = null
    private var thumbsGeneration = 0

    /** A câmera, a lente e o zoom de antes de o teleprompter trocar para a frontal: voltam ao sair dele. */
    private class BackCamera(val cameraId: String?, val zoomRatio: Float, val selectedLens: Int, val macroActive: Boolean)
    private var beforePrompter: BackCamera? = null
    private var nearTicks = 0
    private var farTicks = 0
    private val looks = LookLibrary(app)
    private var appliedLook: String? = "nenhum"
    private var activeFeatures: Set<RouteFeature> = emptySet()
    private var currentMeasured: Map<String, List<Int>> = emptyMap()

    /** O mesmo que [currentMeasured], sem descontar a proporção e o log: o que o aparelho alcança nesta câmera. */
    private var currentProven: Map<String, List<Int>> = emptyMap()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Uma operação de câmera por vez: abrir e fechar se atropelando é a causa clássica de travamento. */
    private val operations = Mutex()
    private val clock = Dispatchers.Default

    private val _state = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(VideoTelemetry())

    /** Taxa, som, tempo e bateria: mudam o tempo todo, e só os mostradores leem. */
    val telemetry: StateFlow<VideoTelemetry> = _telemetry.asStateFlow()

    private val _histogram = MutableStateFlow<IntArray?>(null)

    /** O histograma do visor, se estiver ligado. */
    val histogram: StateFlow<IntArray?> = _histogram.asStateFlow()

    /** Pedidos de reabrir a câmera: cada um tem um número, e só o mais novo é cumprido. */
    private val reopenTicket = AtomicInteger(0)
    private val saveLock = Mutex()

    private var profile = DeviceProfile()
    private var overrides = DeviceOverrides()
    @Volatile private var requested = VideoSettings()
    private var loaded = false
    private var foreground = false
    private var cameraId: String? = null
    private var ticker: Job? = null
    private var lowFpsTicks = 0
    private var heatNoticeShown = false
    private var rateNoticeShown = false
    @Volatile private var savingStop = false

    /**
     * O Android avisa na hora quando o calor sobe. No nível de emergência ele pode desligar a câmera ou o
     * celular a qualquer momento, e um MP4 interrompido assim não abre: a gravação fecha e salva antes.
     */
    private val thermalListener = android.os.PowerManager.OnThermalStatusChangedListener { status ->
        if (status >= SAVE_THERMAL_STATUS && engine.isRecording) {
            stopToSave("O celular chegou ao limite de calor (nível $status de 6). A gravação foi encerrada e salva antes que o Android desligasse a câmera. Deixe esfriar à sombra antes de continuar.")
        }
    }
    private var idleRateNotice: String? = null
    private var darkAfterTicks = -1
    private var previewSurface: Surface? = null
    private val currentOrientation = AtomicInteger(0)
    @Volatile private var lastInteractionMs = System.currentTimeMillis()

    private val _orientation = MutableStateFlow(0)

    /** Orientação arredondada (0, 90, 180, 270), para os ícones girarem junto com o celular. */
    val orientation: StateFlow<Int> = _orientation.asStateFlow()

    /** Orientação física do aparelho, em graus: decide a rotação gravada no arquivo. */
    var deviceOrientation: Int
        get() = currentOrientation.get()
        set(value) {
            currentOrientation.set(value)
            val snapped = ((value + 45) / 90 % 4) * 90
            // O ícone gira para o lado contrário do aparelho: em 90 graus de celular, -90 no ícone. 270 vira 90.
            _orientation.value = if (snapped == 270) -90 else snapped
        }

    init {
        runCatching {
            app.getSystemService(android.os.PowerManager::class.java)
                .addThermalStatusListener(ContextCompat.getMainExecutor(app), thermalListener)
        }
        _state.update { it.copy(looks = looks.all()) }
        mics.onChange = { refreshMic(announce = true) }
        mics.startWatching()
        refreshMic(announce = false)
        engine.onCameraFailure = { problem ->
            show(problem)
            viewModelScope.launch(clock) {
                operations.withLock {
                    finishRecording()
                    _state.update { it.copy(cameraReady = false) }
                    delay(RECONNECT_DELAY_MS)
                    if (foreground) startCameraLocked()
                }
            }
        }
    }

    /** O microfone que a escolha atual pede. Durante a gravação, o Bluetooth já aberto continua. */
    private fun refreshMic(announce: Boolean) {
        val before = _state.value.mic
        val inputs = runCatching { mics.inputs() }.getOrDefault(emptyList())
        val chosen = MicSelector.choose(inputs, _state.value.settings.micChoice)
        val recording = engine.isRecording
        // O Bluetooth precisa de preparo: um fone que conecta no meio da tomada só entra na próxima.
        val after = if (recording && chosen?.kind == MicKind.BLUETOOTH && before?.kind != MicKind.BLUETOOTH) before else chosen
        _state.update { it.copy(mic = after, bluetoothAvailable = inputs.any { input -> input.kind == MicKind.BLUETOOTH }) }
        if (!recording) audioHub.route = mics.routeFor(after?.takeIf { it.kind != MicKind.BLUETOOTH } ?: inputs.firstOrNull { it.kind == MicKind.INTERNAL })
        val changed = before?.id != after?.id
        if (changed && recording) {
            if (before?.kind == MicKind.BLUETOOTH) mics.closeBluetooth()
            engine.switchMic(mics.routeFor(after))
        }
        if (announce && changed) MicSelector.changeNotice(before, after)?.let { show(it) }
    }

    /** Prepara o microfone antes da gravação. @return o caminho e, se o Bluetooth não respondeu, o aviso para a tela. */
    private suspend fun prepareMic(): Pair<MicRoute, String?> {
        refreshMic(announce = false)
        val wanted = _state.value.mic
        if (wanted?.kind != MicKind.BLUETOOTH) return mics.routeFor(wanted) to null
        show("Conectando o microfone Bluetooth...")
        if (mics.openBluetooth(wanted)) return mics.routeFor(wanted) to null
        val fallback = mics.inputs().firstOrNull { it.kind == MicKind.INTERNAL }
        _state.update { it.copy(mic = fallback) }
        return mics.routeFor(fallback) to "O microfone Bluetooth não respondeu: esta gravação usa o microfone do celular."
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(getApplication(), permission) == PackageManager.PERMISSION_GRANTED

    /** @param stays o aviso fica até um toque. Um resultado com problema não pode sumir sem ser lido. */
    private fun show(message: String?, stays: Boolean = false, warns: Boolean = stays) {
        // Todo aviso mostrado vai também para o registro do aparelho: é o que se lê pelo cabo ao investigar.
        if (message != null) android.util.Log.i(LOG_TAG, "aviso: $message")
        _state.update { it.copy(message = message, messageStays = stays, messageWarns = warns) }
    }

    fun dismissMessage() = show(null)

    /** Um aviso curto no visor, para a tela explicar por que um toque não fez o que se esperava. */
    fun showNotice(message: String) = show(message)

    fun showNoClip() = show("Ainda não há clipe gravado nesta sessão.")

    /** A tela apareceu: carrega o perfil (a sonda pode tê-lo atualizado) e abre a câmera. */
    fun onForeground() {
        lastInteractionMs = System.currentTimeMillis()
        _state.update { it.copy(standby = false) }
        viewModelScope.launch(clock) {
            operations.withLock {
                foreground = true
                _state.update {
                    it.copy(
                        hasCameraPermission = granted(Manifest.permission.CAMERA),
                        hasAudioPermission = granted(Manifest.permission.RECORD_AUDIO),
                        permissionsChecked = true,
                    )
                }
                refreshLatestCapture()
                if (!granted(Manifest.permission.CAMERA)) return@withLock
                runCatching {
                    profile = profiles.load()
                    overrides = profiles.overrides()
                    if (!loaded) {
                        store.readVideoSettings()?.let { saved ->
                            runCatching { json.decodeFromString<VideoSettings>(saved) }.onSuccess { saved ->
                                requested = saved
                                // Ao abrir o app com um projeto ativo, lembra: material novo com nome antigo é fácil de acontecer.
                                if (saved.projectName.isNotBlank()) {
                                    show("Projeto ativo: ${saved.projectName}. As próximas fotos e vídeos vão com esse nome. Para trocar, toque no nome do projeto.", stays = true, warns = false)
                                }
                                val mode = CameraMode.entries.firstOrNull { it.name == saved.mode } ?: CameraMode.VIDEO
                                _state.update { it.copy(mode = mode, settings = saved) }
                            }
                        }
                        loaded = true
                    }
                    val lenses = backLenses()
                    // O teleprompter é lido olhando para a tela: se o app abre nele, abre na câmera frontal.
                    val prompterFront = profile.mainFront?.id?.takeIf { _state.value.mode == CameraMode.PROMPTER }
                    val startId = cameraId ?: prompterFront ?: lenses.firstOrNull { it.label == "1×" }?.cameraId ?: profile.mainBack?.id ?: profile.mainFront?.id
                    cameraId = startId
                    _state.update { it.copy(lenses = lenses, macroLens = VideoOptions.macroLens(profile), canFlip = profile.mainFront != null && profile.mainBack != null) }
                    previewSurface?.let { engine.attachPreview(it) }
                    _state.update { it.copy(opening = true) }
                    startCameraLocked()
                }.onFailure { failure(it) }
                _state.update { it.copy(opening = false) }
                startTicker()
            }
        }
    }

    /** A tela saiu: a câmera é liberada e, se estava gravando, o arquivo fecha direito antes. */
    fun onBackground() {
        viewModelScope.launch(clock) {
            operations.withLock {
                foreground = false
                ticker?.cancel()
                finishRecording()
                runCatching { engine.stopCamera() }
                // A luz apaga com a câmera: ao voltar, ela não acende sozinha.
                _state.update { it.copy(cameraReady = false, torch = false) }
            }
        }
    }

    /** A miniatura da galeria: a captura mais nova do app. Some se ela foi apagada na galeria. */
    private fun refreshLatestCapture() {
        viewModelScope.launch(Dispatchers.IO) {
            val latest = runCatching { engine.latestCapture() }.getOrNull()
            _state.update { it.copy(latestCapture = latest) }
        }
    }

    private fun failure(t: Throwable) {
        if (t is CancellationException) throw t
        android.util.Log.w(LOG_TAG, "falha", t)
        show(t.message ?: t.javaClass.simpleName)
    }

    private fun currentCamera(): CameraFacts? = profile.cameras.firstOrNull { it.id == cameraId }

    /**
     * As taxas medidas além do anúncio da câmera (4K a 60, 2.7K a 60). Um caminho que já estragou a imagem
     * neste aparelho sai de uso; o arriscado só entra depois de aprovado.
     */
    private fun provenFor(camera: CameraFacts): Map<String, List<Int>> =
        if (health.state(RouteFeature.DIRECT) == RouteState.REPROVADO) {
            emptyMap()
        } else {
            ProvenRates.merge(overrides.measuredRates[camera.id].orEmpty(), proven.forCamera(camera.id))
        }

    /**
     * Fora de 16:9 o quadro é recortado pela GPU, e o FG Flat e os looks também são feitos nela: as taxas
     * além do anúncio (caminho direto, sem GPU no arquivo) não valem. Um look escolhido tem que estar no
     * arquivo: por isso ele também tira o caminho direto, em vez de aparecer só no visor.
     */
    private fun needsGpu(settings: VideoSettings): Boolean =
        Aspects.video(settings.videoAspect).id != Aspects.video.first().id || settings.logVideo || settings.lookId != null

    private fun measuredFor(camera: CameraFacts, settings: VideoSettings): Map<String, List<Int>> =
        if (needsGpu(settings)) emptyMap() else provenFor(camera)

    private suspend fun startCameraLocked() {
        val camera = currentCamera() ?: run {
            show("Nenhuma câmera disponível.")
            return
        }
        val measured = measuredFor(camera, requested)
        currentMeasured = measured
        currentProven = provenFor(camera)
        val settings = VideoOptions.coerce(requested, profile, camera, measured)
        _state.update { it.copy(cameraReady = false, locked = false) }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        engine.stopCamera()
        try {
            val mode = _state.value.mode
            val macro = _state.value.macroActive && camera.id == _state.value.macroLens?.cameraId
            if (_state.value.copy(settings = settings).photoCapture) {
                activeFeatures = emptySet()
                engine.startPhotoCamera(
                    camera.id,
                    _state.value.zoomRatio,
                    manual = _state.value.manual.takeIf { mode == CameraMode.PRO },
                    macro = macro,
                    aspectRatio = Aspects.photo(settings.photoAspect).ratio,
                    natural = settings.naturalPhoto,
                    torch = settings.flash == PhotoFlash.TORCH,
                )
                refreshOptions(camera, settings)
                refreshMic(announce = false)
                _state.update {
                    it.copy(cameraReady = true, isFront = camera.isFront, sensorAspect = engine.photoAspect, directPath = false, hasFlash = engine.hasFlash, quickEv = 0)
                }
                refreshManualRanges(camera)
                applyViewTools(_state.value.settings)
                android.util.Log.i(LOG_TAG, "camera ${camera.id} aberta para foto em ${android.os.SystemClock.elapsedRealtime() - startedAt} ms")
                return
            }
            val direct = VideoOptions.usesDirectPath(settings, measured)
            val fpsTag = overrides.videoFpsTag.takeIf { settings.keepRateWhenHot && health.state(RouteFeature.FPS_KEY) != RouteState.REPROVADO }
            val sessionTags = if (direct && health.state(RouteFeature.DIRECT_SESSION_TAGS) == RouteState.APROVADO) overrides.directSessionTags else emptyMap()
            activeFeatures = buildSet {
                if (direct) add(RouteFeature.DIRECT)
                if (sessionTags.isNotEmpty()) add(RouteFeature.DIRECT_SESSION_TAGS)
                if (fpsTag != null) add(RouteFeature.FPS_KEY)
            }
            val manual = _state.value.manual.takeIf { mode == CameraMode.PRO }
            engine.startCamera(camera.id, settings, _state.value.zoomRatio, fpsTag, direct, sessionTags, manual, macro, torch = _state.value.torch)
            val output = if (direct) settings else VideoOptions.output(settings)
            _state.update { it.copy(sensorAspect = output.width.toFloat() / output.height, directPath = direct) }
            refreshManualRanges(camera)
            applyViewTools(settings)
            refreshOptions(camera, settings)
            refreshMic(announce = false)
            val flash = engine.hasFlash
            _state.update { it.copy(cameraReady = true, isFront = camera.isFront, hasFlash = flash, torch = it.torch && flash, quickEv = 0) }
            android.util.Log.i(
                LOG_TAG,
                "camera ${camera.id} aberta em ${android.os.SystemClock.elapsedRealtime() - startedAt} ms: ${settings.width}x${settings.height} a ${settings.fps}, direto=$direct",
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            android.util.Log.w(LOG_TAG, "camera ${camera.id} nao abriu (${settings.width}x${settings.height} a ${settings.fps})", t)
            show("A câmera não abriu: ${t.message}")
        }
    }

    private fun refreshManualRanges(camera: CameraFacts) {
        val (ev, step) = engine.exposureCompensation()
        _state.update {
            it.copy(
                evRange = ev,
                evStep = step,
                isoRange = if (camera.isoMin != null && camera.isoMax != null) camera.isoMin!!..camera.isoMax!! else null,
                exposureRangeNs = if (camera.exposureMinNs != null && camera.exposureMaxNs != null) camera.exposureMinNs!!..camera.exposureMaxNs!! else null,
                minFocusDiopters = camera.minFocusDistanceDiopters ?: 0f,
                awbModes = camera.awbModes.mapNotNull { name -> AWB_MODES[name] },
            )
        }
    }

    private fun refreshOptions(camera: CameraFacts, settings: VideoSettings) {
        val maxBitrate = VideoOptions.maxBitrateBps(profile, settings.mime)
        val bitrate = VideoOptions.bitrateBps(settings, maxBitrate)
        val capMbps = if (VideoOptions.qualityIsCapped(settings, maxBitrate)) maxBitrate / 1_000_000 else 0
        // Uma taxa que o aparelho alcança nunca some da lista: se a proporção ou o log a impedem agora, ela
        // aparece com o motivo, e escolhê-la desfaz o impedimento.
        val usable = VideoOptions.frameRates(camera, settings.width, settings.height, overrides.fpsWarnings, currentMeasured)
        val reachable = VideoOptions.frameRates(camera, settings.width, settings.height, overrides.fpsWarnings, currentProven)
        val rates = reachable.map { option -> if (usable.any { it.fps == option.fps }) option else option.copy(blocked = RATE_NEEDS_PLAIN) }
        _state.update {
            it.copy(
                settings = settings,
                resolutions = VideoOptions.resolutions(profile, camera, currentMeasured),
                frameRates = rates,
                canKeepRate = overrides.videoFpsTag != null && health.state(RouteFeature.FPS_KEY) != RouteState.REPROVADO,
                codecs = VideoOptions.codecs(profile),
                bitrateBps = bitrate,
                megabytesPerMinute = StorageMath.megabytesPerMinute(bitrate),
                bitrateCapMbps = capMbps,
            )
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch(clock) {
            var slowCounter = 0
            while (isActive) {
                tick(slowCounter % VITALS_EVERY_TICKS == 0)
                slowCounter++
                delay(TICK_MS)
            }
        }
    }

    /** Reação gradual ao calor (seção 21.3): tira carga do visor e avisa. O arquivo não muda e a gravação não para. */
    private fun reactToHeat(recording: Boolean, thermal: Int) {
        val hot = recording && thermal >= HOT_THERMAL_STATUS
        if (hot != _state.value.heatMode) {
            engine.setPreviewDivisor(if (hot) HOT_PREVIEW_DIVISOR else 1)
            _state.update { it.copy(heatMode = hot) }
            if (hot && !heatNoticeShown && _state.value.message == null) {
                heatNoticeShown = true
                show("Aparelho quente: o visor passou a mostrar menos quadros para poupar calor. O arquivo não muda.")
            }
        }
        if (!recording) {
            heatNoticeShown = false
            rateNoticeShown = false
            darkAfterTicks = -1
        }
    }

    private fun maybeDarkenScreen(recording: Boolean) {
        if (!recording || !_state.value.settings.darkScreenWhileRecording || darkAfterTicks < 0) return
        if (darkAfterTicks == 0) setScreenDark(true)
        darkAfterTicks--
    }

    /** Apaga a tela durante a gravação: é o que mais tira calor do aparelho. Um toque acende de novo. */
    fun setScreenDark(dark: Boolean) {
        engine.setPreviewEnabled(!dark)
        _state.update { it.copy(screenDark = dark) }
    }

    /**
     * Um comando de voz entendido. Acorda a câmera da espera; se precisa de outro modo (gravar estando na
     * foto, por exemplo), troca e espera a câmera ficar pronta antes de cumprir.
     */
    fun onVoiceCommand(command: VoiceCommand) {
        touch()
        val state = _state.value
        val recording = engine.isRecording
        fun heard(done: Boolean, why: String? = null) {
            _state.update { it.copy(voiceHeard = VoiceHeard(command.label, done)) }
            why?.let { show(it) }
        }
        when (command) {
            VoiceCommand.GRAVAR -> when {
                recording -> heard(false, "Já está gravando.")
                state.photoCapture -> {
                    heard(true)
                    setMode(CameraMode.VIDEO)
                    whenReady { if (!engine.isRecording) toggleRecording() }
                }
                else -> {
                    heard(true)
                    whenReady { if (!engine.isRecording) toggleRecording() }
                }
            }
            VoiceCommand.PARAR -> if (recording) {
                heard(true)
                if (state.screenDark) setScreenDark(false)
                toggleRecording()
            } else {
                heard(false, "Não há gravação em andamento.")
            }
            VoiceCommand.FOTO -> when {
                recording -> heard(false, "Pare a gravação para tirar foto.")
                state.photoCapture -> {
                    heard(true)
                    whenReady { takePhoto() }
                }
                else -> {
                    heard(true)
                    setMode(CameraMode.FOTO)
                    whenReady { takePhoto() }
                }
            }
            VoiceCommand.MODO_FOTO -> if (recording) heard(false, "Pare a gravação para trocar de modo.") else { heard(true); setMode(CameraMode.FOTO) }
            VoiceCommand.MODO_VIDEO -> if (recording) heard(false, "Pare a gravação para trocar de modo.") else { heard(true); setMode(CameraMode.VIDEO) }
            VoiceCommand.VIRAR -> if (recording) heard(false, "Pare a gravação para trocar de câmera.") else { heard(true); flip() }
            VoiceCommand.APAGAR_TELA -> if (recording) {
                heard(true)
                setScreenDark(true)
            } else {
                heard(false, "Por voz, a tela apaga durante a gravação. Parada, a câmera descansa sozinha.")
            }
            VoiceCommand.ACENDER_TELA -> {
                heard(true)
                if (state.screenDark) setScreenDark(false)
            }
        }
    }

    fun setVoiceStatus(text: String?) = _state.update { it.copy(voiceStatus = text) }

    /** Espera a câmera reabrir (troca de modo, saída da espera) e então cumpre o pedido. */
    private fun whenReady(action: () -> Unit) {
        viewModelScope.launch(clock) {
            // A troca de modo ou o despertar já pediram para reabrir: espera essa fila andar.
            delay(VOICE_SETTLE_MS)
            operations.withLock { }
            val ready = kotlinx.coroutines.withTimeoutOrNull(VOICE_READY_TIMEOUT_MS) {
                while (!_state.value.cameraReady || _state.value.standby) delay(50)
                true
            }
            if (ready == true) action() else show("A câmera não ficou pronta a tempo. Tente de novo.")
        }
    }

    /** Qualquer toque, botão ou comando de voz: a câmera não entra em espera. */
    fun touch() {
        lastInteractionMs = System.currentTimeMillis()
        if (_state.value.standby) wake()
    }

    /**
     * Parada há minutos, sem gravar e sem ninguém mexer, a câmera entra em espera, como nas câmeras dos
     * fabricantes. O teleprompter não entra: quem lê não toca na tela.
     */
    private fun maybeStandby(recording: Boolean) {
        val state = _state.value
        if (recording || state.standby || !state.settings.standbyEnabled || !state.cameraReady || state.mode == CameraMode.PROMPTER) return
        if (System.currentTimeMillis() - lastInteractionMs < STANDBY_MS) return
        viewModelScope.launch(clock) {
            operations.withLock {
                if (engine.isRecording || !foreground) return@withLock
                runCatching { engine.stopCamera() }
                _state.update { it.copy(standby = true, cameraReady = false) }
            }
        }
    }

    private fun wake() {
        _state.update { it.copy(standby = false) }
        restartCamera()
    }

    private fun tick(readVitals: Boolean) {
        val recording = engine.isRecording
        maybeStandby(recording)
        watchMacro(recording)
        reactToHeat(recording, _telemetry.value.vitals.thermalStatus)
        maybeDarkenScreen(recording)
        val fps = if (recording) engine.recordingFps else engine.inputFps
        val target = _state.value.settings.fps
        // A taxa só importa para o vídeo: no modo Foto, o visor mais lento não muda a foto e não merece aviso.
        val video = !_state.value.photoCapture
        lowFpsTicks = if (video && fps > 0 && fps < target * LOW_FPS_RATIO) lowFpsTicks + 1 else 0
        val free = if (readVitals) engine.freeBytes() else -1L
        val bitrate = _state.value.bitrateBps
        if (_state.value.recording != recording) _state.update { it.copy(recording = recording) }
        _telemetry.update { now ->
            now.copy(
                timecode = if (recording) Timecode.format(engine.recordingElapsedNs, target) else now.timecode,
                realFps = fps,
                // Só depois de um tempo abaixo do pedido: oscilação normal não deve assustar.
                fpsIsLow = lowFpsTicks >= LOW_FPS_TICKS,
                gaps = engine.recordingGaps,
                peakLeft = engine.peakLeft,
                peakRight = engine.peakRight,
                vitals = if (readVitals) vitalsReader.read() else now.vitals,
                storageLeft = if (free >= 0) StorageMath.formatRemaining(StorageMath.remainingSeconds(free, bitrate)) else now.storageLeft,
            )
        }
        if (recording && _telemetry.value.fpsIsLow && !rateNoticeShown) {
            rateNoticeShown = true
            show(RateNotice.whileRecording(fps, _telemetry.value.vitals.thermalStatus), stays = true)
        }
        if (!recording) noticeRateBeforeRecording(fps, target)
        engine.recordingProblem?.let { show("Problema na gravação: $it") }
        engine.pipelineProblem?.let { if (_state.value.message == null) show("Problema na GPU: $it") }
        if (recording && free in 0 until MIN_FREE_BYTES) {
            stopToSave("O espaço está acabando. A gravação foi encerrada e salva para o arquivo não se perder.")
        }
        val vitals = _telemetry.value.vitals
        if (recording && readVitals && !vitals.charging && (vitals.batteryPercent ?: 100) <= SAVE_BATTERY_PERCENT) {
            stopToSave("A bateria está acabando (${vitals.batteryPercent}%). A gravação foi encerrada e salva antes que o celular desligue.")
        }
        if (recording && readVitals && vitals.thermalStatus >= SAVE_THERMAL_STATUS) {
            stopToSave("O celular chegou ao limite de calor (nível ${vitals.thermalStatus} de 6). A gravação foi encerrada e salva antes que o Android desligasse a câmera. Deixe esfriar à sombra antes de continuar.")
        }
    }

    /**
     * Encerra a gravação de propósito para salvar o arquivo inteiro (calor extremo, bateria ou espaço no
     * fim). O motivo fica na tela junto com o resumo do clipe, até um toque.
     */
    private fun stopToSave(reason: String) {
        if (savingStop || !engine.isRecording) return
        savingStop = true
        viewModelScope.launch(clock) {
            try {
                operations.withLock { if (engine.isRecording) finishRecording() }
                _state.update { it.copy(message = listOfNotNull(reason, it.lastClipSummary).joinToString(" "), messageStays = true, messageWarns = true, screenDark = false) }
            } finally {
                savingStop = false
            }
        }
    }

    /**
     * Sem gravar, a câmera já entrega o mesmo que iria para o arquivo. Uma tomada a 20 fps não tem
     * conserto depois, então é melhor saber antes. Aparece uma vez por episódio e sai quando a taxa volta.
     */
    private fun noticeRateBeforeRecording(fps: Double, target: Int) {
        val state = _state.value
        val measures = _telemetry.value
        val notice = idleRateNotice
        if (measures.fpsIsLow && state.cameraReady && notice == null && state.message == null) {
            val text = RateNotice.beforeRecording(fps, target, measures.vitals.thermalStatus)
            idleRateNotice = text
            show(text, stays = true)
        } else if (!measures.fpsIsLow && notice != null) {
            if (state.message == notice) show(null)
            idleRateNotice = null
        }
    }

    fun toggleRecording() {
        viewModelScope.launch(clock) {
            operations.withLock {
                if (engine.isRecording) {
                    finishRecording()
                } else {
                    startRecordingLocked()
                }
            }
        }
    }

    private suspend fun startRecordingLocked() {
        val current = _state.value
        if (!current.cameraReady) return
        if (engine.freeBytes() < MIN_FREE_BYTES) {
            show("Não há espaço para gravar.")
            return
        }
        try {
            val clip = store.nextClip()
            val (route, micNotice) = prepareMic()
            val project = current.settings.projectName.trim()
            engine.startRecording(
                current.settings, current.bitrateBps, project.ifEmpty { DEFAULT_PROJECT }, clip, granted(Manifest.permission.RECORD_AUDIO),
                deviceOrientation, route, activeFeatures, namePrefix = project,
            )
            darkAfterTicks = DARK_AFTER_TICKS
            idleRateNotice = null
            _telemetry.update { it.copy(timecode = "00:00:00:00", gaps = 0) }
            _state.update { it.copy(recording = true, showSettings = false, messageStays = micNotice != null, messageWarns = micNotice != null || !current.hasAudioPermission, message = if (current.hasAudioPermission) micNotice else "Gravando sem som: falta a permissão de microfone.") }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            show("A gravação não começou: ${t.message}")
        }
    }

    private suspend fun finishRecording() {
        val result = try {
            engine.stopRecording()
        } catch (t: Throwable) {
            show("A gravação não fechou direito: ${t.message}")
            null
        } ?: return
        mics.closeBluetooth()
        engine.setPreviewEnabled(true)
        engine.setPreviewDivisor(1)
        if (_state.value.directPath && needsGpu(requested)) restartCamera()
        val target = _state.value.settings.fps
        val belowTarget = result.averageFps < target * LOW_FPS_RATIO
        val text = summary(result, target, belowTarget)
        val hasProblem = !result.saved || result.gaps > 0 || result.lostFrames > 0 || result.problem != null || result.rateChanges.isNotEmpty() || belowTarget ||
            result.syncProblem != null
        _state.update {
            it.copy(
                recording = false,
                screenDark = false,
                heatMode = false,
                lastClip = result.uri ?: it.lastClip,
                latestCapture = result.uri ?: it.latestCapture,
                message = text,
                messageStays = hasProblem,
                messageWarns = hasProblem,
                lastClipSummary = text,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { verifyClip(result, text) }
    }

    /**
     * Confere se o arquivo mostra o que a câmera viu. Se a imagem saiu corrompida, avisa, reprova o
     * recurso suspeito e reabre a câmera pelo caminho seguro.
     */
    private fun verifyClip(result: ClipResult, summaryText: String) {
        val uri = result.uri ?: return result.writeMetadata(null)
        val integrity = runCatching { ClipIntegrity.check(getApplication(), uri, result.references) }.getOrNull()
        result.writeMetadata(integrity)
        val verdict = integrity?.verdict ?: return
        val failed = health.record(result.features, verdict)
        val note = when (verdict) {
            ImageVerdict.CONFERE -> "Imagem conferida."
            ImageVerdict.INCONCLUSIVA -> "A imagem não pôde ser conferida (cena com pouco detalhe)."
            ImageVerdict.CORROMPIDA, ImageVerdict.SEM_QUADRO ->
                "ATENÇÃO: a imagem deste arquivo saiu corrompida e não mostra o que a câmera viu." +
                    (failed?.let { " O app desligou: ${it.label}. As próximas gravações usam o caminho seguro." } ?: "")
        }
        val full = "$summaryText $note"
        val corrupted = verdict == ImageVerdict.CORROMPIDA || verdict == ImageVerdict.SEM_QUADRO
        _state.update { state ->
            state.copy(
                lastClipSummary = if (state.lastClipSummary == summaryText) full else state.lastClipSummary,
                message = if (corrupted) full else if (state.message == summaryText) full else state.message,
                messageStays = if (corrupted) true else state.messageStays,
                messageWarns = if (corrupted) true else state.messageWarns,
            )
        }
        if (corrupted && failed != null && !engine.isRecording) restartCamera()
    }

    private fun summary(result: ClipResult, target: Int, belowTarget: Boolean): String {
        if (!result.saved) return "O clipe não foi salvo. ${result.problem.orEmpty()}".trim()
        val fps = "%.1f".format(Locale.ROOT, result.averageFps)
        val gaps = when (result.gaps) {
            0 -> "nenhum quadro perdido"
            1 -> "1 salto de quadro"
            else -> "${result.gaps} saltos de quadro"
        }
        val drop = result.rateChanges.lastOrNull()?.let { last ->
            val first = result.rateChanges.first()
            val at = "%d:%02d".format(Locale.ROOT, first.atSeconds / 60, first.atSeconds % 60)
            " A câmera reduziu de ${first.fromFps} para ${last.toFps} fps a partir de $at (calor: nível ${result.endThermalStatus} de 6)."
        } ?: if (belowTarget) " ${RateNotice.belowTarget(target, result.endThermalStatus)}" else ""
        val lost = if (result.lostFrames > 0) {
            " ATENÇÃO: só ${result.fileFrames} dos ${result.frames} quadros entraram no arquivo (o codificador não acompanhou). Use uma resolução ou taxa menor."
        } else {
            ""
        }
        val sync = result.syncProblem?.let { " $it" }.orEmpty()
        return "Salvo: ${result.name}. ${result.frames} quadros, média de $fps fps, $gaps.$lost$drop$sync${result.problem?.let { " $it" }.orEmpty()}"
    }

    fun selectLens(index: Int) {
        val lens = _state.value.lenses.getOrNull(index) ?: return
        val sameCamera = lens.cameraId == cameraId && !_state.value.macroActive
        if (engine.isRecording && !sameCamera) {
            show("Para trocar para essa lente, pare a gravação: ela é uma câmera separada.")
            return
        }
        macroByAuto = false
        _state.update { it.copy(selectedLens = index, zoomRatio = lens.zoomRatio, macroActive = false) }
        if (sameCamera) {
            engine.setZoom(lens.zoomRatio)
            if (!engine.isRecording) calibrateTele(lens)
            return
        }
        cameraId = lens.cameraId
        restartCamera()
    }

    /** A bandeja: as lentes do aparelho, com a tele no zoom em que ela realmente assume. */
    private fun backLenses(): List<LensOption> {
        val main = profile.mainBack
        val calibrated = main?.let { lensPrefs.getFloat("tele_${it.id}", 0f).takeIf { value -> value > 0f } }
        return VideoOptions.backLenses(profile, overrides.teleZoomRatio, calibrated)
    }

    /** O sensor da tele dentro da câmera lógica principal: o de maior distância focal. */
    private fun teleSensorId(): String? {
        val main = profile.mainBack ?: return null
        return main.physicalIds.mapNotNull { id -> profile.cameras.firstOrNull { it.id == id } }
            .maxByOrNull { it.focalLengthsMm.maxOrNull() ?: 0f }
            ?.takeIf { (it.focalLengthsMm.maxOrNull() ?: 0f) > (main.focalLengthsMm.maxOrNull() ?: 0f) }
            ?.id
    }

    /**
     * A câmera lógica troca para a tele sozinha, num zoom que o aparelho não informa. Na primeira vez que
     * a tele é escolhida, o app sobe o zoom de 0,1 em 0,1 até ver a tele assumir, e guarda esse ponto: o
     * botão da tele nunca fica num recorte digital da principal.
     */
    private fun calibrateTele(lens: LensOption) {
        val main = profile.mainBack ?: return
        if (lens.cameraId != main.id || lens.digital || lens.zoomRatio <= 1f) return
        if (lensPrefs.getFloat("tele_${main.id}", 0f) > 0f) return
        val tele = teleSensorId() ?: return
        calibration?.cancel()
        calibration = viewModelScope.launch(clock) {
            var ratio = lens.zoomRatio
            val max = minOf(main.zoomRatioMax ?: ratio, ratio + TELE_SEARCH_RANGE)
            while (isActive && ratio <= max + 0.001f && !engine.isRecording) {
                engine.setZoom(ratio)
                _state.update { it.copy(zoomRatio = ratio) }
                delay(TELE_SETTLE_MS)
                val active = engine.lastCapture.activeLens ?: return@launch
                if (active == tele) {
                    lensPrefs.edit().putFloat("tele_${main.id}", ratio).apply()
                    val lenses = backLenses()
                    _state.update { state -> state.copy(lenses = lenses, selectedLens = lenses.indexOfFirst { it.zoomRatio == ratio }.takeIf { it >= 0 } ?: state.selectedLens) }
                    return@launch
                }
                ratio = (kotlin.math.round(ratio * 10f) + 1f) / 10f
            }
        }
    }

    /** O botão da flor: entra ou sai da lente macro. */
    fun toggleMacro() {
        if (_state.value.macroActive) leaveMacro(announce = false) else enterMacro(auto = false)
    }

    private fun enterMacro(auto: Boolean) {
        val macro = _state.value.macroLens ?: return
        if (engine.isRecording) {
            show("Para usar a lente macro, pare a gravação: ela é uma câmera separada.")
            return
        }
        macroByAuto = auto
        cameraId = macro.cameraId
        _state.update { it.copy(macroActive = true, zoomRatio = macro.zoomRatio, selectedLens = -1) }
        restartCamera()
        if (auto) show("Objeto muito perto: passei para a lente macro.")
    }

    private fun leaveMacro(announce: Boolean) {
        val lenses = _state.value.lenses
        val main = lenses.indexOfFirst { it.label == "1×" }.coerceAtLeast(0)
        macroByAuto = false
        cameraId = lenses.getOrNull(main)?.cameraId ?: profile.mainBack?.id
        _state.update { it.copy(macroActive = false, zoomRatio = 1f, selectedLens = main) }
        restartCamera()
        if (announce) show("Objeto longe de novo: voltei para a lente principal.")
    }

    /**
     * Macro automático: na principal, se o foco fica preso no limite de perto sem conseguir focar, troca
     * para a lente macro; se entrou sozinho e o objeto se afasta, volta. Nunca durante a gravação.
     */
    private fun watchMacro(recording: Boolean) {
        val s = _state.value
        if (!s.settings.macroAuto || recording || !s.cameraReady || s.isFront || s.photoBusy || s.mode == CameraMode.PROMPTER || s.macroLens == null) {
            nearTicks = 0
            farTicks = 0
            return
        }
        val info = engine.lastCapture
        val focus = info.focusDiopters ?: return
        val focused = info.afState == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            info.afState == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED
        if (!s.macroActive) {
            val main = currentCamera() ?: return
            val near = main.minFocusDistanceDiopters ?: return
            if (main.id != profile.mainBack?.id || s.zoomRatio > MACRO_MAX_ZOOM || s.locked) {
                nearTicks = 0
                return
            }
            nearTicks = if (focus >= near * MACRO_NEAR_SHARE && !focused) nearTicks + 1 else 0
            if (nearTicks >= MACRO_ENTER_TICKS) {
                nearTicks = 0
                enterMacro(auto = true)
            }
        } else if (macroByAuto) {
            farTicks = if (focus in 0f..MACRO_EXIT_DIOPTERS && focused) farTicks + 1 else 0
            if (farTicks >= MACRO_EXIT_TICKS) {
                farTicks = 0
                leaveMacro(announce = true)
            }
        }
    }

    fun flip() {
        if (engine.isRecording) {
            show("Pare a gravação para trocar de câmera.")
            return
        }
        // Decide pela câmera pedida, não pela que está na tela (que só muda depois de abrir): dois toques
        // seguidos vão e voltam, em vez de irem os dois para a frontal.
        val front = profile.mainFront?.id
        val goingFront = front != null && cameraId != front
        cameraId = if (goingFront) front else profile.mainBack?.id ?: front
        // A pessoa escolheu a câmera: sair do teleprompter não muda mais nada.
        beforePrompter = null
        macroByAuto = false
        _state.update { it.copy(zoomRatio = 1f, macroActive = false, selectedLens = it.lenses.indexOfFirst { lens -> lens.label == "1×" }.coerceAtLeast(0)) }
        restartCamera()
    }

    /**
     * Reabre a câmera com o que está pedido agora. Toques seguidos (modo, lente, virar, ajuste) não fazem
     * fila: cada pedido tem um número e só o mais novo abre a câmera; os que ficaram para trás são pulados,
     * em vez de reabrir uma vez por toque. A tela mostra "abrindo" na hora, para o toque não parecer perdido.
     */
    private fun restartCamera() {
        val mine = reopenTicket.incrementAndGet()
        _state.update { it.copy(opening = true) }
        viewModelScope.launch(clock) {
            operations.withLock {
                try {
                    // Uma gravação que começou enquanto o pedido esperava nunca é derrubada por ele.
                    if (mine == reopenTicket.get() && foreground && !engine.isRecording) startCameraLocked()
                } finally {
                    if (mine == reopenTicket.get()) _state.update { it.copy(opening = false) }
                }
            }
        }
    }

    /** Guarda os ajustes pedidos. Uma gravação por vez e sempre com o valor mais novo: a ordem nunca se inverte. */
    private fun saveRequested() {
        viewModelScope.launch(clock) {
            saveLock.withLock { runCatching { store.writeVideoSettings(json.encodeToString(VideoSettings.serializer(), requested)) } }
        }
    }

    /** Pinça no visor: zoom contínuo dentro da câmera atual. */
    fun pinch(factor: Float) {
        val max = currentCamera()?.zoomRatioMax ?: currentCamera()?.maxDigitalZoom ?: 1f
        val min = currentCamera()?.zoomRatioMin ?: 1f
        val next = (_state.value.zoomRatio * factor).coerceIn(min, max)
        if (next == _state.value.zoomRatio) return
        // A calibração da tele também mexe no zoom: quem está com os dedos na tela manda.
        calibration?.cancel()
        _state.update { it.copy(zoomRatio = next, selectedLens = lensFor(it, next)) }
        engine.setZoom(next)
    }

    /** A lente da bandeja que corresponde a este zoom: a de maior zoom que não passa dele, na câmera aberta. */
    private fun lensFor(state: VideoUiState, zoom: Float): Int {
        if (state.macroActive || state.isFront) return state.selectedLens
        val sameCamera = state.lenses.withIndex().filter { it.value.cameraId == cameraId && !it.value.macro }
        return sameCamera.filter { it.value.zoomRatio <= zoom + 0.01f }.maxByOrNull { it.value.zoomRatio }?.index
            ?: sameCamera.minByOrNull { it.value.zoomRatio }?.index
            ?: state.selectedLens
    }

    /**
     * Clareia ou escurece pelo visor (toque para focar e arraste). No modo Pro é o mesmo EV do painel;
     * nos outros, vale até a câmera ser reaberta (troca de modo, de lente ou de ajuste).
     */
    fun setExposureSteps(steps: Int) {
        val state = _state.value
        if (state.evRange.first == state.evRange.last) return
        val clamped = steps.coerceIn(state.evRange.first, state.evRange.last)
        if (state.mode == CameraMode.PRO) {
            if (clamped != state.manual.evSteps) updateManual { it.copy(evSteps = clamped) }
        } else if (clamped != state.quickEv) {
            _state.update { it.copy(quickEv = clamped) }
            engine.setExposureBias(clamped)
        }
    }

    /**
     * O botão do flash. No vídeo liga e desliga a luz contínua. Na foto passa por desligado, automático,
     * ligado e luz contínua, e a escolha fica guardada.
     */
    fun cycleFlash() {
        val state = _state.value
        if (!state.hasFlash || !state.cameraReady) return
        if (state.photoCapture) {
            val next = PhotoFlash.entries[(state.settings.flash.ordinal + 1) % PhotoFlash.entries.size]
            updatePrefs { it.copy(photoFlash = next.name) }
            engine.setTorch(next == PhotoFlash.TORCH)
            show("${next.label}.")
        } else {
            val on = !state.torch
            _state.update { it.copy(torch = on) }
            engine.setTorch(on)
        }
    }

    fun focusAt(x: Float, y: Float) = engine.focusAtView(x, y)

    /** Toque longo no visor: trava foco e exposição; outro toque longo solta. */
    fun toggleLock(x: Float, y: Float) {
        val lock = !_state.value.locked
        if (lock) engine.focusAtView(x, y)
        engine.setLock(lock)
        _state.update { it.copy(locked = lock) }
    }

    fun setShowSettings(show: Boolean) = _state.update { it.copy(showSettings = show) }

    /** Troca de modo pelo carrossel. O teleprompter usa a câmera frontal, que fica perto do texto. */
    fun setMode(mode: CameraMode) {
        val before = _state.value
        if (engine.isRecording || before.photoBusy || mode == before.mode) return
        val goingFront = mode == CameraMode.PROMPTER && !before.isFront && profile.mainFront != null
        val back = beforePrompter
        if (goingFront) {
            // A frontal abre sem zoom; a câmera, a lente e o zoom de antes ficam guardados para a volta.
            beforePrompter = BackCamera(cameraId, before.zoomRatio, before.selectedLens, before.macroActive)
            cameraId = profile.mainFront?.id
            macroByAuto = false
            _state.update { it.copy(zoomRatio = 1f, macroActive = false) }
        } else if (before.mode == CameraMode.PROMPTER && back != null) {
            beforePrompter = null
            cameraId = back.cameraId
            _state.update { it.copy(zoomRatio = back.zoomRatio, selectedLens = back.selectedLens, macroActive = back.macroActive) }
        }
        _state.update { it.copy(mode = mode, settings = it.settings.copy(mode = mode.name), locked = false) }
        requested = requested.copy(mode = mode.name)
        saveRequested()
        restartCamera()
    }

    /** O botão de disparo: grava no vídeo, fotografa no modo Foto. Na contagem do temporizador, cancela. */
    fun shutter() {
        val state = _state.value
        when {
            state.photoCapture && state.countdown > 0 -> cancelTimer()
            state.photoCapture -> takePhoto()
            else -> toggleRecording()
        }
    }

    /** Botão de volume ou controle remoto: com a câmera em espera só acorda; acordada, dispara. */
    fun hardwareShutter() {
        val asleep = _state.value.standby
        touch()
        if (!asleep) shutter()
    }

    /** Cancela a contagem do temporizador da foto. */
    fun cancelTimer() {
        if (_state.value.countdown > 0) photoJob?.cancel()
    }

    /** Foto, com o temporizador escolhido. A foto sai com o look ativo, se houver. */
    fun takePhoto() {
        if (_state.value.photoBusy || !_state.value.cameraReady) return
        photoJob = viewModelScope.launch(clock) {
            _state.update { it.copy(photoBusy = true) }
            try {
                for (left in _state.value.settings.photoTimer downTo 1) {
                    _state.update { it.copy(countdown = left) }
                    delay(1_000)
                }
                _state.update { it.copy(countdown = 0) }
                val name = "IMG_" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)) + "_FG"
                val settings = _state.value.settings
                val project = settings.projectName.trim()
                val uri = operations.withLock {
                    val flash = _state.value.hasFlash && when (settings.flash) {
                        PhotoFlash.ON -> true
                        PhotoFlash.AUTO -> engine.sceneNeedsFlash
                        else -> false
                    }
                    engine.takePhoto(com.fgcine.core.storage.ClipNaming.withProject(name, project), deviceOrientation, photoProcessor, project, private = settings.privateCapture, flash = flash)
                }
                if (uri == null) show("A foto não saiu. Tente de novo.") else _state.update { it.copy(lastPhoto = uri, latestCapture = uri) }
            } finally {
                _state.update { it.copy(photoBusy = false, countdown = 0) }
            }
        }
    }

    /** Quem aplica o look na foto (definido pelo app, que conhece os looks). */
    @Volatile var photoProcessor: ((ByteArray) -> ByteArray)? = null

    /** Controles manuais do modo Pro, aplicados sem reabrir a câmera. */
    fun updateManual(transform: (ManualControls) -> ManualControls) {
        val next = transform(_state.value.manual)
        _state.update { it.copy(manual = next) }
        if (_state.value.mode == CameraMode.PRO) engine.setManual(next)
    }

    /** Preferências da tela (grade, ferramentas, look, temporizador): guardam sem reabrir a câmera. */
    fun updatePrefs(transform: (VideoSettings) -> VideoSettings) {
        val before = requested
        val shown = _state.value.settings
        val next = transform(shown)
        requested = transform(requested)
        _state.update { it.copy(settings = next) }
        applyViewTools(next)
        onPrefsChanged?.invoke(next)
        saveRequested()
        if (needsGpu(requested) != needsGpu(before)) onLookChangedPath(shown)
    }

    /**
     * Pôr ou tirar o look muda o caminho da gravação nos formatos que vão direto ao codificador (4K na
     * frontal, 4K e 2.7K a 60 na traseira): com look, a imagem passa pela GPU e a resolução ou a taxa pode
     * descer; sem look, o que foi pedido volta. Nunca calado.
     */
    private fun onLookChangedPath(shown: VideoSettings) {
        val withLook = requested.lookId != null
        if (engine.isRecording) {
            if (withLook && _state.value.directPath) show("Neste formato o look não entra no clipe que está gravando. Ele vale a partir da próxima gravação.")
            return
        }
        val camera = currentCamera() ?: return
        val preview = VideoOptions.coerce(requested, profile, camera, measuredFor(camera, requested))
        val sameFormat = preview.width == shown.width && preview.height == shown.height && preview.fps == shown.fps
        if (sameFormat && !_state.value.directPath) return
        _state.update { it.copy(settings = preview) }
        if (!sameFormat && !_state.value.photoCapture) {
            val format = "${preview.width}×${preview.height} a ${preview.fps} quadros por segundo"
            show(
                if (withLook) {
                    "Para o look entrar no arquivo, este formato passou para $format. Sem look, volta ao que estava."
                } else {
                    "Sem look, a gravação voltou para $format."
                },
            )
        }
        restartCamera()
    }

    /** Troca o projeto ativo (vazio volta aos nomes padrão). Não renomeia nada do que já foi gravado. */
    fun setProject(name: String) {
        val clean = name.trim().take(MAX_PROJECT_CHARS)
        updatePrefs { s ->
            val recent = if (clean.isEmpty()) s.recentProjects else (listOf(clean) + s.recentProjects.filter { it != clean }).take(MAX_RECENT_PROJECTS)
            s.copy(projectName = clean, recentProjects = recent)
        }
        show(if (clean.isEmpty()) "Nomes padrão: as próximas capturas não levam projeto." else "Projeto ativo: $clean.")
    }

    /** Avisa o app quando grade, ferramentas ou look mudam, para a GPU acompanhar. */
    @Volatile var onPrefsChanged: ((VideoSettings) -> Unit)? = null

    /** Liga na GPU o look, o realce de foco, a zebra e o histograma escolhidos. */
    private fun applyViewTools(settings: VideoSettings) {
        val pipeline = engine.pipelineControls
        pipeline.peaking = settings.peaking
        pipeline.zebra = settings.zebra
        val log = settings.logVideo && !_state.value.photoCapture
        pipeline.flatFile = log
        pipeline.flatViewCorrected = settings.logViewCorrected
        if (log) saveFlatRestoreLut()
        pipeline.lutStrength = settings.lookStrength
        pipeline.onHistogram = if (settings.histogram) { bins -> _histogram.value = bins } else null
        if (!settings.histogram) _histogram.value = null
        val lookId = settings.lookId
        if (lookId != appliedLook) {
            appliedLook = lookId
            viewModelScope.launch(Dispatchers.Default) {
                val lut = runCatching { looks.lut(lookId) }.getOrNull()
                runCatching { pipeline.setLut(lut?.size ?: 0, lut?.toRgba()) }
                    .onFailure { appliedLook = "nenhum" }
                if (lookId != null && lut == null) show("Esse look não pôde ser carregado. A imagem segue natural.")
            }
        }
        val strength = settings.lookStrength
        // A foto passa pelo acabamento só se precisar: com look ou com proporção diferente da do sensor (4:3).
        val aspect = Aspects.photo(settings.photoAspect).takeIf { it.id != Aspects.photo.first().id }?.ratio
        val workDir = getApplication<Application>().cacheDir
        photoProcessor = if (lookId == null && aspect == null) {
            null
        } else {
            { jpeg: ByteArray -> PhotoProcessing.process(jpeg, lookId?.let { looks.lut(it) }, strength, aspect, workDir) }
        }
    }

    fun refreshLooks() = _state.update { it.copy(looks = looks.all()) }

    /** Na primeira vez que o log é ligado, a LUT de correção vai para Documents/FGCine/LUTs, para o editor. */
    private fun saveFlatRestoreLut() {
        val prefs = getApplication<Application>().getSharedPreferences("lentes", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("lut_flat_salva", false)) return
        viewModelScope.launch(Dispatchers.IO) {
            val saved = runCatching {
                val text = com.fgcine.core.color.CubeFile.write(com.fgcine.core.color.FlatLog.restoreLut(), "FG Flat para Rec.709")
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME, "FG-Flat-para-Rec709.cube")
                    put(android.provider.MediaStore.Files.FileColumns.MIME_TYPE, "application/octet-stream")
                    put(android.provider.MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/FGCine/LUTs")
                }
                val resolver = getApplication<Application>().contentResolver
                val uri = checkNotNull(resolver.insert(android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
                checkNotNull(resolver.openOutputStream(uri)).use { it.write(text.toByteArray()) }
            }.isSuccess
            if (saved) {
                prefs.edit().putBoolean("lut_flat_salva", true).apply()
                show("Log ligado. A LUT que devolve a cor normal está em Documents/FGCine/LUTs, para usar no editor.")
            }
        }
    }

    /**
     * Miniaturas dos looks a partir do que a câmera vê agora. Sem câmera (em espera, emulador sem
     * imagem), usa uma cena desenhada com céu, pele, folhas e sombra.
     */
    fun loadLookThumbnails() {
        val all = looks.all()
        _state.update { it.copy(looks = all) }
        val portraitAspect = 1f / _state.value.sensorAspect.coerceAtLeast(0.1f)
        val width = THUMB_WIDTH
        val height = (width / portraitAspect).toInt().coerceIn(width, width * 3)
        // A imagem vem como aparece na tela em retrato. Com o celular deitado, o painel gira com ele: a
        // miniatura é girada de volta, para a cena ficar em pé para quem olha (igual à do visor).
        val turn = com.fgcine.designsystem.turnFor(_orientation.value)
        val mine = ++thumbsGeneration
        fun upright(bitmap: android.graphics.Bitmap): android.graphics.Bitmap {
            if (turn == 0) return bitmap
            val matrix = android.graphics.Matrix().apply { postRotate(-turn.toFloat()) }
            return android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
        }
        val build: (IntArray, Int, Int) -> Unit = { pixels, w, h ->
            viewModelScope.launch(Dispatchers.Default) {
                val thumbs = HashMap<String, android.graphics.Bitmap>()
                thumbs[""] = upright(android.graphics.Bitmap.createBitmap(pixels, w, h, android.graphics.Bitmap.Config.ARGB_8888))
                for (look in all) {
                    val lut = runCatching { looks.lut(look.id) }.getOrNull() ?: continue
                    thumbs[look.id] = upright(LookThumbnails.grade(pixels, w, h, lut))
                }
                // Se o celular girou de novo enquanto isto era feito, vale a carga mais nova.
                if (mine == thumbsGeneration) _state.update { it.copy(lookThumbs = thumbs) }
            }
        }
        if (_state.value.cameraReady) {
            val answered = java.util.concurrent.atomic.AtomicBoolean(false)
            engine.pipelineControls.requestSnapshot(width, height) { pixels ->
                if (answered.compareAndSet(false, true)) build(pixels, width, height)
            }
            viewModelScope.launch {
                delay(SNAPSHOT_WAIT_MS)
                if (answered.compareAndSet(false, true)) build(LookThumbnails.sampleScene(width, height), width, height)
            }
        } else {
            build(LookThumbnails.sampleScene(width, height), width, height)
        }
    }

    /** Importa um .cube escolhido pela pessoa e já o deixa ativo. */
    fun importLook(uri: Uri, displayName: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { looks.import(uri, displayName) }
                .onSuccess { look ->
                    refreshLooks()
                    updatePrefs { it.copy(lookId = look.id, lookStrength = 1f) }
                    show("Look importado: ${look.name}.")
                }
                .onFailure { show("Não foi possível importar: ${it.message}") }
        }
    }

    fun deleteLook(id: String) {
        looks.delete(id)
        if (_state.value.settings.lookId == id) updatePrefs { it.copy(lookId = null) }
        refreshLooks()
    }

    /** A GPU da câmera, para o app ligar looks e ferramentas de exposição. */
    val pipelineControls get() = engine.pipelineControls

    /**
     * Ajustes que reabrem a câmera (resolução, taxa, proporção, codec...). Partem do que a pessoa pediu, não
     * do que a câmera atual aceita: mexer num ajuste na frontal não rebaixa o 4K60 guardado para a traseira.
     */
    fun updateSettings(transform: (VideoSettings) -> VideoSettings) {
        if (engine.isRecording) {
            show("Pare a gravação para mudar este ajuste.")
            return
        }
        val before = requested
        val shown = _state.value.settings
        val next = transform(before)
        requested = next
        // O seletor muda na hora, já com o que a câmera atual aceita: não espera a câmera reabrir.
        val preview = currentCamera()?.let { VideoOptions.coerce(next, profile, it, measuredFor(it, next)) } ?: next
        _state.update { it.copy(settings = preview) }
        // Proporção diferente de 16:9 ou log tiram o caminho que alcança as taxas mais altas: a taxa desce,
        // e isso nunca acontece calado.
        if (needsGpu(next) && !needsGpu(before)) {
            val sameSizeAsked = next.width == before.width && next.height == before.height
            if (sameSizeAsked && preview.width * preview.height < shown.width * shown.height) {
                show("Com outra proporção, com o log ou com um look, esta câmera grava até ${preview.width}×${preview.height}: a resolução desceu. Em 16:9, sem log e sem look, ela volta.")
            } else if (next.fps == before.fps && preview.fps < shown.fps) {
                show("Com outra proporção, com o log ou com um look, esta resolução grava até ${preview.fps} quadros por segundo: a taxa passou de ${shown.fps} para ${preview.fps}. Em 16:9, sem log e sem look, os ${shown.fps} voltam.")
            }
        }
        saveRequested()
        restartCamera()
    }

    /**
     * A taxa escolhida nos ajustes. Uma taxa que só existe em 16:9 e sem log leva os dois junto e avisa: o
     * toque sempre faz o que a pessoa pediu.
     */
    fun selectFrameRate(option: FrameRateOption) {
        if (option.blocked == null || engine.isRecording) {
            updateSettings { it.copy(fps = option.fps) }
            return
        }
        val hadLook = requested.lookId != null
        updateSettings { it.copy(fps = option.fps, videoAspect = Aspects.video.first().id, logVideo = false, lookId = null) }
        show(
            "${option.fps} quadros por segundo nesta resolução só existem em 16:9, sem log e sem look: mudei a proporção para 16:9 e desliguei o log" +
                if (hadLook) " e o look." else ".",
        )
    }

    /** A escolha de microfone vale na hora, inclusive gravando (o Bluetooth só entra na próxima tomada). */
    fun setMicChoice(choice: com.fgcine.core.capabilities.options.MicChoice) {
        updatePrefs { it.copy(micChoice = choice) }
        refreshMic(announce = true)
    }

    fun onPreviewSurface(surface: Surface?) {
        previewSurface = surface
        if (surface == null) {
            // O sistema destrói a superfície assim que isto volta: a GPU precisa largar dela antes.
            runCatching { engine.attachPreview(null) }
            return
        }
        viewModelScope.launch(clock) {
            operations.withLock { runCatching { engine.attachPreview(surface) }.onFailure { failure(it) } }
        }
    }

    override fun onCleared() {
        runCatching {
            getApplication<Application>().getSystemService(android.os.PowerManager::class.java).removeThermalStatusListener(thermalListener)
        }
        // Normalmente a gravação já fechou quando a tela saiu (onBackground); aqui é só a garantia.
        if (engine.isRecording) runCatching { runBlocking { engine.stopRecording() } }
        mics.stopWatching()
        mics.closeBluetooth()
        engine.release()
    }

    private companion object {
        val AWB_MODES = mapOf(
            "AUTO" to android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_AUTO,
            "INCANDESCENT" to android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
            "FLUORESCENT" to android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
            "DAYLIGHT" to android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
            "CLOUDY_DAYLIGHT" to android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
        )
        const val DEFAULT_PROJECT = "Geral"
        const val MAX_PROJECT_CHARS = 40
        const val MAX_RECENT_PROJECTS = 6
        const val TICK_MS = 250L
        const val VITALS_EVERY_TICKS = 8
        const val LOW_FPS_RATIO = 0.97
        const val LOW_FPS_TICKS = 12
        const val MIN_FREE_BYTES = 500_000_000L
        const val RECONNECT_DELAY_MS = 1_500L
        const val HOT_THERMAL_STATUS = 3
        const val HOT_PREVIEW_DIVISOR = 2
        const val DARK_AFTER_TICKS = 20
        const val STANDBY_MS = 180_000L
        /** Emergência térmica do Android (5 de 6): a câmera ou o celular podem desligar a qualquer momento. */
        const val SAVE_THERMAL_STATUS = android.os.PowerManager.THERMAL_STATUS_EMERGENCY
        const val SAVE_BATTERY_PERCENT = 2
        private const val VOICE_SETTLE_MS = 150L
        private const val VOICE_READY_TIMEOUT_MS = 8_000L
        const val THUMB_WIDTH = 120
        const val TELE_SEARCH_RANGE = 1.5f
        const val TELE_SETTLE_MS = 450L
        const val MACRO_MAX_ZOOM = 1.6f
        const val MACRO_NEAR_SHARE = 0.9f
        const val MACRO_ENTER_TICKS = 6
        const val MACRO_EXIT_DIOPTERS = 4f
        const val MACRO_EXIT_TICKS = 8
        const val SNAPSHOT_WAIT_MS = 800L
        const val RATE_NEEDS_PLAIN = "só em 16:9, sem log e sem look"
        const val LOG_TAG = "FGCine"
    }
}
