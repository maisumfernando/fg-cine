package com.fgcine.feature.video

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.monitor.FoundTv
import com.fgcine.core.monitor.Greeting
import com.fgcine.core.monitor.KnownTv
import com.fgcine.core.monitor.KnownTvs
import com.fgcine.core.monitor.Meeting
import com.fgcine.core.monitor.MonitorEncoder
import com.fgcine.core.monitor.MonitorPlan
import com.fgcine.core.monitor.Note
import com.fgcine.core.monitor.Outbox
import com.fgcine.core.monitor.Parcel
import com.fgcine.core.monitor.Peer
import com.fgcine.core.monitor.SteadyRadio
import com.fgcine.core.monitor.TvFinder
import com.fgcine.core.monitor.TvWire
import com.fgcine.core.monitor.atHome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Em que pé está a conversa com a TV. */
enum class TvStep { IDLE, CONNECTING, PAIRING, READY }

/** O que a tela mostra sobre a TV. */
data class TvState(
    val step: TvStep = TvStep.IDLE,
    val searching: Boolean = false,
    val found: List<FoundTv> = emptyList(),
    /** As TVs já autorizadas neste celular. */
    val known: List<Peer> = emptyList(),
    val tv: Peer? = null,
    /** O número que as duas telas mostram na primeira vez; nulo depois de confirmado aqui. */
    val code: String? = null,
    /** A imagem da câmera está saindo para a TV agora. */
    val watching: Boolean = false,
    /** O som do microfone também. */
    val listening: Boolean = false,
    val automatic: Boolean = true,
    val mirrored: Boolean = false,
    val problem: String? = null,
)

/**
 * A imagem limpa da câmera numa TV com o FG Launcher. O celular chama a TV; ela decide quando quer a imagem, e só então o
 * codificador liga. Nada disto toca na gravação: se faltar fôlego para as duas coisas, quem para é a TV.
 */
