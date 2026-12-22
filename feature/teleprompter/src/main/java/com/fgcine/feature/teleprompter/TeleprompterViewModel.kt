package com.fgcine.feature.teleprompter

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.SpeechDownsampler
import com.fgcine.core.audio.VoiceActivity
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.PrompterEngine
import com.fgcine.feature.teleprompter.engine.PrompterStatus
import com.fgcine.feature.teleprompter.engine.ReadingStats
import com.fgcine.feature.teleprompter.engine.Script
import com.fgcine.feature.teleprompter.engine.ScriptParser
import com.fgcine.feature.teleprompter.engine.ScrollMode
import com.fgcine.feature.teleprompter.library.ScriptDoc
import com.fgcine.feature.teleprompter.library.ScriptImport
import com.fgcine.feature.teleprompter.library.ScriptStore
import com.fgcine.feature.teleprompter.library.ScriptVersion
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/** Onde o texto fica sobre a imagem. */
@Serializable
enum class PrompterPlace(val label: String) { LENTE("Na lente"), CENTRO("Centro"), ESQUERDA("Esquerda"), DIREITA("Direita") }

/** Aparência e comportamento do teleprompter (seções 17.1, 17.5 e 17.6). Guardados entre usos. */
@Serializable
data class PrompterPrefs(
    val mode: ScrollMode = ScrollMode.VOZ,
    val wordsPerMinute: Int = 130,
    val sensitivity: Int = 1,
    val textSize: Float = 30f,
    val lineSpacing: Float = 1.4f,
    val widthFraction: Float = 0.88f,
    val place: PrompterPlace = PrompterPlace.LENTE,
    /** O texto começa junto com a gravação e para com ela. */
    val withRecording: Boolean = true,
    val bandOpacity: Float = 0.62f,
    val yellowText: Boolean = false,
    val mirrorHorizontal: Boolean = false,
    val mirrorVertical: Boolean = false,
    val countdown: Boolean = true,
    val restrictVocabulary: Boolean = true,
    /** A altura da linha que está sendo lida, no quadro do texto. Bem no alto: em pé, é onde está a câmera frontal. */
    val lineAt: Float = 0.06f,
    val learnedWpm: Int = 0,
    val currentScriptId: String? = null,
)

enum class VoiceState { DESLIGADA, CARREGANDO, PRONTA, ERRO }

data class PrompterUiState(
    val scripts: List<ScriptDoc> = emptyList(),
    val current: ScriptDoc? = null,
    val script: Script? = null,
    val prefs: PrompterPrefs = PrompterPrefs(),
    val pointer: Int = 0,
    val status: PrompterStatus = PrompterStatus.PAUSADO,
    val running: Boolean = false,
    val countdown: Int = 0,
    val voice: VoiceState = VoiceState.DESLIGADA,
    val voiceError: String? = null,
    val heard: String = "",
    val stats: ReadingStats? = null,
    val lastEvent: AlignEvent? = null,
    val lastEventId: Int = 0,
    val message: String? = null,
    val settingsOpen: Boolean = false,
)

