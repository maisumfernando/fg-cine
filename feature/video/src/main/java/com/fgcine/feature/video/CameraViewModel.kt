package com.fgcine.feature.video

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraMetadata
import android.media.MediaActionSound
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.MicKind
import com.fgcine.core.audio.MicRoute
import com.fgcine.core.audio.MicRouter
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.camera.StillFlash
import com.fgcine.core.camera.VendorRecipe
import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.capabilities.options.FormatKnowledge
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.LensOption
import com.fgcine.core.capabilities.options.MicChoice
import com.fgcine.core.capabilities.options.RateOption
import com.fgcine.core.capabilities.options.RateState
import com.fgcine.core.capabilities.options.ResolutionOption
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.capabilities.options.ZoomModel
import com.fgcine.core.color.CubeFile
import com.fgcine.core.color.FlatLog
import com.fgcine.core.color.LookLibrary
import com.fgcine.core.ml.SmileMeter
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.pipeline.LensFit
import com.fgcine.core.pipeline.LookTable
import com.fgcine.core.pipeline.ZoomMove
import com.fgcine.core.storage.ClipNaming
import com.fgcine.core.storage.SettingsStore
import com.fgcine.core.storage.StorageMath
import com.fgcine.core.thermal.VitalsReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.round

/** A câmera: o que a tela mostra e o que cada toque faz. */
class CameraViewModel(app: Application) : AndroidViewModel(app) {
    /** A captura de som única do app: a gravação, o teleprompter e os comandos de voz ouvem por ela. */
    val audioHub = AudioHub()
    private val engine = CameraEngine(app, audioHub)
    private val developer by lazy { PhotoDeveloper(app) }
    private val profiles = DeviceProfileStore(app)
    private val store = SettingsStore(app)
    private val vitalsReader = VitalsReader(app)
    private val mics = MicRouter(app)
    private val memory = FormatMemory(app)
    private val looks = LookLibrary(app)
    private val levels = LevelSensor(app)
    private val sounds by lazy { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }
    private val lensPrefs = app.getSharedPreferences("lentes", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Uma operação de câmera por vez: abrir e fechar se atropelando é a causa clássica de travamento. */
    private val operations = Mutex()
    private val clock = Dispatchers.Default

    /** O acabamento das fotos, uma por vez e fora do caminho de tudo. */
    private val darkroom = Executors.newSingleThreadExecutor { task -> Thread(task, "fg-acabamento").apply { priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()

    /** Quem procura pessoas e sorrisos na imagem. */
    private val observer = Executors.newSingleThreadExecutor { task -> Thread(task, "fg-rostos").apply { priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()

    private val _state = MutableStateFlow(CameraState())
    val state: StateFlow<CameraState> = _state.asStateFlow()
    private val _telemetry = MutableStateFlow(CameraTelemetry())

    /** Taxa, som, tempo e bateria: mudam o tempo todo, e só os mostradores leem. */
    val telemetry: StateFlow<CameraTelemetry> = _telemetry.asStateFlow()
    private val _zoomShown = MutableStateFlow(1f)

    /** O zoom que se vê, a cada quadro da tela enquanto ele anda. O do [state] é o pedido. */
    val zoomShown: StateFlow<Float> = _zoomShown.asStateFlow()

    /** A próxima montagem é só uma troca de lente: a imagem não some, ela passa de uma à outra. */
    private val lensSwitching = AtomicBoolean(false)
    private val _histogram = MutableStateFlow<IntArray?>(null)
    val histogram: StateFlow<IntArray?> = _histogram.asStateFlow()
    private val _level = MutableStateFlow(LevelReading())
    val level: StateFlow<LevelReading> = _level.asStateFlow()
    private val _orientation = MutableStateFlow(0)

    /** Orientação arredondada (0, 90, 180, -90), para o que está sobre a câmera girar junto com o celular. */
    val orientation: StateFlow<Int> = _orientation.asStateFlow()
    private val currentOrientation = AtomicInteger(0)

    /** Orientação física do aparelho, em graus: decide a rotação gravada no arquivo. */
    var deviceOrientation: Int
        get() = currentOrientation.get()
        set(value) {
            currentOrientation.set(value)
            val now = _orientation.value.let { if (it == -90) 270 else it }
            // Só vira depois de passar bem do meio do caminho: na diagonal, a tela ficaria indo e voltando.
            val distance = abs((value - now + 540) % 360 - 180)
            if (distance < TURN_DEGREES) return
            val snapped = ((value + 45) / 90 % 4) * 90
            _orientation.value = if (snapped == 270) -90 else snapped
            engine.pipelineControls.portraitQuarters = snapped / 90
        }

    /** A imagem da câmera numa TV com o FG Launcher. */
    val tv = TvDesk(
        app, viewModelScope, engine, audioHub, state, telemetry, orientation,
        object : TvDesk.Orders {
            // Pelo controle da TV, o disparador é o mesmo da tela, com as mesmas esperas e os mesmos avisos.
            override fun record() {
                touch()
                shutter()
            }

            override fun look(id: String?) {
                touch()
                if (id == null || _state.value.looks.any { it.id == id }) updatePrefs { it.copy(lookId = id) }
            }
        },
    )

    /** O relógio de carimbos da câmera atual, para quem ouve pelo [audioHub] ficar em sincronia. */
    val clockIsBootTime: Boolean get() = engine.clockIsBootTime

    private val board = NoticeBoard()
    private var profile = DeviceProfile()
    private var overrides = DeviceOverrides()
    @Volatile private var requested = VideoSettings()
    @Volatile private var loaded = false
    @Volatile private var foreground = false
    @Volatile private var cameraId: String? = null
    private var knowledge = FormatKnowledge()
    private var usedRateKey = false
    private var previewSurface: Surface? = null
    private var ticker: Job? = null
    private var photoJob: Job? = null
    private var burstJob: Job? = null
    private var calibration: Job? = null
    private var smileJob: Job? = null
    private var searchJob: Job? = null
    @Volatile private var burstHeld = false
    @Volatile private var lastInteractionMs = System.currentTimeMillis()
    @Volatile private var savingStop = false

    /** Pedidos de remontar a câmera: cada um tem um número, e só o mais novo é cumprido. */
    private val reopenTicket = AtomicInteger(0)

    /** O último pedido que a câmera montada agora já atende. */
    @Volatile private var builtTicket = 0
    private val saveLock = Mutex()
    private val unsaved = AtomicBoolean(false)
    private val meterLock = Mutex()
    private val savingFlatLut = AtomicBoolean(false)

    /** Um modo pedido antes de os ajustes serem lidos (um texto compartilhado que abriu o app). */
    @Volatile private var modeOnStart: CameraMode? = null

    /** Toques no disparador que chegaram com a foto anterior ainda saindo: nenhum se perde. */
    private val waitingShots = AtomicInteger(0)
    private var thumbsJob: Job? = null
    private var appliedLook: String? = NO_LOOK_YET
    private var lowFpsTicks = 0
    private var heatNoticeShown = false
    private var rateNoticeShown = false
    private var problemTold: String? = null

    /** A pessoa pediu por voz para acender a tela: ela fica acesa até o fim da gravação. */
    private var keepLit = false
    private var nearTicks = 0
    private var farTicks = 0
    private var macroByAuto = false
    private val sight = PortraitSight(app) { sees -> if (_state.value.seesPerson != sees) _state.update { it.copy(seesPerson = sees) } }
    private var smiles: SmileMeter? = null

    /** A câmera e o zoom de antes de o teleprompter trocar para a frontal: voltam ao sair dele. */
    private class Before(val cameraId: String?, val zoom: Float, val macro: Boolean)
    private var beforePrompter: Before? = null

    /**
     * O Android avisa na hora quando o calor sobe. No nível de emergência ele pode desligar a câmera ou o celular a
     * qualquer momento: a gravação fecha e salva antes.
     */
    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        if (status >= SAVE_THERMAL_STATUS && engine.isRecording) stopToSave(HEAT_STOP)
    }

    init {
        runCatching { app.getSystemService(PowerManager::class.java).addThermalStatusListener(ContextCompat.getMainExecutor(app), thermalListener) }
        _state.update { it.copy(looks = looks.all()) }
        mics.onChange = { refreshMic(announce = true) }
        mics.startWatching()
        refreshMic(announce = false)
        engine.onZoom = { shown, _ ->
            _zoomShown.value = shown
            val s = _state.value
            // Perto da divisa entre as lentes, confere se já é hora de trocar.
            if (s.zoom < WIDE_THRESHOLD || s.zoomModel.wideId.let { it != null && it == cameraId }) viewModelScope.launch(clock) { followLens(shown) }
        }
        engine.onLensFit = ::learnLens
        engine.onFocus = { event ->
            _state.update { it.copy(focus = if (event.locked) FocusState.LOCKED else if (event.focused) FocusState.HELD else FocusState.FOLLOWING) }
            if (!event.locked) levels.watchTurn()
        }
        levels.onLevel = { _level.value = it }
        // O celular apontou para outro lugar: o ponto focado não está mais ali.
        levels.onTurned = { if (_state.value.focus == FocusState.HELD) releaseFocus() }
        engine.onCameraFailure = { problem ->
            Log.w(LOG_TAG, "a câmera caiu: $problem")
            _state.update { it.copy(ready = false, opening = true) }
            viewModelScope.launch(clock) {
                operations.withLock {
                    try {
                        if (engine.isRecording) finishRecording()
                        delay(RECONNECT_DELAY_MS)
                        if (foreground) buildLocked()
                    } finally {
                        _state.update { it.copy(opening = false) }
                    }
                }
            }
        }
    }

    // ---------- avisos ----------

    private fun put(notice: Notice) {
        // Todo aviso mostrado vai também para o registro do aparelho: é o que se lê pelo cabo ao investigar.
        Log.i(LOG_TAG, "aviso: ${notice.text}")
        synchronized(board) { board.post(notice) }.let { now -> _state.update { it.copy(notice = now) } }
    }

    private fun tell(text: String) = put(Notice(text))

    private fun warn(text: String, sticky: Boolean = true, action: NoticeAction? = null) = put(Notice(text, NoticeKind.WARN, sticky, action))

    fun dismissNotice(id: Long) = changeNotices { dismiss(id) }

    /** O aviso já ficou na tela o tempo de ler: a próxima ação da pessoa o tira do caminho. */
    fun noticeRead(id: Long) = changeNotices { markRead(id) }

    private fun changeNotices(change: NoticeBoard.() -> Notice?) {
        synchronized(board) { board.change() }.let { now -> _state.update { it.copy(notice = now) } }
    }

    /** Um aviso curto, para a tela explicar por que um toque não fez o que se esperava. */
    fun showNotice(message: String) = tell(message)

    // ---------- microfone ----------

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(getApplication(), permission) == PackageManager.PERMISSION_GRANTED

    /** O microfone que a escolha atual pede. Durante a gravação, o Bluetooth já aberto continua. */
    private fun refreshMic(announce: Boolean) {
        val before = _state.value.mic
        val inputs = runCatching { mics.inputs() }.getOrDefault(emptyList())
        val chosen = MicSelector.choose(inputs, _state.value.settings.micChoice)
        val recording = engine.isRecording
        // O Bluetooth precisa de preparo: um fone que conecta no meio da tomada só entra na próxima.
        val after = if (recording && chosen?.kind == MicKind.BLUETOOTH && before?.kind != MicKind.BLUETOOTH) before else chosen
        _state.update { it.copy(mic = after, bluetoothAvailable = inputs.any { input -> input.kind == MicKind.BLUETOOTH }) }
        if (!recording) {
            val idle = mics.routeFor(after?.takeIf { it.kind != MicKind.BLUETOOTH } ?: inputs.firstOrNull { it.kind == MicKind.INTERNAL })
            if (audioHub.running && before?.id != after?.id) audioHub.switchTo(idle) else audioHub.route = idle
        }
        val changed = before?.id != after?.id
        if (changed && recording) {
            if (before?.kind == MicKind.BLUETOOTH) mics.closeBluetooth()
            engine.switchMic(mics.routeFor(after))
        }
        if (announce && changed) MicSelector.changeNotice(before, after)?.let { tell(it) }
    }

    /** Prepara o microfone antes da gravação. @return o caminho e, se o Bluetooth não respondeu, o aviso para a tela. */
    private suspend fun prepareMic(): Pair<MicRoute, String?> {
        refreshMic(announce = false)
        val wanted = _state.value.mic
        if (wanted?.kind != MicKind.BLUETOOTH) return mics.routeFor(wanted) to null
        tell("Conectando o microfone Bluetooth…")
        if (mics.openBluetooth(wanted)) return mics.routeFor(wanted) to null
        val fallback = mics.inputs().firstOrNull { it.kind == MicKind.INTERNAL }
        _state.update { it.copy(mic = fallback) }
        return mics.routeFor(fallback) to "O microfone Bluetooth não respondeu: esta gravação usa o microfone do celular."
    }

    /** O medidor de som antes de gravar: liga nos modos com som e desliga nos outros. */
    private fun refreshMeter() {
        viewModelScope.launch(Dispatchers.IO) {
            // Um pedido por vez, e cada um olha o estado de agora: ligar e desligar em seguida não termina ligado.
            meterLock.withLock {
                val s = _state.value
                val wanted = foreground && s.ready && s.hasAudioPermission && s.settings.soundMeter && !s.photoCapture && !s.lapse && !s.slow && !s.standby
                runCatching {
                    if (wanted && !audioHub.has(METER_KEY)) audioHub.attach(METER_KEY, engine.clockIsBootTime) { _, _, _ -> }
                    if (!wanted && audioHub.has(METER_KEY)) audioHub.detach(METER_KEY)
                }
            }
        }
    }

    // ---------- abrir a câmera ----------

    /** A tela apareceu: carrega o perfil (a sonda pode tê-lo atualizado) e abre a câmera. */
    fun onForeground() {
        lastInteractionMs = System.currentTimeMillis()
        foreground = true
        _state.update { it.copy(standby = false) }
        tv.onForeground()
        viewModelScope.launch(clock) {
            operations.withLock {
                loadSettings()
                val camera = granted(Manifest.permission.CAMERA)
                _state.update { it.copy(hasCameraPermission = camera, hasAudioPermission = granted(Manifest.permission.RECORD_AUDIO), permissionsChecked = true) }
                refreshLatestCapture()
                if (!camera || !foreground) return@withLock
                _state.update { it.copy(opening = true) }
                try {
                    loadProfile()
                    previewSurface?.let { engine.attachPreview(it) }
                    buildLocked()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    failed(t)
                } finally {
                    _state.update { it.copy(opening = false) }
                }
                startTicker()
            }
        }
    }

    /** Os ajustes guardados, lidos uma vez, antes de tudo: enquanto não chegam, nada é gravado por cima deles. */
    private suspend fun loadSettings() {
        if (loaded) return
        val saved = runCatching { store.readVideoSettings()?.let { json.decodeFromString<VideoSettings>(it) } }.getOrNull() ?: VideoSettings()
        val start = modeOnStart ?: CameraMode.of(saved.mode)
        requested = saved.copy(mode = start.name)
        _state.update { it.copy(mode = start, settings = requested) }
        loaded = true
        rescueClips()
    }

    private fun loadProfile() {
        profile = profiles.load()
        overrides = profiles.overrides()
        val hasBack = profile.mainBack != null
        if (cameraId == null) {
            // O teleprompter é lido olhando para a tela: se o app abre nele, abre na câmera frontal, e sair dele leva
            // para a traseira.
            val front = profile.mainFront?.id?.takeIf { _state.value.mode == CameraMode.PROMPTER }
            if (front != null && hasBack) beforePrompter = Before(profile.mainBack?.id, 1f, false)
            cameraId = front ?: profile.mainBack?.id ?: profile.mainFront?.id
        }
        // Um modo que nenhuma câmera do celular cumpre não aparece.
        val slow = listOfNotNull(profile.mainBack, profile.mainFront).any { FormatRules.slowMotion(it).isNotEmpty() }
        val modes = CameraMode.entries.filter { it != CameraMode.LENTA || slow }
        _state.update {
            it.copy(modes = modes, mode = it.mode.takeIf { mode -> mode in modes } ?: CameraMode.VIDEO, macroLens = VideoOptions.macroLens(profile), canFlip = hasBack && profile.mainFront != null, zoomModel = zoomModel())
        }
    }

    /** Vídeos que ficaram pela metade numa queda voltam para a galeria. */
    private fun rescueClips() {
        viewModelScope.launch(Dispatchers.IO) {
            val rescued = runCatching { ClipRescue(getApplication()).run() }.getOrDefault(emptyList())
            if (rescued.isEmpty()) return@launch
            refreshLatestCapture()
            val total = rescued.sumOf { it.durationMs }
            put(Notice(if (rescued.size == 1) "Um vídeo interrompido foi recuperado: ${Clocks.spoken(total)}." else "${rescued.size} vídeos interrompidos foram recuperados.", NoticeKind.DONE, sticky = true, action = NoticeAction.OPEN_LATEST))
        }
    }

    /** A tela saiu: a câmera é liberada e, se estava gravando, o arquivo fecha direito antes. */
    fun onBackground() {
        foreground = false
        burstHeld = false
        tv.onBackground()
        waitingShots.set(0)
        // Uma foto que a câmera já está entregando termina antes de ela fechar; a contagem e a foto noturna param.
        if (_state.value.countdown > 0 || _state.value.nightProgress != null) photoJob?.cancel()
        searchJob?.cancel()
        levels.stop()
        viewModelScope.launch(clock) {
            operations.withLock {
                if (foreground) return@withLock
                ticker?.cancel()
                finishRecording()
                runCatching { if (_state.value.lightRunning) engine.finishLight(deviceOrientation) }
                runCatching { engine.close() }
                // A luz apaga com a câmera: ao voltar, ela não acende sozinha.
                _state.update { it.copy(ready = false, torch = false, lightRunning = false, focus = FocusState.FOLLOWING, nightProgress = null) }
                refreshMeter()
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

    private fun failed(t: Throwable) {
        Log.w(LOG_TAG, "falha", t)
        warn(t.message ?: "A câmera não respondeu.", sticky = false)
    }

    private fun facts(): CameraFacts? = profile.cameras.firstOrNull { it.id == cameraId }

    /** A bandeja: as lentes do aparelho, com a tele no zoom em que ela realmente assume. */
    private fun backLenses(): List<LensOption> {
        val calibrated = profile.mainBack?.let { lensPrefs.getFloat("tele_${it.id}", 0f).takeIf { value -> value > 0f } }
        return VideoOptions.backLenses(profile, overrides.teleZoomRatio, calibrated)
    }

    private fun zoomModel(): ZoomModel {
        val front = profile.mainFront
        if (front != null && cameraId == front.id) return ZoomModel.front(front)
        val main = profile.mainBack ?: return front?.let { ZoomModel.front(it) } ?: ZoomModel("", 1f)
        val s = _state.value
        val direct = s.mode == CameraMode.LENTA || (!s.photoCapture && s.offer.route == RouteKind.DIRETO)
        val lenses = backLenses()
        val wide = lenses.firstOrNull { it.cameraId != main.id && !it.macro }
        return ZoomModel.back(lenses, main, digital = !direct, measuredWide = wide?.let { lensPrefs.getFloat("fator_${it.cameraId}", 0f).takeIf { value -> value > 0f } })
    }

    private fun gpuOnly(mode: CameraMode) = mode == CameraMode.LAPSO

    /** Os ajustes que valem para a câmera e o modo de agora: o que ela não faz desce para o que ela faz. */
    private fun effective(wanted: VideoSettings, camera: CameraFacts, mode: CameraMode): VideoSettings {
        val base = if (mode == CameraMode.LAPSO) wanted.copy(fps = FormatRules.PLAYBACK_RATE) else wanted
        return FormatRules.coerce(base, profile, camera, knowledge, gpuOnly(mode)).copy(mode = mode.name)
    }

    private fun jobFor(mode: CameraMode, camera: CameraFacts, s: VideoSettings): CameraJob {
        val photoAspect = Aspects.photo(s.photoAspect).ratio
        val highRes = s.photoHighRes && highRes(camera) != null
        fun video(): CameraJob {
            val route = FormatRules.route(camera, s.width, s.height, s.fps, knowledge, gpuOnly(mode) || FormatRules.needsGpu(s)) ?: FormatRoute(RouteKind.GPU)
            return CameraJob.Video(s.width, s.height, s.fps, s.mime, bitrate(s), route, memory.recipe(route, s.width, s.height, s.fps, overrides, s.keepRateWhenHot), s.stabilization, Aspects.video(s.videoAspect).ratio)
        }
        return when (mode) {
            CameraMode.FOTO -> CameraJob.Photo(highRes, s.naturalPhoto, portrait = false, photoAspect)
            CameraMode.RETRATO -> CameraJob.Photo(highRes = false, natural = false, portrait = true, photoAspect)
            CameraMode.NOITE, CameraMode.LUZ -> CameraJob.Stacked(photoAspect)
            CameraMode.PRO -> if (s.proPhoto) CameraJob.Photo(highRes, s.naturalPhoto, portrait = false, photoAspect) else video()
            CameraMode.LENTA -> {
                val options = FormatRules.slowMotion(camera)
                val chosen = options.firstOrNull { it.fps == s.slowFps } ?: options.firstOrNull()
                if (chosen == null) video() else CameraJob.Slow(chosen.width, chosen.height, chosen.fps, s.mime, slowBitrate(chosen, s.mime))
            }
            CameraMode.VIDEO, CameraMode.PROMPTER, CameraMode.LAPSO -> video()
        }
    }

    private fun bitrate(s: VideoSettings): Int = VideoOptions.bitrateBps(s, VideoOptions.maxBitrateBps(profile, s.mime))

    /** A câmera lenta é vista a 30 quadros por segundo: cada quadro dela precisa de menos dados que um de 120 visto a 120. */
    private fun slowBitrate(option: FormatRules.SlowOption, mime: String): Int =
        (option.width.toLong() * option.height * option.fps * SLOW_BITS_PER_PIXEL).toLong().coerceAtMost(VideoOptions.maxBitrateBps(profile, mime).toLong()).toInt()

    private fun highRes(camera: CameraFacts): Int? =
        PhotoSizes.highResMegapixels((camera.formats["JPEG"].orEmpty() + camera.highResolutionFormats["JPEG"].orEmpty()).map { it.width to it.height })

    /** Monta a câmera para o que está pedido agora. Só com [operations] na mão. */
    private suspend fun buildLocked() {
        builtTicket = reopenTicket.get()
        val camera = facts() ?: run {
            _state.update { it.copy(cameraProblem = "O Android não informa nenhuma câmera neste aparelho.") }
            return
        }
        knowledge = memory.of(camera.id, overrides)
        val mode = _state.value.mode
        val settings = effective(requested, camera, mode)
        val job = jobFor(mode, camera, settings)
        usedRateKey = job is CameraJob.Video && !job.route.beyondAnnounced && job.recipe != VendorRecipe.PLAIN
        _state.update { it.copy(ready = false, cameraProblem = null, focus = FocusState.FOLLOWING, settings = settings, isFront = camera.isFront, viewAspect = job.aspect, quickEv = 0, offer = offer(camera, settings, job)) }
        val model = zoomModel()
        val macro = _state.value.macroActive && camera.id == _state.value.macroLens?.cameraId
        val zoom = _state.value.zoom.coerceIn(model.min, model.max)
        val lensSwitch = lensSwitching.getAndSet(false)
        _state.update { it.copy(zoomModel = model, zoom = if (macro) it.zoom else zoom, zoomFloor = model.min, zoomCeiling = model.max) }
        if (!lensSwitch) _zoomShown.value = if (macro) 1f else zoom
        val began = SystemClock.elapsedRealtime()
        try {
            engine.open(
                camera.id,
                job,
                CameraFraming(
                    // Na macro, o recorte da lente deixa o enquadramento como o da principal: na régua, ela continua em 1×.
                    zoom = if (macro) 1f else zoom,
                    factor = factorOf(camera.id, model, macro),
                    fromLens = lensSwitch,
                    switchesFrom = switchPoint(camera, model),
                    manual = _state.value.manual.takeIf { mode == CameraMode.PRO && !it.isAutomatic },
                    macro = macro,
                    torch = if (_state.value.photoCapture) _state.value.flash == PhotoFlash.TORCH else _state.value.torch,
                ),
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Log.w(LOG_TAG, "camera ${camera.id} nao abriu: $job", t)
            if (refusedBeyondAnnounced(camera, job)) buildLocked() else _state.update { it.copy(cameraProblem = if (t is CameraAccessException) "Ela parou de responder." else t.message ?: "Ela não respondeu.") }
            return
        }
        val hasFlash = engine.hasFlash
        val (evRange, evStep) = engine.exposureCompensation()
        _state.update {
            it.copy(
                ready = true,
                torch = it.torch && hasFlash,
                offer = it.offer.copy(hasFlash = hasFlash, evRange = evRange, evStep = evStep),
            )
        }
        applyTools(settings)
        engine.setLightMeter(mode == CameraMode.PRO, _state.value.offer.isoRange, _state.value.offer.exposureRangeNs)
        watchPeople(mode)
        watchSmiles()
        levels.start()
        refreshMic(announce = false)
        refreshMeter()
        watchRate(camera.id, job)
        Log.i(LOG_TAG, "camera ${camera.id} pronta em ${SystemClock.elapsedRealtime() - began} ms: $job")
    }

    /** Quanto uma câmera vale na régua do zoom sem zoom nenhum. */
    private fun factorOf(id: String, model: ZoomModel, macro: Boolean): Float = when {
        macro -> 1f / (_state.value.macroLens?.zoomRatio ?: 1f)
        id == model.wideId -> model.wideFactor
        else -> 1f
    }

    /** A partir de que zoom esta câmera pode trocar de lente por conta própria, com folga: o ponto exato varia com a luz e o foco. */
    private fun switchPoint(camera: CameraFacts, model: ZoomModel): Float? {
        if (camera.id != profile.mainBack?.id || camera.physicalIds.size < 2) return null
        val tele = model.stops.firstOrNull { it.optical && it.zoom > 1.01f }?.zoom ?: return null
        return (tele * TELE_WATCH_SHARE).coerceAtLeast(1.2f)
    }

    private var rateWatch: Job? = null

    /**
     * Uma câmera pode anunciar 60 quadros e, com a imagem passando pela GPU, entregar 30. Isso se vê no visor, antes de
     * gravar: o formato passa a usar o caminho direto, e o app guarda isso para as próximas vezes.
     */
    private fun watchRate(id: String, job: CameraJob) {
        rateWatch?.cancel()
        if (job !is CameraJob.Video || job.fps < HIGH_RATE || job.route.kind != RouteKind.GPU || job.route.bridged) return
        val ticket = builtTicket
        rateWatch = viewModelScope.launch(clock) {
            delay(RATE_WATCH_MS)
            operations.withLock {
                val stillThere = ticket == builtTicket && ticket == reopenTicket.get() && _state.value.ready && !engine.isRecording && foreground
                val fps = engine.sensorFps
                if (!stillThere || fps <= 0.0 || fps > job.fps * HALF_RATE_SHARE) return@withLock
                Log.w(LOG_TAG, "a camera $id anuncia ${job.fps} em ${job.width}x${job.height} e pela GPU entrega $fps")
                memory.halve(id, job.width, job.height, job.fps)
                _state.update { it.copy(opening = true) }
                try {
                    buildLocked()
                } finally {
                    _state.update { it.copy(opening = false) }
                }
            }
        }
    }

    /** Um formato além do anúncio que passou a não abrir sai da lista: insistir nele deixaria o app sem imagem. */
    private fun refusedBeyondAnnounced(camera: CameraFacts, job: CameraJob): Boolean {
        if (job !is CameraJob.Video || !job.route.beyondAnnounced) return false
        memory.refuse(camera.id, job.width, job.height, job.fps)
        warn("${FormatRules.label(job.width, job.height)} a ${job.fps} não abriu nesta câmera e saiu da lista. Voltei para um formato que funciona.")
        return true
    }

    /** O botão de tentar de novo, quando a câmera não abriu. */
    fun retryCamera() {
        _state.update { it.copy(cameraProblem = null) }
        rebuild()
    }

    private fun offer(camera: CameraFacts, s: VideoSettings, job: CameraJob): CameraOffer {
        val maxBitrate = VideoOptions.maxBitrateBps(profile, s.mime)
        val used = when (job) {
            is CameraJob.Slow -> job.bitrateBps
            is CameraJob.Video -> job.bitrateBps
            else -> bitrate(s)
        }
        return _state.value.offer.copy(
            sizes = FormatRules.sizes(profile, camera, knowledge),
            rates = FormatRules.rates(profile, camera, s.width, s.height, knowledge, FormatRules.needsGpu(s)),
            codecs = VideoOptions.codecs(profile),
            route = when (job) {
                is CameraJob.Video -> job.route.kind
                is CameraJob.Slow -> RouteKind.DIRETO
                else -> RouteKind.GPU
            },
            canSteady = job !is CameraJob.Video || job.recipe.steady && job.route.kind != RouteKind.ALTA_VELOCIDADE,
            bitrateBps = used,
            megabytesPerMinute = StorageMath.megabytesPerMinute(used),
            bitrateCapMbps = if (VideoOptions.qualityIsCapped(s, maxBitrate)) maxBitrate / 1_000_000 else 0,
            canKeepRate = overrides.videoFpsTag != null && !memory.rateKeyIsBad,
            slow = FormatRules.slowMotion(camera),
            highResMegapixels = highRes(camera),
            isoRange = camera.isoMin?.let { min -> camera.isoMax?.let { max -> min..max } },
            exposureRangeNs = camera.exposureMinNs?.let { min -> camera.exposureMaxNs?.let { max -> min..max } },
            nearestFocus = camera.minFocusDistanceDiopters ?: 0f,
            whiteBalance = camera.awbModes.any { it in KELVIN_PRESETS },
        )
    }

    /**
     * Remonta a câmera com o que está pedido agora. Toques seguidos não fazem fila: cada pedido tem um número e só o
     * mais novo é cumprido. A tela mostra que o toque foi aceito na hora.
     */
    private fun rebuild() {
        val mine = reopenTicket.incrementAndGet()
        _state.update { it.copy(opening = true) }
        viewModelScope.launch(clock) {
            operations.withLock {
                try {
                    // Uma gravação que começou enquanto o pedido esperava nunca é derrubada por ele.
                    if (mine == reopenTicket.get() && mine > builtTicket && foreground && !engine.isRecording) buildLocked()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    failed(t)
                } finally {
                    if (mine == reopenTicket.get()) _state.update { it.copy(opening = false) }
                }
            }
        }
    }

    // ---------- modo, câmera e zoom ----------

    /** Troca de modo pelo carrossel. O teleprompter usa a câmera frontal, que fica perto do texto. */
    fun setMode(mode: CameraMode) {
        if (!loaded) {
            modeOnStart = mode
            return
        }
        val before = _state.value
        if (before.busy || mode == before.mode) return
        changeNotices { moveOn() }
        lensSwitching.set(false)
        val front = profile.mainFront?.id
        val back = beforePrompter
        if (mode == CameraMode.PROMPTER && !before.isFront && front != null) {
            // A frontal abre sem zoom; a câmera e o zoom de antes ficam guardados para a volta.
            beforePrompter = Before(cameraId, before.zoom, before.macroActive)
            cameraId = front
            macroByAuto = false
            _state.update { it.copy(zoom = 1f, macroActive = false) }
        } else if (before.mode == CameraMode.PROMPTER && back != null) {
            beforePrompter = null
            cameraId = back.cameraId
            _state.update { it.copy(zoom = back.zoom, macroActive = back.macro) }
        }
        // Na ultra-angular não há câmera lenta: o modo leva para a principal em vez de abrir sem funcionar.
        if (mode == CameraMode.LENTA && facts()?.let { FormatRules.slowMotion(it).isEmpty() } == true) {
            profile.mainBack?.takeIf { FormatRules.slowMotion(it).isNotEmpty() }?.let {
                cameraId = it.id
                _state.update { s -> s.copy(zoom = 1f, macroActive = false) }
            }
        }
        requested = requested.copy(mode = mode.name)
        _state.update { it.copy(mode = mode, settings = it.settings.copy(mode = mode.name), panel = CameraPanel.NONE, torch = it.torch && !mode.photo) }
        saveRequested()
        rebuild()
    }

    fun flip() {
        val s = _state.value
        if (s.busy) {
            tell(s.busyText("trocar de câmera"))
            return
        }
        changeNotices { moveOn() }
        // Decide pela câmera pedida, não pela que está na tela (que só muda depois de abrir): dois toques seguidos vão
        // e voltam, em vez de irem os dois para a frontal.
        val front = profile.mainFront?.id
        cameraId = if (front != null && cameraId != front) front else profile.mainBack?.id ?: front
        // A pessoa escolheu a câmera: sair do teleprompter não muda mais nada.
        beforePrompter = null
        macroByAuto = false
        lensSwitching.set(false)
        _state.update { it.copy(zoom = 1f, macroActive = false) }
        rebuild()
    }

    /**
     * O zoom, em qualquer ponto da régua. A imagem vai até lá sem saltos, e a lente troca no caminho, quando a de agora não
     * alcança mais (ver [followLens]). Gravando, a régua para onde a câmera acaba.
     */
    fun setZoom(wanted: Float, how: ZoomMove = ZoomMove.FOLLOW) {
        val s = _state.value
        val model = s.zoomModel
        if (model.max <= model.min) return
        calibration?.cancel()
        val zoom = wanted.coerceIn(s.zoomFloor, s.zoomCeiling)
        if (s.macroActive) {
            // Na macro, qualquer zoom é sinal de que a pessoa quer sair dela.
            leaveMacro(zoom)
            return
        }
        _state.update { it.copy(zoom = zoom) }
        engine.setZoom(zoom, how)
        followLens(_zoomShown.value, tapped = how == ZoomMove.GLIDE)
    }

    /**
     * Troca de câmera quando o zoom pede outra. Abrindo, só depois de a principal mostrar tudo o que tem; fechando por um toque,
     * na hora: a imagem da ultra-angular contém a da principal, e serve de caminho até ela chegar. Com o dedo na régua, há uma
     * folga para ele não ficar trocando de lente parado na divisa.
     */
    @Synchronized
    private fun followLens(shown: Float, tapped: Boolean = false) {
        val s = _state.value
        val model = s.zoomModel
        val wide = model.wideId ?: return
        val main = profile.mainBack?.id ?: return
        if (s.isFront || s.macroActive || s.busy) return
        val next = when (cameraId) {
            main -> wide.takeIf { s.zoom < WIDE_THRESHOLD && shown < WIDE_FROM }
            wide -> main.takeIf { s.zoom >= 0.995f && (tapped || shown > MAIN_FROM || s.zoom == shown) }
            else -> null
        } ?: return
        cameraId = next
        lensSwitching.set(true)
        rebuild()
    }

    fun pinch(factor: Float) = setZoom(_state.value.zoom * factor)

    /** O dedo na régua do zoom. @param position de 0 (o mais aberto) a 1. */
    fun slideZoom(position: Float) = setZoom(_state.value.zoomModel.atPosition(position))

    fun chooseStop(index: Int) {
        val stop = _state.value.zoomModel.stops.getOrNull(index) ?: return
        if (stop.zoom < _state.value.zoomFloor) {
            tell("Para trocar para essa lente, pare a gravação: ela é uma câmera separada.")
            return
        }
        setZoom(stop.zoom, ZoomMove.GLIDE)
        if (stop.optical && stop.zoom > 1f && !engine.isRecording) calibrateTele(stop.zoom)
    }

    /**
     * Numa troca, o app viu quanto a imagem de uma lente precisa abrir ou fechar para encaixar na da outra. Isso corrige a conta
     * do ângulo, e a próxima troca já sai do tamanho certo.
     */
    private fun learnLens(fit: LensFit) {
        val s = _state.value
        val model = s.zoomModel
        val wide = model.wideId ?: return
        if (s.isFront || s.macroActive || fit.agreement < SURE_FIT || abs(fit.scale - 1f) !in 0.004f..0.09f) return
        // Um encaixe da ultra-angular pede que ela valha mais; um da principal, vista a partir dela, o contrário.
        val correction = if (cameraId == wide) fit.scale else if (cameraId == profile.mainBack?.id && _zoomShown.value < 1.6f) 1f / fit.scale else return
        val factor = model.wideFactor * (1f + (correction - 1f) * 0.6f)
        Log.i(LOG_TAG, "a ultra-angular vale ${"%.3f".format(factor)} na régua (era ${"%.3f".format(model.wideFactor)}; encaixe $fit)")
        lensPrefs.edit().putFloat("fator_$wide", factor).apply()
    }

    /** O sensor da tele dentro da câmera principal: o de maior distância focal. */
    private fun teleSensorId(): String? {
        val main = profile.mainBack ?: return null
        val reach = main.focalLengthsMm.maxOrNull() ?: 0f
        return main.physicalIds.mapNotNull { id -> profile.cameras.firstOrNull { it.id == id } }
            .maxByOrNull { it.focalLengthsMm.maxOrNull() ?: 0f }?.takeIf { (it.focalLengthsMm.maxOrNull() ?: 0f) > reach }?.id
    }

    /**
     * A câmera principal troca para a tele sozinha, num zoom que o aparelho não informa. Na primeira vez que a tele é
     * escolhida, o app sobe o zoom de 0,1 em 0,1 até ver a tele assumir, e guarda esse ponto.
     */
    private fun calibrateTele(from: Float) {
        val main = profile.mainBack ?: return
        if (cameraId != main.id || lensPrefs.getFloat("tele_${main.id}", 0f) > 0f) return
        val tele = teleSensorId() ?: return
        calibration?.cancel()
        calibration = viewModelScope.launch(clock) {
            var ratio = from
            val top = minOf(main.zoomRatioMax ?: ratio, ratio + TELE_SEARCH_RANGE)
            // Primeiro a imagem chega ao botão tocado; só então se procura o ponto da lente.
            while (isActive && abs(_zoomShown.value - from) > 0.01f && !engine.isRecording) delay(40)
            while (isActive && ratio <= top + 0.001f && !engine.isRecording) {
                engine.setZoom(ratio, ZoomMove.GLIDE)
                _state.update { it.copy(zoom = ratio) }
                delay(TELE_SETTLE_MS)
                val active = engine.lastCapture.activeLens ?: return@launch
                if (active == tele) {
                    lensPrefs.edit().putFloat("tele_${main.id}", ratio).apply()
                    _state.update { it.copy(zoomModel = zoomModel()) }
                    return@launch
                }
                ratio = (round(ratio * 10f) + 1f) / 10f
            }
        }
    }

    // ---------- macro ----------

    fun toggleMacro() {
        if (_state.value.macroActive) leaveMacro(1f) else enterMacro(auto = false)
    }

    private fun enterMacro(auto: Boolean) {
        val macro = _state.value.macroLens ?: return
        if (_state.value.busy) {
            tell(_state.value.busyText("usar a lente macro"))
            return
        }
        macroByAuto = auto
        cameraId = macro.cameraId
        // Da principal, a macro entra como as outras lentes: encaixada na imagem que já estava na tela.
        lensSwitching.set(!_state.value.isFront)
        _state.update { it.copy(macroActive = true, zoom = 1f) }
        rebuild()
    }

    private fun leaveMacro(zoom: Float) {
        if (_state.value.busy) return
        macroByAuto = false
        val place = _state.value.zoomModel.locate(zoom)
        cameraId = place.cameraId.ifEmpty { profile.mainBack?.id }
        lensSwitching.set(true)
        _state.update { it.copy(macroActive = false, zoom = zoom) }
        rebuild()
    }

    /**
     * Macro automático: na principal, se o foco fica preso no limite de perto sem conseguir focar, troca para a lente
     * macro; se entrou sozinho e o objeto se afasta, volta. Nunca durante a gravação.
     */
    private fun watchMacro() {
        val s = _state.value
        val allowed = s.settings.macroAuto && !s.busy && s.ready && !s.opening && !s.isFront && !s.capturing && s.macroLens != null &&
            s.mode in MACRO_MODES && s.manual.focusDiopters == null
        if (!allowed) {
            nearTicks = 0
            farTicks = 0
            return
        }
        val info = engine.lastCapture
        val focus = info.focusDiopters ?: return
        val focused = info.afState == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED || info.afState == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED
        if (!s.macroActive) {
            val main = facts() ?: return
            val near = main.minFocusDistanceDiopters ?: return
            if (main.id != profile.mainBack?.id || s.zoom > MACRO_MAX_ZOOM || s.focus == FocusState.LOCKED) {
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
                leaveMacro(1f)
            }
        }
    }

    // ---------- foco e luz ----------

    fun focusAt(x: Float, y: Float) {
        if (_state.value.manual.focusDiopters != null && _state.value.mode == CameraMode.PRO) return
        _state.update { it.copy(focus = FocusState.SEARCHING) }
        engine.focusAtView(x, y, lock = false)
    }

    /** Toque longo no visor: foca, mede a luz ali e trava os dois; outro toque longo solta. */
    fun toggleLock(x: Float, y: Float) {
        if (_state.value.focus == FocusState.LOCKED) {
            releaseFocus()
            return
        }
        _state.update { it.copy(focus = FocusState.SEARCHING) }
        engine.focusAtView(x, y, lock = true)
    }

    fun releaseFocus() {
        levels.forgetTurn()
        engine.releaseFocus()
        if (_state.value.mode != CameraMode.PRO && _state.value.quickEv != 0) engine.setExposureBias(0)
        _state.update { it.copy(focus = FocusState.FOLLOWING, quickEv = 0) }
    }

    /** Clareia ou escurece pelo visor (toque para focar e arraste). No Pro é o mesmo ajuste do painel. */
    fun setExposureSteps(steps: Int) {
        val s = _state.value
        val range = s.offer.evRange
        if (range.first == range.last) return
        val clamped = steps.coerceIn(range)
        if (s.mode == CameraMode.PRO) {
            if (clamped != s.manual.evSteps) updateManual { it.copy(evSteps = clamped) }
        } else if (clamped != s.quickEv) {
            _state.update { it.copy(quickEv = clamped) }
            engine.setExposureBias(clamped)
        }
    }

    /** Controles manuais do modo Pro, aplicados sem reabrir a câmera. */
    fun updateManual(change: (ManualControls) -> ManualControls) {
        val next = change(_state.value.manual)
        _state.update { it.copy(manual = next) }
        if (_state.value.mode == CameraMode.PRO) engine.setManual(next.takeIf { !it.isAutomatic })
    }

    fun setTorch(on: Boolean) {
        if (!_state.value.offer.hasFlash) return
        _state.update { it.copy(torch = on) }
        engine.setTorch(on)
    }

    fun setFlash(flash: PhotoFlash) {
        updatePrefs { it.copy(photoFlash = flash.name) }
        if (_state.value.offer.hasFlash) engine.setTorch(flash == PhotoFlash.TORCH)
    }

    /** O botão do flash: no vídeo, a luz contínua; na foto, passa por desligado, automático e ligado. */
    fun cycleFlash() {
        val s = _state.value
        if (!s.photoCapture) {
            setTorch(!s.torch)
            return
        }
        setFlash(
            when (s.flash) {
                PhotoFlash.OFF -> PhotoFlash.AUTO
                PhotoFlash.AUTO -> PhotoFlash.ON
                PhotoFlash.ON, PhotoFlash.TORCH -> PhotoFlash.OFF
            },
        )
    }

    // ---------- painéis ----------

    fun open(panel: CameraPanel) {
        // Os ajustes abrem sempre pela primeira página; só quem volta de outra tela encontra a página em que estava.
        _state.update { it.copy(panel = panel, settingsPage = SettingsPage.ROOT) }
        if (panel == CameraPanel.LOOKS) loadLookThumbnails()
    }

    fun closePanel() = _state.update { it.copy(panel = CameraPanel.NONE) }

    fun openSettingsPage(page: SettingsPage) = _state.update { it.copy(settingsPage = page) }

    // ---------- disparo ----------

    /** O botão de disparo: grava no vídeo, fotografa nos modos de foto. Na contagem do temporizador, cancela. */
    fun shutter() {
        val s = _state.value
        changeNotices { moveOn() }
        when {
            s.search != null -> Unit
            s.countdown > 0 -> photoJob?.cancel()
            s.mode == CameraMode.LUZ -> toggleLight()
            s.photoCapture -> takePhoto()
            else -> toggleRecording()
        }
    }

    /** Botão de volume ou controle remoto: com a câmera em espera só acorda; acordada, dispara. */
    fun hardwareShutter() {
        val asleep = _state.value.standby
        touch()
        if (!asleep) shutter()
    }

    fun cancelTimer() {
        if (_state.value.countdown > 0) photoJob?.cancel()
    }

    /** Espera a câmera ficar pronta, se ela está sendo remontada: o toque no disparador nunca se perde. */
    private suspend fun awaitReady(): Boolean = withTimeoutOrNull(READY_TIMEOUT_MS) {
        while (!_state.value.ready || _state.value.opening || _state.value.standby) delay(40)
        true
    } == true

    private fun photoName() = ClipNaming.photoName(LocalDateTime.now())

    private fun finishFor(s: CameraState): PhotoFinish {
        val project = s.settings.projectName.trim()
        val lut = s.settings.lookId?.let { runCatching { looks.lut(it) }.getOrNull() }
        return PhotoFinish(
            baseName = ClipNaming.withProject(photoName(), project),
            project = project,
            private = s.settings.privateCapture,
            aspect = Aspects.photo(s.settings.photoAspect).ratio,
            look = lut?.let { LookTable(it.size, it.toRgba(), s.settings.lookStrength) },
            softness = s.settings.portraitBlur.takeIf { s.mode == CameraMode.RETRATO && it > 0.01f },
            mirror = s.settings.mirrorSelfie,
            stamp = stampText(s.settings),
        )
    }

    private fun stampText(s: VideoSettings): String? = when (s.stamp) {
        "DATA" -> LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy  HH:mm", Locale.ROOT))
        "TEXTO" -> s.stampText.trim().takeIf { it.isNotEmpty() }
        else -> null
    }

    /** O acabamento e a gravação da foto, em segundo plano: o disparador já está livre. */
    private fun develop(raw: RawPhoto, finish: PhotoFinish) {
        _state.update { it.copy(developing = it.developing + 1) }
        viewModelScope.launch(darkroom) {
            val done = developer.develop(raw, finish)
            _state.update { it.copy(developing = (it.developing - 1).coerceAtLeast(0), latestCapture = done.uri ?: it.latestCapture) }
            done.note?.let { warn(it, sticky = done.uri == null) }
        }
    }

    /** A contagem do temporizador, com o número na tela. */
    private suspend fun countDown() {
        for (left in _state.value.settings.photoTimer downTo 1) {
            _state.update { it.copy(countdown = left) }
            delay(1_000)
        }
        _state.update { it.copy(countdown = 0) }
    }

    /** Foto, com o temporizador escolhido. */
    fun takePhoto() {
        val before = _state.value
        if (before.recording || before.burstCount > 0) return
        if (photoJob?.isActive == true) {
            // Quem toca depressa quer mais fotos: o toque espera a anterior sair, em vez de sumir.
            if (before.capturing && before.nightProgress == null && !before.lightRunning && waitingShots.get() < MAX_WAITING_SHOTS) waitingShots.incrementAndGet()
            return
        }
        waitingShots.set(0)
        photoJob = viewModelScope.launch(clock) {
            try {
                countDown()
                if (!awaitReady()) {
                    warn("A câmera não ficou pronta a tempo. Tente de novo.", sticky = false)
                    return@launch
                }
                do {
                    val raw = shootOnce()
                    if (raw == null) {
                        warn("A foto não saiu. Tente de novo.", sticky = false)
                        break
                    }
                } while (waitingShots.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0)
            } finally {
                waitingShots.set(0)
                _state.update { it.copy(capturing = false, countdown = 0, nightProgress = null, screenFlash = false) }
            }
        }
    }

    /** Uma foto do modo de agora, já mandada para o acabamento. */
    private suspend fun shootOnce(): RawPhoto? {
        _state.update { it.copy(capturing = true) }
        val s = _state.value
        // A câmera da frente não tem flash: a tela inteira acende, e a câmera precisa de um instante para medir.
        if (s.usesFlash && s.isFront && !s.offer.hasFlash && (s.flash == PhotoFlash.ON || s.flash == PhotoFlash.AUTO && engine.sceneIsDark)) {
            _state.update { it.copy(screenFlash = true) }
            delay(SELFIE_LIGHT_MS)
        }
        val raw = operations.withLock {
            if (s.mode == CameraMode.NOITE) {
                _state.update { it.copy(nightProgress = 0f) }
                exposed(s)
                engine.shootNight(deviceOrientation, levels.steady) { taken, total -> _state.update { it.copy(nightProgress = taken.toFloat() / total) } }
            } else {
                val flash = when {
                    !s.offer.hasFlash -> StillFlash.OFF
                    s.flash == PhotoFlash.ON -> StillFlash.ON
                    s.flash == PhotoFlash.AUTO && engine.sceneIsDark -> StillFlash.ON
                    else -> StillFlash.OFF
                }
                engine.shoot(deviceOrientation, flash) { exposed(s) }
            }
        }
        if (raw != null) develop(raw, finishFor(s))
        return raw
    }

    /** A luz da foto está entrando: é a hora da piscada e do som. */
    private fun exposed(s: CameraState) {
        _state.update { it.copy(exposureTicks = it.exposureTicks + 1) }
        if (s.settings.shutterSound) runCatching { sounds.play(MediaActionSound.SHUTTER_CLICK) }
    }

    /** Segurar o disparador: fotos seguidas até soltar. */
    fun startBurst() {
        val s = _state.value
        if (s.mode != CameraMode.FOTO || s.busy || !s.ready || burstJob?.isActive == true) return
        if (s.settings.photoHighRes && s.offer.highResMegapixels != null) {
            // Cada foto dessas leva um segundo ou mais: sai uma, e o aviso diz por quê.
            tell("Em alta resolução sai uma foto por vez. Para a sequência, desligue a alta resolução.")
            takePhoto()
            return
        }
        burstHeld = true
        burstJob = viewModelScope.launch(clock) {
            val queue = Channel<RawPhoto>(BURST_BUFFER)
            val saver = launch(darkroom) {
                val name = photoName()
                var n = 0
                for (raw in queue) {
                    n++
                    val finish = finishFor(s)
                    val numbered = PhotoFinish("${ClipNaming.withProject(name, finish.project)}_${"%02d".format(Locale.ROOT, n)}", finish.project, finish.private, finish.aspect, finish.look, null, finish.mirror, finish.stamp)
                    developer.develop(raw, numbered).uri?.let { uri -> _state.update { it.copy(latestCapture = uri) } }
                }
            }
            try {
                val taken = operations.withLock {
                    engine.burst(deviceOrientation, BURST_LIMIT, { burstHeld && isActive }) { raw ->
                        _state.update { it.copy(burstCount = it.burstCount + 1) }
                        queue.send(raw)
                    }
                }
                queue.close()
                if (taken > 1) put(Notice("$taken fotos em sequência.", NoticeKind.DONE, action = NoticeAction.OPEN_LATEST))
                saver.join()
            } finally {
                queue.close()
                _state.update { it.copy(burstCount = 0) }
            }
        }
    }

    fun endBurst() {
        burstHeld = false
    }

    /** Luz longa: o primeiro toque começa a somar, o segundo termina. */
    private fun toggleLight() {
        if (photoJob?.isActive == true) return
        photoJob = viewModelScope.launch(clock) {
            if (!_state.value.lightRunning) {
                // O temporizador vale aqui também: tocar no celular apoiado o faz tremer.
                try {
                    countDown()
                } finally {
                    _state.update { it.copy(countdown = 0) }
                }
                if (!awaitReady()) {
                    warn("A câmera não ficou pronta a tempo. Tente de novo.", sticky = false)
                    return@launch
                }
                operations.withLock {
                    val s = _state.value
                    exposed(s)
                    engine.startLight(s.lightScene)
                    _state.update { it.copy(lightRunning = true, lightElapsedMs = 0) }
                }
                return@launch
            }
            val s = _state.value
            _state.update { it.copy(capturing = true) }
            try {
                val raw = operations.withLock { engine.finishLight(deviceOrientation) }
                if (raw == null) warn("A foto não se formou. Tente de novo.", sticky = false) else develop(raw, finishFor(s))
            } finally {
                _state.update { it.copy(lightRunning = false, capturing = false) }
            }
        }
    }

    // ---------- rostos ----------

    /** Retrato: a pessoa é procurada o tempo todo, para o fundo desfocar ao vivo. */
    private fun watchPeople(mode: CameraMode) {
        val pipeline = engine.pipelineControls
        pipeline.softness = _state.value.settings.portraitBlur
        val on = mode == CameraMode.RETRATO
        pipeline.setPortrait(if (on) sight else null)
        if (!on) _state.update { it.copy(seesPerson = true) }
    }

    /** Foto no sorriso: olha os rostos que a câmera encontrou e dispara quando alguém sorri de verdade. */
    private fun watchSmiles() {
        val s = _state.value
        val wanted = s.settings.smileShutter && (s.mode == CameraMode.FOTO || s.mode == CameraMode.RETRATO) && foreground
        if (!wanted) {
            smileJob?.cancel()
            smileJob = null
            return
        }
        if (smileJob?.isActive == true) return
        smileJob = viewModelScope.launch(observer) {
            var streak = 0
            while (isActive) {
                delay(SMILE_EVERY_MS)
                val now = _state.value
                if (!now.ready || now.busy || now.capturing || now.panel != CameraPanel.NONE || now.standby) continue
                val faces = engine.facesInView()
                if (faces.isEmpty()) {
                    streak = 0
                    continue
                }
                val pixels = snapshot(SMILE_WIDTH, SMILE_HEIGHT) ?: continue
                val meter = smiles ?: SmileMeter(getApplication()).also { smiles = it }
                val best = faces.maxOf { f -> meter.measure(pixels, SMILE_WIDTH, SMILE_HEIGHT, f[0] * SMILE_WIDTH, f[1] * SMILE_HEIGHT, f[2] * SMILE_WIDTH, f[3] * SMILE_HEIGHT) ?: 0f }
                streak = if (best >= SMILE_SCORE) streak + 1 else 0
                if (streak >= SMILE_STREAK) {
                    streak = 0
                    takePhoto()
                    delay(SMILE_REST_MS)
                }
            }
        }
    }

    private suspend fun snapshot(width: Int, height: Int): IntArray? {
        val answer = kotlinx.coroutines.CompletableDeferred<IntArray>()
        engine.pipelineControls.requestSnapshot(width, height) { answer.complete(it) }
        return withTimeoutOrNull(800) { answer.await() }
    }

    // ---------- gravação ----------

    fun toggleRecording() {
        viewModelScope.launch(clock) {
            if (!engine.isRecording && !awaitReady()) {
                warn("A câmera não ficou pronta a tempo. Tente de novo.", sticky = false)
                return@launch
            }
            operations.withLock { if (engine.isRecording) finishRecording() else startRecordingLocked() }
        }
    }

    private suspend fun startRecordingLocked() {
        val s = _state.value
        if (!s.ready || s.photoCapture) return
        if (s.slow && s.offer.slow.isEmpty()) {
            tell("Esta câmera não faz câmera lenta. Troque de câmera ou de modo.")
            return
        }
        if (engine.freeBytes() < MIN_FREE_BYTES) {
            warn("Falta espaço para gravar. Libere pelo menos 500 MB no celular.")
            return
        }
        try {
            // Quem lê pelo medidor sai antes: a gravação pode precisar reabrir o microfone por outro caminho.
            val clip = store.nextClip()
            val withAudio = s.hasAudioPermission && !s.lapse && !s.slow
            val (route, micNotice) = if (withAudio) prepareMic() else mics.routeFor(null) to null
            val project = s.settings.projectName.trim()
            engine.startRecording(
                CameraEngine.ClipRequest(
                    baseName = ClipNaming.withProject(ClipNaming.baseName(clip.first, clip.second, LocalDate.now()), project),
                    project = project.ifEmpty { DEFAULT_PROJECT },
                    private = s.settings.privateCapture,
                    withAudio = withAudio,
                    audioKbps = s.settings.audioKbps,
                    gopSeconds = s.settings.gopSeconds,
                    flat = s.settings.logVideo,
                    lapseSpeed = if (s.lapse) s.settings.lapseSpeed else 0,
                    mic = route,
                ),
                deviceOrientation,
            )
            keepLit = false
            problemTold = null
            _telemetry.update { it.copy(elapsedMs = 0, fileMs = 0, gaps = 0) }
            _state.update { it.copy(recording = true, paused = false, panel = CameraPanel.NONE, zoomFloor = it.zoomModel.minOf(cameraId), zoomCeiling = it.zoomModel.maxOf(cameraId)) }
            when {
                micNotice != null -> warn(micNotice)
                !s.hasAudioPermission && !s.lapse && !s.slow -> put(Notice("Gravando sem som: falta a permissão do microfone.", NoticeKind.WARN, sticky = true, recordingOnly = true))
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            Log.w(LOG_TAG, "a gravacao nao comecou", t)
            warn("A gravação não começou: ${t.message}")
        }
    }

    fun togglePause() {
        viewModelScope.launch(clock) {
            operations.withLock {
                if (!engine.isRecording) return@withLock
                try {
                    if (engine.isPaused) engine.resumeRecording() else engine.pauseRecording()
                } catch (t: Throwable) {
                    failed(t)
                }
                _state.update { it.copy(paused = engine.isPaused) }
            }
        }
    }

    /** Uma foto sem parar o vídeo. */
    fun snapshotWhileRecording() {
        if (_state.value.capturing || !engine.isRecording) return
        viewModelScope.launch(clock) {
            val s = _state.value
            _state.update { it.copy(capturing = true, exposureTicks = it.exposureTicks + 1) }
            try {
                val raw = engine.snapshot(deviceOrientation)
                if (raw == null) {
                    warn("A foto não saiu. O vídeo continua gravando.", sticky = false)
                } else {
                    // A imagem já saiu com o look e o recorte do vídeo: aqui ela só é girada e salva.
                    val project = s.settings.projectName.trim()
                    develop(raw, PhotoFinish(ClipNaming.withProject(photoName(), project), project, s.settings.privateCapture, mirror = false))
                }
            } finally {
                _state.update { it.copy(capturing = false) }
            }
        }
    }

    private suspend fun finishRecording() {
        val recording = engine.isRecording
        // Um toque duplo não pode deixar um arquivo sem imagem: a gravação espera ter um mínimo dentro dela.
        if (recording) withTimeoutOrNull(SHORTEST_CLIP_WAIT_MS) { while (engine.recordingFileNs < SHORTEST_CLIP_NS && engine.recordingProblem == null) delay(40) }
        val result = try {
            engine.stopRecording()
        } catch (t: Throwable) {
            Log.w(LOG_TAG, "a gravacao nao fechou", t)
            warn("A gravação não fechou direito. Ao abrir o app de novo, ele tenta recuperar o vídeo.")
            null
        }
        if (recording) {
            mics.closeBluetooth()
            engine.pipelineControls.previewEnabled = true
            engine.pipelineControls.previewDivisor = 1
            _state.update { it.copy(recording = false, paused = false, screenDark = false, zoomFloor = it.zoomModel.min, zoomCeiling = it.zoomModel.max) }
            changeNotices { recordingEnded() }
        }
        result ?: return
        if (!result.saved) {
            warn("O vídeo não foi salvo. ${result.problem.orEmpty()}".trim())
            return
        }
        val report = ClipReport.of(result, _state.value.settings.fps)
        _state.update { it.copy(latestCapture = result.uri ?: it.latestCapture) }
        val s = _state.value
        if (!s.hasAudioPermission && !s.lapse && !s.slow) {
            put(Notice("${report.text} Ele ficou sem som: falta a permissão do microfone.", NoticeKind.WARN, sticky = true, action = NoticeAction.ALLOW))
        } else {
            put(Notice(report.text, if (report.hasProblem) NoticeKind.WARN else NoticeKind.DONE, sticky = report.hasProblem, action = NoticeAction.OPEN_LATEST))
        }
        viewModelScope.launch(Dispatchers.IO) { verify(result, report.text) }
    }

    /**
     * Confere se o arquivo mostra o que a câmera viu. Se a imagem saiu estragada, avisa, tira o formato da lista e
     * remonta a câmera por um caminho seguro.
     */
    private fun verify(result: ClipResult, shown: String) {
        val uri = result.uri ?: return
        val integrity = runCatching { ClipIntegrity.check(getApplication(), uri, result.references) }.getOrNull()
        result.writeMetadata(integrity)
        val verdict = integrity?.verdict ?: return
        val plan = result.plan
        if (verdict == ImageVerdict.CONFERE) {
            fitView(plan, integrity.viewCrop)
            return
        }
        if (verdict != ImageVerdict.CORROMPIDA && verdict != ImageVerdict.SEM_QUADRO) return
        val culprit = when {
            plan.beyondAnnounced -> {
                memory.refuse(plan.cameraId, plan.width, plan.height, plan.fps)
                "${FormatRules.label(plan.width, plan.height)} a ${plan.fps} saiu da lista desta câmera."
            }
            usedRateKey -> {
                memory.rateKeyIsBad = true
                "Desliguei o ajuste que segura a taxa com o calor."
            }
            else -> ""
        }
        val text = "A imagem deste vídeo saiu estragada: ela não mostra o que a câmera viu. $culprit As próximas gravações usam um caminho seguro.".replace("  ", " ")
        synchronized(board) { board.replace(shown, Notice(text, NoticeKind.WARN, sticky = true, action = NoticeAction.OPEN_LATEST)) }
        put(Notice(text, NoticeKind.WARN, sticky = true, action = NoticeAction.OPEN_LATEST))
        if (!engine.isRecording) rebuild()
    }

    /**
     * Num formato que já veio liberado para este modelo, a primeira gravação mostra se a câmera fecha o quadro no arquivo.
     * Se fecha, o visor passa a mostrar só o que é gravado.
     */
    private fun fitView(plan: ClipPlan, crop: Float) {
        if (!plan.beyondAnnounced || !plan.direct || crop >= 1f) return
        val route = memory.of(plan.cameraId, overrides).proven[FormatRules.key(plan.width, plan.height, plan.fps)] ?: return
        if (route.kind != RouteKind.DIRETO || route.viewCrop < 1f) return
        memory.prove(plan.cameraId, plan.width, plan.height, plan.fps, route.copy(viewCrop = crop))
        if (!engine.isRecording) rebuild()
    }

    /** Encerra a gravação de propósito para salvar o arquivo inteiro. O motivo fica na tela até um toque. */
    private fun stopToSave(reason: String) {
        if (savingStop || !engine.isRecording) return
        savingStop = true
        viewModelScope.launch(clock) {
            try {
                operations.withLock { if (engine.isRecording) finishRecording() }
                warn(reason, action = NoticeAction.OPEN_LATEST)
            } finally {
                savingStop = false
            }
        }
    }

    /** Marca um momento no clipe em gravação (retomada, seção). Sem gravação, não faz nada. */
    fun addMarker(label: String) = engine.addMarker(label)

    // ---------- relógio da tela ----------

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch(clock) {
            var count = 0
            while (isActive) {
                tick(count % VITALS_EVERY_TICKS == 0)
                count++
                delay(TICK_MS)
            }
        }
    }

    private fun tick(slow: Boolean) {
        val recording = engine.isRecording
        val s = _state.value
        maybeStandby(recording)
        if (slow || count4()) watchMacro()
        reactToHeat(recording, _telemetry.value.vitals.thermalStatus)
        maybeDarkenScreen(recording)
        val fps = if (recording && !s.lapse) engine.recordingFps else engine.inputFps
        val target = if (s.slow) s.settings.slowFps else s.settings.fps
        // A taxa só importa para o vídeo comum: na foto, o visor mais lento não muda nada; na câmera lenta parada, o
        // visor anda a 30 de propósito.
        val judged = !s.photoCapture && !s.lapse && !engine.isPaused && !(s.slow && !recording) && s.ready && s.search == null
        lowFpsTicks = if (judged && fps > 0 && fps < target * LOW_FPS_RATIO) lowFpsTicks + 1 else 0
        val free = if (slow) engine.freeBytes() else -1L
        val info = engine.lastCapture
        _telemetry.update { now ->
            now.copy(
                elapsedMs = if (recording) engine.recordingElapsedNs / 1_000_000 else now.elapsedMs,
                fileMs = if (recording) engine.recordingFileNs / 1_000_000 else now.fileMs,
                realFps = fps,
                fpsIsLow = lowFpsTicks >= LOW_FPS_TICKS,
                gaps = engine.recordingGaps,
                peakLeft = audioHub.peakLeft,
                peakRight = audioHub.peakRight,
                vitals = if (slow) vitalsReader.read() else now.vitals,
                // No time-lapse, o que importa é quanto tempo ainda dá para ficar gravando, e não quanto o vídeo dura.
                remainingSeconds = if (free >= 0) StorageMath.remainingSeconds((free - MIN_FREE_BYTES).coerceAtLeast(0), s.offer.bitrateBps) * (if (s.lapse) s.settings.lapseSpeed else 1) else now.remainingSeconds,
                iso = info.iso,
                exposureNs = info.exposureNs,
            )
        }
        if (s.lightRunning) _state.update { it.copy(lightElapsedMs = it.lightElapsedMs + TICK_MS) }
        if (!recording) return
        val vitals = _telemetry.value.vitals
        if (_telemetry.value.fpsIsLow && !rateNoticeShown) {
            // O cartão explica e sai; a taxa de agora continua escrita ao lado do tempo enquanto estiver baixa.
            rateNoticeShown = true
            put(Notice(RateNotice.whileRecording(fps, vitals.thermalStatus), NoticeKind.WARN, recordingOnly = true))
        }
        // Uma vez por problema: um aviso já lido e fechado não volta a cada instante.
        engine.recordingProblem?.takeIf { it != problemTold }?.let {
            problemTold = it
            put(Notice("Problema na gravação: $it", NoticeKind.WARN, sticky = true, recordingOnly = true))
        }
        if (free in 0 until MIN_FREE_BYTES) stopToSave("O espaço acabou. A gravação foi encerrada e salva para o arquivo não se perder.")
        if (slow && !vitals.charging && (vitals.batteryPercent ?: 100) <= SAVE_BATTERY_PERCENT) stopToSave("A bateria está em ${vitals.batteryPercent}%. A gravação foi encerrada e salva antes que o celular desligue.")
        if (slow && vitals.thermalStatus >= SAVE_THERMAL_STATUS) stopToSave(HEAT_STOP)
    }

    private var macroCounter = 0

    private fun count4(): Boolean = ++macroCounter % 2 == 0

    /** Reação gradual ao calor: tira carga do visor e avisa. O arquivo não muda e a gravação não para. */
    private fun reactToHeat(recording: Boolean, thermal: Int) {
        if (!recording) {
            heatNoticeShown = false
            rateNoticeShown = false
            return
        }
        val hot = thermal >= HOT_THERMAL_STATUS
        engine.pipelineControls.previewDivisor = if (hot) 2 else 1
        if (hot && !heatNoticeShown) {
            heatNoticeShown = true
            tell("O celular esquentou: o visor passou a mostrar menos quadros. O arquivo não muda.")
        }
    }

    /**
     * Gravando, a tela apaga sozinha depois de alguns segundos sem toque, se a pessoa ligou isso. Nunca no teleprompter:
     * ali a tela está sendo lida.
     */
    private fun maybeDarkenScreen(recording: Boolean) {
        val s = _state.value
        if (!recording || !s.settings.darkScreenWhileRecording || s.screenDark || keepLit || s.mode == CameraMode.PROMPTER || s.panel != CameraPanel.NONE) return
        if (_telemetry.value.elapsedMs < DARK_AFTER_MS || System.currentTimeMillis() - lastInteractionMs < DARK_AFTER_MS) return
        setScreenDark(true)
    }

    /** Apaga a tela durante a gravação: é o que mais tira calor do aparelho. Um toque acende de novo. */
    fun setScreenDark(dark: Boolean) {
        engine.pipelineControls.previewEnabled = !dark
        _state.update { it.copy(screenDark = dark) }
    }

    /** Qualquer toque, botão ou comando de voz: a câmera não entra em espera. */
    fun touch() {
        lastInteractionMs = System.currentTimeMillis()
        if (_state.value.standby) {
            _state.update { it.copy(standby = false) }
            rebuild()
        }
    }

    /**
     * Parada há minutos, sem gravar e sem ninguém mexer, a câmera entra em espera. O teleprompter não entra: quem lê
     * não toca na tela. Nem a foto no sorriso: ela existe para ninguém precisar tocar. Nem com a TV mostrando a imagem:
     * quem se enquadra por ela está longe do celular.
     */
    private fun maybeStandby(recording: Boolean) {
        val s = _state.value
        if (recording || s.standby || !s.settings.standbyEnabled || !s.ready || s.busy || s.mode == CameraMode.PROMPTER || s.settings.smileShutter || tv.state.value.watching) return
        if (System.currentTimeMillis() - lastInteractionMs < STANDBY_MS) return
        viewModelScope.launch(clock) {
            operations.withLock {
                // Um toque que chegou enquanto isto esperava a vez vale mais que o descanso.
                if (engine.isRecording || !foreground || _state.value.standby || System.currentTimeMillis() - lastInteractionMs < STANDBY_MS) return@withLock
                runCatching { engine.close() }
                _state.update { it.copy(standby = true, ready = false, panel = CameraPanel.NONE) }
                refreshMeter()
            }
        }
    }

    // ---------- comandos de voz ----------

    /**
     * Um comando de voz entendido. Se precisa de outro modo (gravar estando na foto, por exemplo), troca e espera a
     * câmera ficar pronta antes de cumprir.
     */
    fun onVoiceCommand(command: VoiceCommand) {
        touch()
        val s = _state.value
        val recording = engine.isRecording
        fun heard(done: Boolean, why: String? = null) {
            _state.update { it.copy(voiceHeard = VoiceHeard(command.label, done)) }
            why?.let { tell(it) }
        }
        fun unlessBusy(what: String, action: () -> Unit) = if (s.busy) heard(false, s.busyText(what)) else { heard(true); action() }
        when (command) {
            VoiceCommand.GRAVAR -> if (recording) {
                heard(false, "Já está gravando.")
            } else {
                unlessBusy("gravar") {
                    if (s.photoCapture) setMode(CameraMode.VIDEO)
                    toggleRecording()
                }
            }
            VoiceCommand.PARAR -> if (recording) {
                heard(true)
                if (s.screenDark) setScreenDark(false)
                toggleRecording()
            } else {
                heard(false, "Não há gravação em andamento.")
            }
            VoiceCommand.FOTO -> if (recording) {
                heard(true)
                snapshotWhileRecording()
            } else {
                unlessBusy("tirar outra") {
                    if (!s.photoCapture || s.mode == CameraMode.LUZ) setMode(CameraMode.FOTO)
                    takePhoto()
                }
            }
            VoiceCommand.MODO_FOTO -> unlessBusy("trocar de modo") { setMode(CameraMode.FOTO) }
            VoiceCommand.MODO_VIDEO -> unlessBusy("trocar de modo") { setMode(CameraMode.VIDEO) }
            VoiceCommand.VIRAR -> unlessBusy("trocar de câmera") { flip() }
            VoiceCommand.APAGAR_TELA -> if (recording) {
                heard(true)
                keepLit = false
                setScreenDark(true)
            } else {
                heard(false, "Por voz, a tela apaga durante a gravação. Parada, a câmera descansa sozinha.")
            }
            VoiceCommand.ACENDER_TELA -> {
                heard(true)
                keepLit = true
                if (s.screenDark) setScreenDark(false)
            }
        }
    }

    fun setVoiceStatus(text: String?) = _state.update { it.copy(voiceStatus = text) }

    // ---------- ajustes ----------

    /** Guarda os ajustes pedidos. Uma gravação por vez e sempre com o valor mais novo: a ordem nunca se inverte. */
    private fun saveRequested() {
        // Antes de ler o que está guardado, gravar seria apagar.
        if (!loaded) return
        unsaved.set(true)
        viewModelScope.launch(clock) {
            // Arrastar um controle muda o valor dezenas de vezes por segundo: grava-se só o último de cada leva.
            saveLock.withLock { if (unsaved.compareAndSet(true, false)) runCatching { store.writeVideoSettings(json.encodeToString(VideoSettings.serializer(), requested)) } }
        }
    }

    /** Preferências que não mexem na câmera (grade, look, temporizador): guardam e valem na hora. */
    fun updatePrefs(change: (VideoSettings) -> VideoSettings) {
        val before = requested
        requested = change(requested)
        _state.update { it.copy(settings = change(it.settings)) }
        applyTools(_state.value.settings)
        saveRequested()
        watchSmiles()
        if (before.soundMeter != requested.soundMeter) refreshMeter()
        if (FormatRules.needsGpu(before) != FormatRules.needsGpu(requested)) onLookChangedPath()
    }

    /**
     * Ajustes que remontam a câmera. Partem do que a pessoa pediu, não do que a câmera atual aceita: mexer num ajuste
     * na frontal não rebaixa o 4K a 60 guardado para a traseira.
     */
    fun updateSettings(change: (VideoSettings) -> VideoSettings) {
        if (_state.value.busy) {
            tell(_state.value.busyText("mudar este ajuste"))
            return
        }
        val shown = _state.value.settings
        requested = change(requested)
        val camera = facts()
        val next = if (camera == null) requested else effective(requested, camera, _state.value.mode)
        // O seletor muda na hora, já com o que a câmera atual aceita: não espera a câmera reabrir.
        _state.update { it.copy(settings = next) }
        explainDrop(shown, next)
        saveRequested()
        rebuild()
    }

    /** O look, a proporção e o log precisam da GPU, e com eles o formato pode descer. Isso nunca acontece calado. */
    private fun explainDrop(shown: VideoSettings, next: VideoSettings) {
        if (_state.value.photoCapture || !FormatRules.needsGpu(next)) return
        if (next.width * next.height < shown.width * shown.height || next.fps < shown.fps) {
            tell("Com look, log ou outra proporção, esta câmera grava em ${FormatRules.label(next.width, next.height)} a ${next.fps}. Sem eles, volta para ${FormatRules.label(shown.width, shown.height)} a ${shown.fps}.")
        }
    }

    private fun onLookChangedPath() {
        val s = _state.value
        if (engine.isRecording) {
            if (requested.lookId != null && s.offer.route == RouteKind.DIRETO) tell("Neste formato o look não entra no vídeo que está gravando. Ele vale a partir do próximo.")
            return
        }
        if (s.photoCapture || s.slow) return
        val camera = facts() ?: return
        val next = effective(requested, camera, s.mode)
        val same = next.width == s.settings.width && next.height == s.settings.height && next.fps == s.settings.fps
        val route = FormatRules.route(camera, next.width, next.height, next.fps, knowledge, gpuOnly(s.mode) || FormatRules.needsGpu(next))
        if (same && s.offer.route == route?.kind) return
        _state.update { it.copy(settings = next) }
        explainDrop(s.settings, next)
        rebuild()
    }

    fun chooseSize(size: ResolutionOption) = updateSettings { it.copy(width = size.width, height = size.height) }

    /**
     * A taxa escolhida. Uma que só existe sem look, sem log e em 16:9 leva os três junto e avisa. Uma que a câmera não
     * anuncia é procurada na hora. O toque sempre faz o que a pessoa pediu, ou explica.
     */
    fun chooseRate(option: RateOption) {
        val s = _state.value
        when (option.state) {
            RateState.PRONTA -> updateSettings { it.copy(fps = option.fps) }
            RateState.IMPEDIDA -> {
                updateSettings { it.copy(fps = option.fps, videoAspect = Aspects.video.first().id, logVideo = false, lookId = null) }
                tell("${option.fps} quadros por segundo nesta resolução só existem em 16:9, sem log e sem look: desliguei o que estava ligado.")
            }
            RateState.TESTAR, RateState.RECUSADA -> searchFormat(s.settings.width, s.settings.height, option.fps)
        }
    }

    /** Procura na câmera de agora um formato que ela não anuncia, e o libera se a imagem conferir. */
    fun searchFormat(width: Int, height: Int, fps: Int) {
        val camera = facts() ?: return
        if (_state.value.busy) return
        val label = "${FormatRules.label(width, height)} a $fps"
        val mimes = listOf(requested.mime, if (requested.mime == Mime.HEVC) Mime.AVC else Mime.HEVC).filter { mime -> VideoOptions.codecs(profile).any { it.mime == mime } }
        _state.update { it.copy(search = SearchProgress(label, 0, 1), panel = CameraPanel.NONE) }
        searchJob = viewModelScope.launch(clock) {
            operations.withLock {
                val search = FormatSearch(getApplication(), engine)
                try {
                    val bitrate = bitrate(requested.copy(width = width, height = height, fps = fps))
                    val found = search.run(camera.id, width, height, fps, mimes, bitrate, onStep = { step, total -> _state.update { it.copy(search = SearchProgress(label, step, total)) } }, keepGoing = { isActive && foreground })
                    saveSearchReport(camera, width, height, fps, found)
                    if (found.route != null) {
                        memory.prove(camera.id, width, height, fps, found.route)
                        requested = requested.copy(width = width, height = height, fps = fps, videoAspect = Aspects.video.first().id, logVideo = false, lookId = null)
                        saveRequested()
                        put(Notice("$label liberado na câmera ${if (camera.isFront) "frontal" else "traseira"}.", NoticeKind.DONE, sticky = true))
                    } else if (isActive && foreground) {
                        memory.refuse(camera.id, width, height, fps)
                        val best = found.attempts.maxOfOrNull { it.cameraFps } ?: 0.0
                        warn("Esta câmera não entregou $label: fiz ${found.attempts.size} pedidos diferentes e ela ficou em ${"%.0f".format(Locale.ROOT, best)} quadros por segundo. O relatório está em Documentos/FGCine.")
                    }
                } finally {
                    _state.update { it.copy(search = null) }
                    withTimeoutOrNull(500) { search.cleanUp() }
                }
                if (foreground) buildLocked()
            }
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        rebuild()
    }

    /** O que a câmera respondeu a cada pedido: é o que permite descobrir o que falta. */
    private fun saveSearchReport(camera: CameraFacts, width: Int, height: Int, fps: Int, found: FormatSearch.Result) {
        runCatching {
            val text = buildString {
                appendLine("FG Cine: busca de ${width}x$height a $fps na câmera ${camera.id} (${camera.facing})")
                appendLine("${profile.system.manufacturer} ${profile.system.model}, Android ${profile.system.androidRelease}, ${LocalDateTime.now()}")
                appendLine(if (found.route != null) "Resultado: liberado com o pedido \"${found.route.recipe}\"" else "Resultado: nenhum pedido funcionou")
                found.attempts.forEach { appendLine("- ${it.describe()}") }
                appendLine()
                appendLine("O que a câmera declara em chaves próprias:")
                engine.controller.vendorCapabilities(camera.id).forEach { (name, values) -> appendLine("- $name = $values") }
            }
            saveDocument("Busca_${FormatRules.label(width, height)}_${fps}_camera${camera.id}.txt", "text/plain", "Documents/FGCine", text)
        }
    }

    private fun saveDocument(name: String, mime: String, folder: String, text: String) {
        val resolver = getApplication<Application>().contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
            put(MediaStore.Files.FileColumns.MIME_TYPE, mime)
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, folder)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
        checkNotNull(resolver.openOutputStream(uri)).use { it.write(text.toByteArray()) }
    }

    /** A escolha de microfone vale na hora, inclusive gravando (o Bluetooth só entra na próxima tomada). */
    fun setMicChoice(choice: MicChoice) {
        updatePrefs { it.copy(micChoice = choice) }
        refreshMic(announce = true)
    }

    /** Troca o projeto ativo (vazio volta aos nomes padrão). Não renomeia nada do que já foi gravado. */
    fun setProject(name: String) {
        val clean = name.trim().take(MAX_PROJECT_CHARS)
        updatePrefs { s ->
            s.copy(projectName = clean, recentProjects = if (clean.isEmpty()) s.recentProjects else (listOf(clean) + s.recentProjects.filter { it != clean }).take(MAX_RECENT_PROJECTS))
        }
    }

    // ---------- imagem ----------

    /** Liga na GPU o look, o realce de foco, a zebra e o histograma escolhidos, e no microfone o ganho e o filtro. */
    private fun applyTools(settings: VideoSettings) {
        val s = _state.value
        val pipeline = engine.pipelineControls
        pipeline.peaking = settings.peaking
        pipeline.zebra = settings.zebra
        pipeline.softness = settings.portraitBlur
        val log = settings.logVideo && !s.photoCapture && s.mode != CameraMode.LENTA
        pipeline.flatFile = log
        pipeline.flatViewCorrected = settings.logViewCorrected
        if (log) saveFlatRestoreLut()
        pipeline.lutStrength = settings.lookStrength
        pipeline.onHistogram = if (settings.histogram) { bins -> _histogram.value = bins } else null
        if (!settings.histogram) _histogram.value = null
        audioHub.shaper.gainDb = settings.micGainDb
        audioHub.shaper.windCut = settings.windCut
        // Um look que não vai para o arquivo também não aparece no visor: o que se vê é o que sai.
        val wanted = settings.lookId?.takeIf { s.mode.acceptsLook }
        if (wanted == appliedLook) return
        appliedLook = wanted
        viewModelScope.launch(Dispatchers.Default) {
            val lut = runCatching { looks.lut(wanted) }.getOrNull()
            runCatching { pipeline.setLut(lut?.size ?: 0, lut?.toRgba()) }.onFailure { appliedLook = NO_LOOK_YET }
            if (wanted != null && lut == null) warn("Esse look não pôde ser carregado. A imagem segue natural.", sticky = false)
        }
    }

    /** Na primeira vez que o log é ligado, a LUT de correção vai para Documents/FGCine/LUTs, para o editor. */
    private fun saveFlatRestoreLut() {
        if (lensPrefs.getBoolean("lut_flat_salva", false) || !savingFlatLut.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                saveDocument("FG-Flat-para-Rec709.cube", "application/octet-stream", "Documents/FGCine/LUTs", CubeFile.write(FlatLog.restoreLut(), "FG Flat para Rec.709"))
            }.onSuccess {
                lensPrefs.edit().putBoolean("lut_flat_salva", true).apply()
                tell("A LUT que devolve a cor normal está em Documentos/FGCine/LUTs, para usar no editor.")
            }.onFailure { savingFlatLut.set(false) }
        }
    }

    fun refreshLooks() = _state.update { it.copy(looks = looks.all()) }

    /** Mostra a imagem sem o look enquanto [original], para comparar. O arquivo de uma gravação em curso não muda. */
    fun compareLook(original: Boolean) {
        engine.pipelineControls.viewLutStrength = if (original) 0f else null
    }

    /** Volta tudo ao que era na primeira vez. O que foi feito e o que foi testado ficam. */
    fun resetSettings() {
        if (_state.value.busy) return
        requested = VideoSettings(mode = _state.value.mode.name, recentProjects = requested.recentProjects)
        _state.update { it.copy(settings = requested, manual = ManualControls()) }
        saveRequested()
        refreshMic(announce = false)
        watchSmiles()
        rebuild()
        tell("Ajustes originais restaurados.")
    }

    /**
     * As miniaturas dos looks: a cena de agora passada por cada um, refeita enquanto o painel está aberto, para
     * acompanhar a câmera. Se a imagem demora, ficam as de antes; se nunca houve nenhuma, uma cena desenhada.
     */
    fun loadLookThumbnails() {
        _state.update { it.copy(looks = looks.all()) }
        thumbsJob?.cancel()
        thumbsJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive && _state.value.panel == CameraPanel.LOOKS) {
                val s = _state.value
                // A imagem vem como aparece na tela em pé. Com o celular deitado, é o painel que a gira ao desenhar.
                val height = (THUMB_WIDTH * s.viewAspect.coerceIn(1f, 1.34f)).toInt()
                val scene = if (s.ready) snapshot(THUMB_WIDTH, height) else null
                val pixels = scene ?: if (s.lookThumbs.isEmpty()) LookThumbnails.sampleScene(THUMB_WIDTH, height) else null
                if (pixels != null) {
                    val thumbs = HashMap<String, Bitmap>()
                    thumbs[""] = Bitmap.createBitmap(pixels, THUMB_WIDTH, height, Bitmap.Config.ARGB_8888)
                    for (look in s.looks) {
                        val lut = runCatching { looks.lut(look.id) }.getOrNull() ?: continue
                        thumbs[look.id] = LookThumbnails.grade(pixels, THUMB_WIDTH, height, lut)
                    }
                    ensureActive()
                    _state.update { it.copy(lookThumbs = thumbs) }
                }
                // Gravando, o processador é do vídeo: uma passada basta.
                if (scene != null && engine.isRecording) break
                delay(THUMBS_EVERY_MS)
            }
        }
    }

    /** Importa um .cube escolhido pela pessoa e já o deixa ativo. */
    fun importLook(uri: Uri, displayName: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { looks.import(uri, displayName) }
                .onSuccess { look ->
                    updatePrefs { it.copy(lookId = look.id, lookStrength = 1f) }
                    loadLookThumbnails()
                    tell("Look importado: ${look.name}.")
                }
                .onFailure { warn("Não foi possível importar: ${it.message}", sticky = false) }
        }
    }

    fun deleteLook(id: String) {
        looks.delete(id)
        if (_state.value.settings.lookId == id) updatePrefs { it.copy(lookId = null) }
        refreshLooks()
    }

    fun onPreviewSurface(surface: Surface?) {
        previewSurface = surface
        if (surface == null) {
            // O sistema destrói a superfície assim que isto volta: a GPU precisa largar dela antes.
            runCatching { engine.attachPreview(null) }
            return
        }
        viewModelScope.launch(clock) {
            operations.withLock { runCatching { engine.attachPreview(surface) }.onFailure { failed(it) } }
        }
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().getSystemService(PowerManager::class.java).removeThermalStatusListener(thermalListener) }
        // Normalmente a gravação já fechou quando a tela saiu (onBackground); aqui é só a garantia.
        if (engine.isRecording) runCatching { runBlocking { engine.stopRecording() } }
        levels.stop()
        mics.stopWatching()
        mics.closeBluetooth()
        tv.release()
        engine.release()
        runCatching { audioHub.detach(METER_KEY) }
        darkroom.close()
        observer.close()
        sight.close()
    }

    private companion object {
        const val LOG_TAG = "FGCine"
        const val METER_KEY = "medidor"
        const val DEFAULT_PROJECT = "Geral"
        const val NO_LOOK_YET = "nenhum"
        const val MAX_PROJECT_CHARS = 40
        const val MAX_RECENT_PROJECTS = 6
        const val TICK_MS = 125L
        const val VITALS_EVERY_TICKS = 16
        const val LOW_FPS_RATIO = 0.97
        const val LOW_FPS_TICKS = 24
        const val MIN_FREE_BYTES = 500_000_000L
        const val RECONNECT_DELAY_MS = 1_500L

        /** A partir desta taxa se confere se a câmera a entrega pela GPU, depois de quanto tempo, e o que conta como metade. */
        const val HIGH_RATE = 60
        const val RATE_WATCH_MS = 2_500L
        const val HALF_RATE_SHARE = 0.7
        const val HOT_THERMAL_STATUS = 3
        const val DARK_AFTER_MS = 5_000L
        const val MAX_WAITING_SHOTS = 3

        /** O menor vídeo que vale a pena fechar, e quanto esperar por ele. */
        const val SHORTEST_CLIP_NS = 500_000_000L
        const val SHORTEST_CLIP_WAIT_MS = 1_500L
        const val STANDBY_MS = 180_000L

        /** Emergência térmica do Android (5 de 6): a câmera ou o celular podem desligar a qualquer momento. */
        const val SAVE_THERMAL_STATUS = PowerManager.THERMAL_STATUS_EMERGENCY
        const val HEAT_STOP = "O celular chegou ao limite de calor. A gravação foi encerrada e salva antes que o Android desligasse a câmera. Deixe esfriar à sombra antes de continuar."
        const val SAVE_BATTERY_PERCENT = 2
        const val READY_TIMEOUT_MS = 6_000L
        const val THUMB_WIDTH = 120
        const val THUMBS_EVERY_MS = 450L
        const val TELE_SEARCH_RANGE = 1.5f
        const val TELE_SETTLE_MS = 900L
        const val WIDE_THRESHOLD = 0.93f

        /** Abrindo, a ultra-angular entra quando a principal já mostra tudo; fechando, a principal entra um pouco depois do 1×. */
        const val WIDE_FROM = 1.03f
        const val MAIN_FROM = 1.05f

        /** De que parte do zoom da tele em diante se vigia a troca que a câmera faz sozinha. */
        const val TELE_WATCH_SHARE = 0.62f
        const val SURE_FIT = 0.6f
        const val TURN_DEGREES = 60
        const val MACRO_MAX_ZOOM = 1.6f
        const val MACRO_NEAR_SHARE = 0.9f
        const val MACRO_ENTER_TICKS = 6
        const val MACRO_EXIT_DIOPTERS = 4f
        const val MACRO_EXIT_TICKS = 8
        const val BURST_LIMIT = 100
        const val BURST_BUFFER = 6
        const val SMILE_EVERY_MS = 220L
        const val SMILE_WIDTH = 480
        const val SMILE_HEIGHT = 640
        const val SMILE_SCORE = 0.7f
        const val SMILE_STREAK = 2
        const val SMILE_REST_MS = 2_500L
        const val SELFIE_LIGHT_MS = 550L
        const val SLOW_BITS_PER_PIXEL = 0.26
        val MACRO_MODES = setOf(CameraMode.FOTO, CameraMode.VIDEO)
        val KELVIN_PRESETS = setOf("INCANDESCENT", "FLUORESCENT", "DAYLIGHT", "CLOUDY_DAYLIGHT")
    }
}