class TvDesk(
    context: Context,
    private val scope: CoroutineScope,
    private val engine: CameraEngine,
    private val audio: AudioHub,
    private val camera: StateFlow<CameraState>,
    private val telemetry: StateFlow<CameraTelemetry>,
    private val orientation: StateFlow<Int>,
    private val orders: Orders,
) {
    /** O que a TV pode pedir, pelo controle remoto dela. */
    interface Orders {
        fun record()
        fun look(id: String?)
    }

    private val app = context.applicationContext
    private val known = KnownTvs(app)
    private val radio = SteadyRadio(app)
    private val _state = MutableStateFlow(TvState(known = known.all().map { it.peer }, automatic = known.automatic, mirrored = known.mirrored))
    val state: StateFlow<TvState> = _state.asStateFlow()

    private val arrivals = Channel<FoundTv>(16, BufferOverflow.DROP_OLDEST)
    private val finder = TvFinder(app) { tv ->
        _state.update { it.copy(found = (it.found.filter { old -> old.peer.id != tv.peer.id } + tv).sortedBy { found -> found.peer.name }) }
        arrivals.trySend(tv)
    }

    @Volatile private var awake = false
    private var job: Job? = null
    private var searchJob: Job? = null
    @Volatile private var talk: Talk? = null
    @Volatile private var yes: CompletableDeferred<Boolean>? = null

    /** A apresentação em curso, para poder fechá-la: a thread que espera a TV só acorda se o fio cair. */
    @Volatile private var greeting: TvWire? = null

    /** Uma conversa aberta com uma TV. */
    private class Talk(val meeting: Meeting, val box: Outbox)

    // ---------- achar e autorizar ----------

    /** O app apareceu na tela. Quem já autorizou uma TV é reconhecido por ela na hora; quem nunca usou não procura nada. */
    fun onForeground() {
        awake = true
        if (known.automatic && known.all().isNotEmpty()) hunt()
    }

    /** O app saiu da tela: a TV fica sabendo e a conversa acaba. */
    fun onBackground() {
        awake = false
        stopSearch()
        hangUp()
    }

    /** A pessoa quer escolher uma TV: procura e mostra as que respondem. */
    fun search() {
        if (_state.value.searching) return
        _state.update { it.copy(searching = true, found = emptyList(), problem = null) }
        searchJob = scope.launch(Dispatchers.IO) {
            finder.start()
            try {
                while (isActive) {
                    delay(CALL_AGAIN_MS)
                    finder.call()
                }
            } finally {
                finder.stop()
            }
        }
    }

    fun stopSearch() {
        searchJob?.cancel()
        searchJob = null
        _state.update { it.copy(searching = false) }
    }

    /** Liga para a TV escolhida. Se é a primeira vez, as duas telas mostram um número para conferir. */
    fun choose(tv: FoundTv) {
        stopSearch()
        hangUp()
        awake = true
        _state.update { it.copy(step = TvStep.CONNECTING, tv = tv.peer, problem = null) }
        job = scope.launch(Dispatchers.IO) {
            if (!attempt(tv, asked = true) && isActive) _state.update { it.copy(step = TvStep.IDLE, tv = null, code = null, problem = it.problem ?: "A TV não respondeu. Confira se o FG Launcher está aberto nela e se os dois estão no mesmo Wi-Fi.") }
            if (isActive && known.automatic && known.all().isNotEmpty()) keepTrying()
        }
    }

    /** O número da TV é igual ao daqui? */
    fun confirm(same: Boolean) { yes?.complete(same) }

    /** Pede à TV que mostre a imagem agora, em tela cheia. */
    fun show() { talk?.box?.note(Note("show")) }

    fun setAutomatic(on: Boolean) {
        known.automatic = on
        _state.update { it.copy(automatic = on) }
        if (on && awake && _state.value.step == TvStep.IDLE && known.all().isNotEmpty()) hunt()
    }

    fun setMirrored(on: Boolean) {
        known.mirrored = on
        _state.update { it.copy(mirrored = on) }
        scope.launch(Dispatchers.Default) { arrange() }
    }

    /** Encerra a conversa de agora. A TV continua autorizada. */
    fun disconnect() {
        hangUp()
        _state.update { it.copy(step = TvStep.IDLE, tv = null) }
    }

    fun forget(id: String) {
        val current = talk?.takeIf { it.meeting.peer.id == id }
        current?.box?.note(Note("forget"))
        known.forget(id)
        _state.update { it.copy(known = known.all().map { tv -> tv.peer }) }
        if (current != null) disconnect()
    }

    private fun hunt() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { keepTrying() }
    }

    private fun hangUp() {
        job?.cancel()
        job = null
        greeting?.close()
        greeting = null
        // Fechar o fio é o que acorda a thread que está esperando a TV falar.
        talk?.let { current ->
            talk = null
            current.box.note(Note("bye"))
            scope.launch(Dispatchers.IO) { current.box.finish() }
        }
        _state.update { it.copy(step = TvStep.IDLE, tv = null, code = null) }
    }

    /**
     * Enquanto o app está aberto, tenta as TVs conhecidas: primeiro no endereço da última vez, que responde num piscar, e
     * depois procurando, porque o roteador pode ter dado outro. Fora de casa, sem rede por perto, não há o que tentar.
     */
    private suspend fun keepTrying() = coroutineScope {
        var rest = 3_000L
        var alone = 0
        while (isActive && awake && known.all().isNotEmpty()) {
            if (!finder.hasNeighbours()) {
                delay(NO_NETWORK_MS)
                continue
            }
            var talked = false
            for (tv in known.all()) if (attempt(FoundTv(tv.peer, tv.host, tv.port), asked = false)) talked = true
            // Gravando, nada de varrer a rede: só o endereço de sempre, que é o bastante para voltar de uma queda do Wi-Fi.
            val worthIt = alone < EAGER_ROUNDS || alone % SEARCH_EVERY == 0
            if (!talked && awake && worthIt && !camera.value.recording) {
                while (arrivals.tryReceive().isSuccess) Unit
                val mine = searchJob == null
                if (mine) finder.start() else finder.call()
                withTimeoutOrNull(FIND_MS) {
                    while (!talked) {
                        val tv = arrivals.receive()
                        if (known.all().any { it.peer.id == tv.peer.id }) talked = attempt(tv, asked = false)
                    }
                }
                if (mine && searchJob == null) finder.stop()
            }
            alone = if (talked) 0 else alone + 1
            rest = if (talked) 1_000L else (rest * 2).coerceAtMost(MAX_REST_MS)
            delay(rest)
        }
    }

    /**
     * Uma ligação, do começo ao fim. @param asked foi a pessoa quem pediu: só assim o app pergunta alguma coisa.
     * @return falso se a TV não atendeu ou não foi autorizada.
     */
    private suspend fun attempt(tv: FoundTv, asked: Boolean): Boolean {
        val socket = Socket()
        try {
            val address = runInterruptible { InetAddress.getByName(tv.host) }
            // O app fala com aparelhos da casa e com mais ninguém.
            if (!address.atHome()) return false
            runInterruptible { socket.connect(InetSocketAddress(address, tv.port), CONNECT_MS) }
            val meeting = runInterruptible { Greeting.asPhone(socket, known.me, known::secretOf) }
            if (!meeting.trusted) {
                if (!asked) return false
                if (!pair(meeting)) return false
            }
            known.save(KnownTv(meeting.peer, if (meeting.trusted) checkNotNull(known.secretOf(meeting.peer.id)) else meeting.secret, tv.host, tv.port))
            _state.update { it.copy(step = TvStep.READY, tv = meeting.peer, code = null, problem = null, known = known.all().map { one -> one.peer }) }
            converse(meeting)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(LOG_TAG, "TV ${tv.peer.name} em ${tv.host}: ${e.message}")
            return false
        } finally {
            runCatching { socket.close() }
        }
    }

    /** A primeira vez: o número aparece nos dois lados e cada um precisa do seu sim. */
    private suspend fun pair(meeting: Meeting): Boolean = coroutineScope {
        val mine = CompletableDeferred<Boolean>().also { yes = it }
        greeting = meeting.wire
        _state.update { it.copy(step = TvStep.PAIRING, tv = meeting.peer, code = meeting.code) }
        meeting.wire.patience(PAIR_MS)
        meeting.wire.send(Note("pair"))
        val here = launch {
            val agreed = mine.await()
            runInterruptible(Dispatchers.IO) { meeting.wire.send(Note(if (agreed) "accept" else "refuse")) }
            if (agreed) _state.update { it.copy(code = null) } else meeting.wire.close()
        }
        // Um sinal de vida não é resposta: continua esperando o sim ou o não.
        val there = runCatching { runInterruptible { generateSequence { meeting.wire.receive().note().kind }.first { it != "ping" } } }.getOrNull()
        val agreed = there == "accept" && withTimeoutOrNull(PAIR_MS.toLong()) { mine.await() } == true
        if (agreed) here.join() else here.cancel()
        yes = null
        if (greeting === meeting.wire) greeting = null
        if (!agreed && isActive) _state.update { it.copy(step = TvStep.IDLE, tv = null, code = null, problem = if (there == "refuse") "A TV não autorizou este celular." else it.problem) }
        agreed
    }

    // ---------- a conversa ----------

    private suspend fun converse(meeting: Meeting) = coroutineScope {
        val box = Outbox(meeting.wire, onBehind = { encoder?.requestKey() }, onLost = { meeting.wire.close() })
        val current = Talk(meeting, box)
        talk = current
        meeting.wire.patience(PATIENCE_MS)
        val reports = launch { report(box) }
        val shapes = launch { camera.map { Triple(it.ready, it.viewAspect, it.isFront) to listOf(it.recording, it.settings.fps, it.settings.width, it.photoCapture, it.slow) }.combine(orientation) { shape, turn -> shape to turn }.distinctUntilChanged().collect { arrange() } }
        val guard = launch { protectRecording(box) }
        try {
            while (isActive) {
                val packet = runInterruptible { meeting.wire.receive() }
                if (packet.type == Parcel.NOTE) obey(packet.note(), box)
            }
        } catch (e: java.io.IOException) {
            Log.i(LOG_TAG, "a conversa com a TV acabou: ${e.message}")
        } finally {
            listOf(reports, shapes, guard).forEach { it.cancel() }
            // Outra conversa pode já ter começado: aí a tela é dela.
            val last = talk === current
            if (last) talk = null
            if (wanted?.box === box) wanted = null
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                arrange()
                stopSound()
                runInterruptible(Dispatchers.IO) { box.finish() }
            }
            _state.update { it.copy(watching = false, listening = false) }
            if (last) _state.update { it.copy(step = TvStep.IDLE, tv = null) }
        }
    }

    private suspend fun obey(note: Note, box: Outbox) {
        when (note.kind) {
            "ping" -> box.note(Note.of("pong", "t" to note["t"]))
            "play" -> {
                wanted = Wanted(note.flag("tall"), box)
                held = false
                arrange(again = true)
            }
            "stop" -> {
                wanted = null
                arrange()
            }
            "key" -> encoder?.requestKey()
            "sound" -> if (note.flag("on")) startSound(box) else stopSound()
            "mirror" -> {
                known.mirrored = note.flag("on")
                _state.update { it.copy(mirrored = known.mirrored) }
                arrange()
            }
            "record" -> orders.record()
            "look" -> orders.look(note["id"]?.takeIf { it.isNotEmpty() })
            "forget" -> talk?.meeting?.peer?.let { tv ->
                known.forget(tv.id)
                _state.update { it.copy(known = known.all().map { one -> one.peer }) }
                box.finish()
            }
        }
    }

    /** Conta à TV o que está acontecendo aqui, sempre que muda. */
    private suspend fun report(box: Outbox) = coroutineScope {
        launch {
            camera.map { s -> s.looks.map { it.id to it.name } }.distinctUntilChanged().collect { looks ->
                box.note(Note.of("looks", "n" to looks.size, *looks.flatMapIndexed { i, (id, name) -> listOf("i$i" to id, "n$i" to name) }.toTypedArray()))
            }
        }
        combine(camera, telemetry.map { it.elapsedMs / 1_000 }.distinctUntilChanged(), _state.map { it.mirrored }.distinctUntilChanged()) { s, seconds, mirrored -> describe(s, seconds, mirrored) }
            .distinctUntilChanged().collect { box.note(it) }
    }

    private fun describe(s: CameraState, seconds: Long, mirrored: Boolean): Note {
        val look = s.settings.lookId?.takeIf { s.mode.acceptsLook }
        return Note.of(
            "state",
            "ready" to (s.ready && !s.standby),
            "mode" to s.mode.label,
            "format" to if (s.photoCapture) "" else "${FormatRules.label(s.settings.width, s.settings.height)} ${if (s.slow) s.settings.slowFps else s.settings.fps}",
            "photo" to s.photoCapture,
            "rec" to s.recording,
            "paused" to s.paused,
            "s" to if (s.recording) seconds else 0,
            "busy" to (s.busy && !s.recording),
            "look" to look.orEmpty(),
            "looks" to s.mode.acceptsLook,
            "mic" to s.hasAudioPermission,
            "mirror" to mirrored,
        )
    }

    // ---------- imagem ----------

    /** O que a TV pediu. @param tall ela decodifica um vídeo mais alto do que 1080 linhas. */
    private class Wanted(val tall: Boolean, val box: Outbox)

    @Volatile private var wanted: Wanted? = null

    /** A TV ficou sem imagem para a gravação não perder quadros. */
    @Volatile private var held = false
    @Volatile private var encoder: MonitorEncoder? = null
    private var turn = -1
    private var mirror = false
    private val building = Mutex()

    /**
     * Deixa a saída para a TV como ela deve estar agora: desligada, no tamanho certo e em pé. Chamada sempre que algo que
     * importa muda; se nada mudou, não faz nada. @param again a TV acabou de pedir: ela precisa dos cabeçalhos e de um quadro
     * inteiro, mesmo que a imagem já estivesse saindo.
     */
    private suspend fun arrange(again: Boolean = false) = building.withLock {
        val s = camera.value
        val ask = wanted?.takeIf { !held }
        if (ask == null) {
            if (encoder != null) stopImage()
            return@withLock
        }
        // A câmera está trocando de modo: a TV fica com a última imagem, e isto roda de novo quando ela abrir.
        if (!s.ready) return@withLock
        val facing = engine.uprightTurn(orientation.value.let { if (it < 0) it + 360 else it })
        val upright = facing % 180 != 0
        val fps = if (s.photoCapture || s.slow || s.lapse) 0 else s.settings.fps
        val load = if (s.recording && !s.lapse) s.settings.width.toLong() * s.settings.height * s.settings.fps else 0L
        val plan = MonitorEncoder.fit { step -> MonitorPlan.of(s.viewAspect, upright, fps, ask.tall, load, step) }
        val flipped = known.mirrored
        val current = encoder
        if (current != null && current.plan == plan && !again) {
            if (turn != facing || mirror != flipped) engine.pipelineControls.setMonitorTransform(facing, flipped)
        } else {
            stopImage()
            val created = try {
                MonitorEncoder(plan, onSetup = { ask.box.setup(plan.width, plan.height, it) }, onFrame = { data, key -> ask.box.frame(data, key) }, onError = { problem ->
                    Log.w(LOG_TAG, "codificador da TV: $problem")
                    scope.launch(Dispatchers.Default) { fallSilent("O codificador deste celular parou de atender a TV.") }
                })
            } catch (e: Exception) {
                Log.w(LOG_TAG, "a TV ficou sem imagem", e)
                fallSilentLocked("Este celular não consegue mandar a imagem para a TV neste modo.")
                return@withLock
            }
            if (!engine.pipelineControls.setMonitor(created.surface, plan.width, plan.height, facing, flipped, plan.fps, created::accepts)) {
                created.release()
                fallSilentLocked("A GPU não aceitou mais uma saída de imagem.")
                return@withLock
            }
            encoder = created
        }
        turn = facing
        mirror = flipped
        radio.hold(true)
        _state.update { it.copy(watching = true) }
    }

    private fun stopImage() {
        runCatching { engine.pipelineControls.setMonitor(null) }
        encoder?.release()
        encoder = null
        radio.hold(false)
        _state.update { it.copy(watching = false) }
    }

    private suspend fun fallSilent(reason: String) = building.withLock { fallSilentLocked(reason) }

    private fun fallSilentLocked(reason: String) {
        val box = wanted?.box
        held = true
        stopImage()
        box?.note(Note.of("hold", "why" to reason))
    }

    /**
     * A gravação vem antes de tudo: se é a TV que faz faltar quadro no arquivo, a TV para (ver [RecordingGuard]). A
     * qualidade também se ajusta aqui: rede ruim, menos bits.
     */
    private suspend fun protectRecording(box: Outbox) {
        val guard = RecordingGuard()
        var calm = 0
        while (true) {
            delay(1_000)
            val s = camera.value
            val wantedFps = if (s.slow) s.settings.slowFps else s.settings.fps
            val order = guard.step(
                SystemClock.elapsedRealtime(), s.recording, telemetry.value.fpsIsLow,
                sensorLow = engine.sensorFps.let { it > 0 && it < wantedFps * FULL_RATE },
                direct = s.offer.route == RouteKind.DIRETO,
                sending = encoder != null,
            )
            when (order) {
                RecordingGuard.Order.HOLD -> fallSilent("O celular precisou de todo o fôlego para a gravação. A imagem volta quando ela terminar.")
                RecordingGuard.Order.RESUME -> {
                    held = false
                    arrange()
                }
                RecordingGuard.Order.NONE -> Unit
            }
            val image = encoder ?: continue
            if (box.takeCleaned() > 0) {
                calm = 0
                image.ease()
            } else if (++calm >= CALM_SECONDS) {
                calm = 0
                image.improve()
            }
        }
    }

    // ---------- som ----------

    /** O que o microfone capta, para quem está de fone na TV. O arquivo da gravação não muda em nada. */
    private suspend fun startSound(box: Outbox) {
        if (!camera.value.hasAudioPermission) {
            box.note(Note.of("mute", "why" to "O FG Cine não tem permissão para usar o microfone."))
            return
        }
        val started = runCatching {
            runInterruptible(Dispatchers.IO) {
                audio.attach(SOUND_KEY, engine.clockIsBootTime) { samples, count, _ ->
                    val bytes = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                    bytes.asShortBuffer().put(samples, 0, count)
                    box.sound(bytes.array())
                }
            }
        }.onFailure { Log.w(LOG_TAG, "som para a TV", it) }.isSuccess
        if (started) _state.update { it.copy(listening = true) } else box.note(Note.of("mute", "why" to "O microfone do celular não abriu."))
    }

    private suspend fun stopSound() {
        if (!audio.has(SOUND_KEY)) return
        runCatching { runInterruptible(Dispatchers.IO) { audio.detach(SOUND_KEY) } }
        _state.update { it.copy(listening = false) }
    }

    /** O ViewModel acabou. */
    fun release() {
        awake = false
        job?.cancel()
        searchJob?.cancel()
        finder.stop()
        wanted = null
        stopImage()
        runCatching { audio.detach(SOUND_KEY) }
        talk?.meeting?.wire?.close()
    }

    private companion object {
        const val LOG_TAG = "FGCineTV"
        const val SOUND_KEY = "tv"
        const val CONNECT_MS = 1_500
        const val PAIR_MS = 90_000

        /** A TV fala a cada dois segundos; o triplo disso em silêncio é conversa perdida. */
        const val PATIENCE_MS = 7_000
        const val FIND_MS = 10_000L
        const val CALL_AGAIN_MS = 4_000L
        const val MAX_REST_MS = 20_000L
        const val NO_NETWORK_MS = 5_000L
        const val FULL_RATE = 0.97

        /** Procurar na rede inteira gasta bateria. Depois de algumas voltas sem achar ninguém, só de vez em quando. */
        const val EAGER_ROUNDS = 3
        const val SEARCH_EVERY = 6
        const val CALM_SECONDS = 8
    }
}