/**
 * O teleprompter: roteiro, rolagem, voz e biblioteca. A captura de som vem da câmera (uma só, seção
 * 17.4); quem monta o app liga as duas com [bind].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TeleprompterViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ScriptStore(app)
    private val speech = VoskSpeech(app)
    private val prefsFile = app.getSharedPreferences("teleprompter", 0)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val engineThread = Dispatchers.Default.limitedParallelism(1)

    private val _state = MutableStateFlow(PrompterUiState())
    val state: StateFlow<PrompterUiState> = _state.asStateFlow()

    // Posição do texto e nível do microfone mudam 30 vezes por segundo: ficam fora do estado da tela,
    // para só o texto e o medidor acompanharem, sem refazer a tela toda a cada quadro.
    private val _position = MutableStateFlow(0f)
    val position: StateFlow<Float> = _position.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private var engine: PrompterEngine? = null
    private var hub: AudioHub? = null
    private var clockIsBootTime: () -> Boolean = { true }
    private var onMarker: (String) -> Unit = {}
    private val downsampler = SpeechDownsampler()
    private val vad = VoiceActivity()
    private val speechBuffer = ShortArray(8_192)
    @Volatile private var listening = false
    private var overlayActive = false
    private var ticker: Job? = null
    private var countdownJob: Job? = null

    init {
        // O exemplo aparece uma vez na vida: quem o apagou não quer vê-lo de volta.
        if (!prefsFile.getBoolean(SEEDED_KEY, false)) {
            store.seedIfEmpty()
            prefsFile.edit { putBoolean(SEEDED_KEY, true) }
        }
        val prefs = runCatching { json.decodeFromString(PrompterPrefs.serializer(), prefsFile.getString(PREFS_KEY, null) ?: "{}") }.getOrDefault(PrompterPrefs())
        _state.update { it.copy(prefs = prefs) }
        refreshScripts()
        val first = prefs.currentScriptId?.let { store.get(it) } ?: _state.value.scripts.firstOrNull()
        first?.let { select(it) }
        speech.onWords = { words, final, soundMs -> onHeard(words, final, soundMs) }
    }

    /** Liga o teleprompter à câmera: a captura de som dela e os marcadores no clipe. */
    fun bind(audioHub: AudioHub, clockIsBootTime: () -> Boolean, onMarker: (String) -> Unit) {
        hub = audioHub
        this.clockIsBootTime = clockIsBootTime
        this.onMarker = onMarker
    }

    // ---------- Biblioteca

    fun refreshScripts() = _state.update { it.copy(scripts = store.list()) }

    fun select(doc: ScriptDoc) {
        viewModelScope.launch(engineThread) {
            val parsed = ScriptParser.parse(doc.text)
            val created = PrompterEngine(parsed).also {
                applyPrefs(it, _state.value.prefs)
                it.expectPace((_state.value.prefs.learnedWpm.takeIf { wpm -> wpm > 40 } ?: DEFAULT_WPM).toFloat())
            }
            engine = created
            _position.value = 0f
            _state.update { it.copy(current = doc, script = parsed, pointer = 0, running = false, status = PrompterStatus.PAUSADO, stats = null) }
            updatePrefs { it.copy(currentScriptId = doc.id) }
            if (listening) restartRecognizer()
        }
    }

    fun selectById(id: String) {
        store.get(id)?.let { select(it) }
    }

    fun create(title: String, text: String, folder: String = ""): ScriptDoc {
        val doc = store.create(title, text, folder)
        refreshScripts()
        return doc
    }

    fun save(doc: ScriptDoc): ScriptDoc {
        val saved = store.save(doc)
        refreshScripts()
        if (_state.value.current?.id == saved.id) select(saved)
        return saved
    }

    fun delete(id: String) {
        store.delete(id)
        refreshScripts()
        if (_state.value.current?.id == id) {
            engine = null
            _state.update { it.copy(current = null, script = null) }
            _state.value.scripts.firstOrNull()?.let { select(it) }
        }
    }

    fun toggleFavorite(doc: ScriptDoc) {
        store.save(doc.copy(favorite = !doc.favorite))
        refreshScripts()
    }

    fun restore(doc: ScriptDoc, version: ScriptVersion) {
        save(doc.copy(text = version.text))
        show("Versão de ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(version.savedAt))} recuperada.")
    }

    /** Importa um arquivo e já deixa o roteiro escolhido. @return o roteiro, ou nulo se não deu. */
    fun import(uri: Uri, onDone: (ScriptDoc?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { ScriptImport.read(getApplication(), uri) }
            val doc = result.getOrNull()?.let { create(it.title, it.text) }
            result.exceptionOrNull()?.let { show(it.message ?: "Não foi possível importar.") }
            doc?.let { select(it) }
            viewModelScope.launch { onDone(doc) }
        }
    }

    /** Um roteiro a partir de texto colado ou compartilhado por outro app. */
    fun createFromText(text: String, title: String? = null): ScriptDoc? {
        val clean = text.trim()
        if (clean.isEmpty()) {
            show("Não há texto para criar o roteiro.")
            return null
        }
        val name = title ?: clean.lineSequence().first().take(48).trimStart('#', ' ')
        return create(name, clean).also { select(it) }
    }

    /** Duração estimada pelo ritmo aprendido da pessoa (seção 17.10). */
    fun estimateMinutes(doc: ScriptDoc): Double {
        val wpm = _state.value.prefs.learnedWpm.takeIf { it > 40 } ?: DEFAULT_WPM
        return doc.wordCount / wpm.toDouble()
    }

    // ---------- Ajustes

    fun updatePrefs(transform: (PrompterPrefs) -> PrompterPrefs) {
        val before = _state.value.prefs
        val next = transform(before)
        _state.update { it.copy(prefs = next) }
        runCatching { prefsFile.edit { putString(PREFS_KEY, json.encodeToString(PrompterPrefs.serializer(), next)) } }
        viewModelScope.launch(engineThread) {
            engine?.let { applyPrefs(it, next) }
            if (before.mode != next.mode) syncListening()
            if (before.restrictVocabulary != next.restrictVocabulary && listening) restartRecognizer()
        }
        // O reconhecimento só é carregado quando um modo de voz é usado, e isso pode acontecer com o texto já na tela.
        if (overlayActive && next.mode.listens && !before.mode.listens) prepareVoice()
    }

    private fun applyPrefs(engine: PrompterEngine, prefs: PrompterPrefs) {
        engine.mode = prefs.mode
        engine.wordsPerMinute = prefs.wordsPerMinute.toFloat()
        engine.setSensitivity(prefs.sensitivity)
        vad.sensitivity = when (prefs.sensitivity) {
            0 -> 12f
            2 -> 7f
            else -> 9f
        }
    }

    // ---------- Leitura

    /** A tela do teleprompter apareceu ou sumiu (modo Prompter da câmera). */
    fun setOverlayActive(active: Boolean) {
        if (active == overlayActive) return
        overlayActive = active
        if (active) {
            startTicker()
            if (_state.value.prefs.mode.listens) prepareVoice()
        } else {
            pause()
            ticker?.cancel()
        }
    }

    private fun prepareVoice() {
        if (speech.ready || _state.value.voice == VoiceState.CARREGANDO) return
        _state.update { it.copy(voice = VoiceState.CARREGANDO, voiceError = null) }
        viewModelScope.launch {
            val error = speech.prepare()
            _state.update { it.copy(voice = if (error == null) VoiceState.PRONTA else VoiceState.ERRO, voiceError = error) }
            if (error == null) viewModelScope.launch(engineThread) { syncListening() }
        }
    }

    fun toggleRunning() {
        if (_state.value.running || countdownJob?.isActive == true) {
            pause()
            return
        }
        if (engine == null) {
            show("Escolha um roteiro primeiro.")
            return
        }
        countdownJob = viewModelScope.launch {
            if (_state.value.prefs.countdown) {
                for (n in 3 downTo 1) {
                    _state.update { it.copy(countdown = n) }
                    delay(800)
                }
                _state.update { it.copy(countdown = 0) }
            }
            viewModelScope.launch(engineThread) {
                val e = engine ?: return@launch
                if (e.pointer >= e.script.size) e.jumpTo(0)
                e.start(System.currentTimeMillis())
                _state.update { it.copy(running = true, status = e.status, stats = null) }
                syncListening()
            }
        }
    }

    fun pause() {
        countdownJob?.cancel()
        _state.update { it.copy(countdown = 0) }
        viewModelScope.launch(engineThread) {
            engine?.pause()
            _state.update { it.copy(running = false, status = PrompterStatus.PAUSADO) }
            syncListening()
        }
    }

    /** A câmera começou ou parou de gravar: com a opção ligada, o texto acompanha. */
    fun onRecording(recording: Boolean) {
        val now = _state.value
        if (!overlayActive || !now.prefs.withRecording || now.script == null) return
        val going = now.running || countdownJob?.isActive == true
        if (recording != going) toggleRunning()
    }

    /** Liga a escuta só quando faz sentido: teleprompter na tela, rodando, num modo de voz e com o modelo pronto. */
    private fun syncListening() {
        val want = overlayActive && _state.value.running && _state.value.prefs.mode.listens && speech.ready
        if (want && !listening) {
            val audio = hub ?: return
            if (ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                show("Sem permissão de microfone: o modo Voz não funciona. Use Velocidade ou Manual.")
                return
            }
            try {
                audio.attach(HUB_KEY, clockIsBootTime()) { samples, count, _ -> onPcm(samples, count) }
                listening = true
                restartRecognizer()
            } catch (t: Throwable) {
                show("O microfone não abriu: ${t.message}. Se outro app estiver gravando, use Velocidade ou Manual.")
            }
        } else if (!want && listening) {
            listening = false
            speech.stop()
            runCatching { hub?.detach(HUB_KEY) }
        }
    }

    private fun restartRecognizer() {
        val script = _state.value.script ?: return
        speech.start(if (_state.value.prefs.restrictVocabulary) script.vocabulary else null)
    }

    /** Na thread de áudio: converte para 16 kHz, mede a voz e entrega ao reconhecedor. */
    private fun onPcm(samples: ShortArray, count: Int) {
        val n = downsampler.process(samples, count, speechBuffer)
        vad.feed(speechBuffer, n)
        speech.accept(speechBuffer, n)
    }

    private fun onHeard(words: List<String>, final: Boolean, soundMs: Long) {
        viewModelScope.launch(engineThread) {
            val e = engine ?: return@launch
            val result = e.hear(words, final, System.currentTimeMillis(), soundMs) ?: return@launch
            val event = result.event
            if (event == AlignEvent.RETAKE) onMarker("retomada")
            if (event == AlignEvent.SKIP) onMarker("salto no roteiro")
            _position.value = e.position
            _state.update {
                it.copy(
                    heard = words.takeLast(6).joinToString(" "),
                    pointer = e.pointer,
                    status = e.status,
                    lastEvent = event ?: it.lastEvent,
                    lastEventId = if (event != null) it.lastEventId + 1 else it.lastEventId,
                )
            }
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch(engineThread) {
            while (isActive) {
                val e = engine
                if (e != null) {
                    val wasRunning = e.running
                    e.tick(System.currentTimeMillis(), vad.speaking, vad.silenceMs, vad.voiced)
                    val finished = wasRunning && e.pointer >= e.script.size && e.script.size > 0
                    _position.value = e.position
                    _level.value = if (listening) levelFromDb(vad.levelDb) else 0f
                    _state.update { it.copy(pointer = e.pointer, status = e.status) }
                    if (finished) finishReading(e)
                }
                delay(TICK_MS)
            }
        }
    }

    private fun finishReading(e: PrompterEngine) {
        e.pause()
        val stats = e.stats()
        e.forgetStats()
        if (stats.wordsRead >= LEARN_MIN_WORDS && stats.wordsPerMinute in 60..260) {
            val old = _state.value.prefs.learnedWpm
            val learned = if (old <= 0) stats.wordsPerMinute else (old * 0.7 + stats.wordsPerMinute * 0.3).roundToInt()
            updatePrefs { it.copy(learnedWpm = learned) }
        }
        _state.update { it.copy(running = false, status = PrompterStatus.FIM, stats = stats) }
        syncListening()
    }

    /** Encerra a leitura e mostra o resumo (modo ensaio). */
    fun showStats() {
        viewModelScope.launch(engineThread) { engine?.let { finishReading(it) } }
    }

    fun dismissStats() = _state.update { it.copy(stats = null) }

    private fun levelFromDb(db: Float): Float = ((db + 60f) / 60f).coerceIn(0f, 1f)

    // ---------- Navegação no texto

    private fun move(action: PrompterEngine.() -> Unit) {
        viewModelScope.launch(engineThread) {
            val e = engine ?: return@launch
            e.action()
            _position.value = e.position
            _state.update { it.copy(pointer = e.pointer) }
        }
    }

    fun jumpTo(word: Int) = move { jumpTo(word) }
    fun nextSentence() = move { nextSentence() }
    fun previousSentence() = move { previousSentence() }
    fun nextParagraph() = move { nextParagraph() }
    fun previousParagraph() = move { previousParagraph() }
    fun restartBlock() = move { restartBlock() }
    fun goToSection(index: Int) = move { goToSection(index) }

    /** Botões de volume e controles Bluetooth: no Manual andam por frase; nos outros modos, também. */
    fun remoteStep(forward: Boolean) = if (forward) nextSentence() else previousSentence()

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun setSettingsOpen(open: Boolean) = _state.update { it.copy(settingsOpen = open) }

    private fun show(message: String) = _state.update { it.copy(message = message) }

    override fun onCleared() {
        listening = false
        runCatching { hub?.detach(HUB_KEY) }
        speech.release()
    }

    private companion object {
        const val PREFS_KEY = "prefs"
        const val SEEDED_KEY = "exemplo_criado"
        const val HUB_KEY = "teleprompter"
        const val TICK_MS = 33L
        const val DEFAULT_WPM = 130
        const val LEARN_MIN_WORDS = 120
    }
}
