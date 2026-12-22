package com.fgcine.app.voice

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.SpeechDownsampler
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import com.fgcine.feature.video.VoiceCommand
import com.fgcine.feature.video.VoiceCommands
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.Executors

/**
 * Os comandos de voz da câmera: ouve pela mesma captura de som da gravação e do teleprompter, no
 * próprio celular (sem internet), e procura só as frases dos comandos. Fica desligado até a pessoa ligar.
 */
class VoiceControlViewModel(app: Application) : AndroidViewModel(app) {
    enum class Status { DESLIGADO, CARREGANDO, OUVINDO, ERRO }

    private val _status = MutableStateFlow(Status.DESLIGADO)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val speech = VoskSpeech(app)
    private val downsampler = SpeechDownsampler()
    private val buffer = ShortArray(BUFFER_SAMPLES)
    private var hub: AudioHub? = null
    private var clockIsBootTime: () -> Boolean = { true }
    private var onCommand: (VoiceCommand) -> Unit = {}
    @Volatile private var wanted = false
    @Volatile private var attached = false

    // Abrir o microfone, montar o reconhecedor e pará-lo são lentos (parar espera até 1,5 s): tudo isso
    // roda nesta thread própria, nunca na da tela. A tela só marca o que quer e muda o estado na hora.
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "fg-voz") }
    private val worker = executor.asCoroutineDispatcher()
    private val turn = Mutex()
    private var lastCommand: VoiceCommand? = null
    private var lastAtMs = 0L

    init {
        // Só a frase fechada (depois de uma pausa) vale: a parcial pode ser o começo de outra coisa.
        speech.onWords = { words, final, _ ->
            if (final) VoiceCommands.match(words)?.let { command -> viewModelScope.launch(Dispatchers.Main) { deliver(command) } }
        }
    }

    fun bind(audioHub: AudioHub, clockIsBootTime: () -> Boolean, onCommand: (VoiceCommand) -> Unit) {
        hub = audioHub
        this.clockIsBootTime = clockIsBootTime
        this.onCommand = onCommand
    }

    /** Liga a escuta (câmera na tela e opção ligada) ou desliga (qualquer outra situação). */
    fun setListening(on: Boolean) {
        if (on && ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wanted = false
            fail("Sem permissão de microfone: os comandos de voz não funcionam.")
            return
        }
        if (on == wanted && (on == attached || _status.value == Status.CARREGANDO)) return
        wanted = on
        if (on) {
            _error.value = null
            if (!attached) _status.value = Status.CARREGANDO
        } else if (_status.value != Status.ERRO) {
            _status.value = Status.DESLIGADO
        }
        viewModelScope.launch(worker) { turn.withLock { settle() } }
    }

    /** Leva a escuta ao que foi pedido por último. Roda na thread da voz, um pedido de cada vez. */
    private suspend fun settle() {
        if (wanted && !attached) {
            val problem = speech.prepare()
            if (problem != null) {
                if (wanted) fail(problem)
                return
            }
            if (!wanted) return
            val audio = hub
            if (audio == null) {
                fail("O microfone ainda não está pronto.")
                return
            }
            try {
                audio.attach(HUB_KEY, clockIsBootTime()) { samples, count, _ ->
                    val n = downsampler.process(samples, count, buffer)
                    speech.accept(buffer, n)
                }
                attached = true
                speech.start(VoiceCommands.grammar)
                if (wanted) _status.value = Status.OUVINDO
            } catch (t: Throwable) {
                detachNow()
                fail("O microfone não abriu para os comandos de voz: ${t.message}")
            }
        }
        if (!wanted && attached) detachNow()
    }

    private fun detachNow() {
        attached = false
        runCatching { speech.stop() }
        runCatching { hub?.detach(HUB_KEY) }
    }

    private fun fail(message: String) {
        _error.value = message
        _status.value = Status.ERRO
    }

    /** O mesmo comando repetido em menos de 2 s é eco da mesma fala: vale uma vez só. */
    private fun deliver(command: VoiceCommand) {
        if (!attached) return
        val now = SystemClock.elapsedRealtime()
        if (command == lastCommand && now - lastAtMs < REPEAT_MS) return
        lastCommand = command
        lastAtMs = now
        onCommand(command)
    }

    override fun onCleared() {
        wanted = false
        executor.execute {
            detachNow()
            speech.release()
        }
        executor.shutdown()
    }

    private companion object {
        const val HUB_KEY = "comandos"
        const val BUFFER_SAMPLES = 8_192
        const val REPEAT_MS = 2_000L
    }
}
