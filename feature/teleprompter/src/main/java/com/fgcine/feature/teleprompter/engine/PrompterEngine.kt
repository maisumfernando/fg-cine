package com.fgcine.feature.teleprompter.engine

/** Os modos de rolagem da seção 17.1. */
enum class ScrollMode(val label: String) {
    VOZ("Voz"),
    VOZ_RITMO("Voz e ritmo"),
    VELOCIDADE("Velocidade"),
    MANUAL("Manual"),
    ;

    val listens: Boolean get() = this == VOZ || this == VOZ_RITMO
}

enum class PrompterStatus(val label: String) {
    PAUSADO("Pausado"),
    OUVINDO("Ouvindo"),
    SEGUINDO("Seguindo a voz"),
    FORA("Fora do roteiro"),
    PERDIDO("Procurando no roteiro"),
    ROLANDO("Rolando"),
    MANUAL("Manual"),
    FIM("Fim do roteiro"),
}

data class PrompterEvent(val atMs: Long, val kind: AlignEvent, val word: Int)

/** O resumo de uma leitura (seção 17.10, modo ensaio). */
data class ReadingStats(
    val durationMs: Long,
    val speakingMs: Long,
    val wordsRead: Int,
    val wordsPerMinute: Int,
    val longPauses: Int,
    val retakes: Int,
    val offScript: Int,
    /** Frases onde a leitura demorou mais do que o ritmo dela pediria: onde a pessoa travou. */
    val stuckSentences: List<String>,
)

/**
 * O teleprompter sem tela: guarda a posição (em palavras, com fração para a rolagem suave), aplica o modo
 * de rolagem e fala com o motor de alinhamento. A tela só desenha o que está aqui.
 */
class PrompterEngine(val script: Script) {
    private val aligner = Aligner(script)

    var mode = ScrollMode.VOZ
    var wordsPerMinute = 130f

    var running = false
        private set

    /** Posição em palavras: a parte inteira é a próxima palavra a ler. */
    var position = 0f
        private set

    var status = PrompterStatus.PAUSADO
        private set

    val events = ArrayList<PrompterEvent>()

    val pointer: Int get() = position.toInt().coerceIn(0, script.size)

    private var lastTickMs = -1L

    /** Quanto o texto já correu nesta leitura: o tempo parado não conta. */
    private var runningMs = 0L
    private var speakingMs = 0L
    private var wordsRead = 0f
    private var pauseStartMs = -1L
    private var longPauses = 0
    private val dwellMs = HashMap<Int, Long>()

    fun setSensitivity(level: Int) {
        aligner.config = aligner.config.copy(minContent = when (level) {
            0 -> 3
            2 -> 1
            else -> 2
        })
    }

    fun start(nowMs: Long) {
        running = true
        lastTickMs = nowMs
        status = when {
            mode.listens -> PrompterStatus.OUVINDO
            mode == ScrollMode.MANUAL -> PrompterStatus.MANUAL
            else -> PrompterStatus.ROLANDO
        }
    }

    fun pause() {
        running = false
        status = PrompterStatus.PAUSADO
    }

    /** O que o reconhecedor ouviu. Só conta nos modos de voz e com o teleprompter seguindo. */
    fun hear(words: List<String>, final: Boolean, nowMs: Long): AlignState? {
        if (!running || !mode.listens) return null
        val state = aligner.hear(words, final)
        val target = state.pointer.toFloat()
        val before = position
        position = when {
            state.event == AlignEvent.RETAKE || state.event == AlignEvent.RELOCATED || state.event == AlignEvent.SKIP -> target
            // No modo com ritmo, a rolagem pode ter andado um pouco à frente na pausa: a voz não puxa para trás.
            mode == ScrollMode.VOZ_RITMO -> maxOf(position, target)
            else -> target
        }
        // Um salto no texto não é leitura.
        if (state.event != AlignEvent.SKIP && state.event != AlignEvent.RELOCATED) wordsRead += (position - before).coerceAtLeast(0f)
        state.event?.let { events += PrompterEvent(nowMs, it, state.pointer) }
        status = when (state.status) {
            AlignStatus.TRACKING -> if (pointer >= script.size) PrompterStatus.FIM else PrompterStatus.SEGUINDO
            AlignStatus.OFF_SCRIPT -> PrompterStatus.FORA
            AlignStatus.LOST -> PrompterStatus.PERDIDO
        }
        return state
    }

    /**
     * O relógio do teleprompter.
     * @param speaking se a pessoa está falando agora (detector de voz).
     * @param silenceMs há quanto tempo está em silêncio.
     */
    fun tick(nowMs: Long, speaking: Boolean, silenceMs: Int) {
        val dt = if (lastTickMs < 0) 0L else (nowMs - lastTickMs).coerceIn(0, MAX_TICK_MS)
        lastTickMs = nowMs
        if (!running) return
        runningMs += dt
        if (speaking) speakingMs += dt
        val before = position
        when (mode) {
            ScrollMode.VELOCIDADE -> position += wordsPerMinute / 60_000f * dt
            ScrollMode.VOZ_RITMO -> {
                // Não para de todo nas pausas curtas de respiração, mas não passa mais de 3 palavras do que foi lido.
                val ceiling = (aligner.pointer + RHYTHM_AHEAD).toFloat()
                if (!speaking && silenceMs in 1..RHYTHM_PAUSE_MS && position < ceiling) {
                    position = minOf(ceiling, position + wordsPerMinute * RHYTHM_SHARE / 60_000f * dt)
                }
            }
            else -> Unit
        }
        position = position.coerceIn(0f, script.size.toFloat())
        wordsRead += (position - before).coerceAtLeast(0f)
        if (mode.listens) {
            if (!speaking && silenceMs >= LONG_PAUSE_MS) {
                if (pauseStartMs < 0) {
                    pauseStartMs = nowMs
                    longPauses++
                }
            } else if (speaking) {
                pauseStartMs = -1
            }
            if (status == PrompterStatus.SEGUINDO && !speaking && silenceMs > 600) status = PrompterStatus.OUVINDO
        }
        if (pointer >= script.size && script.size > 0) status = PrompterStatus.FIM
        if (pointer < script.size) {
            val sentence = script.words[pointer].sentence
            dwellMs[sentence] = (dwellMs[sentence] ?: 0L) + dt
        }
    }

    fun jumpTo(word: Int) {
        val target = word.coerceIn(0, script.size)
        // No Manual é assim que se lê; nos outros modos, é só uma mudança de lugar.
        if (running && mode == ScrollMode.MANUAL) wordsRead += (target - position).coerceAtLeast(0f)
        position = target.toFloat()
        aligner.moveTo(target)
    }

    fun nextSentence() = jumpTo(script.nextStart(script.sentenceStarts, pointer))
    fun previousSentence() = jumpTo(script.previousStart(script.sentenceStarts, pointer))
    fun nextParagraph() = jumpTo(script.nextStart(script.paragraphStarts, pointer))
    fun previousParagraph() = jumpTo(script.previousStart(script.paragraphStarts, pointer))
    fun restartBlock() = jumpTo(script.blockStarts.lastOrNull { it <= pointer } ?: 0)
    fun goToSection(index: Int) = script.sections.getOrNull(index)?.let { jumpTo(it.firstWord) }

    /** Manual: anda uma frase (positivo) ou volta (negativo). */
    fun step(sentences: Int) = if (sentences >= 0) repeat(sentences) { nextSentence() } else repeat(-sentences) { previousSentence() }

    /** A próxima leitura começa a contar do zero. */
    fun forgetStats() {
        runningMs = 0
        speakingMs = 0
        wordsRead = 0f
        longPauses = 0
        pauseStartMs = -1
        dwellMs.clear()
        events.clear()
    }

    fun stats(): ReadingStats {
        val duration = runningMs
        val read = wordsRead.toInt()
        val minutes = (if (speakingMs > 0) speakingMs else duration) / 60_000.0
        val wpm = if (minutes > 0.05) (read / minutes).toInt() else 0
        // Frase "travada": ficou na tela bem mais do que o ritmo médio pediria.
        val perWordMs = if (read > 0) duration.toDouble() / read else 0.0
        val wordsPerSentence = script.words.groupingBy { it.sentence }.eachCount()
        val stuck = dwellMs.entries
            .filter { (sentence, ms) -> perWordMs > 0 && ms > perWordMs * (wordsPerSentence[sentence] ?: 1) * 2.2 && ms > 4_000 }
            .sortedByDescending { it.value }
            .take(3)
            .map { (sentence, _) -> script.words.filter { it.sentence == sentence }.take(8).joinToString(" ") { it.spoken } + "…" }
        return ReadingStats(
            durationMs = duration,
            speakingMs = speakingMs,
            wordsRead = read,
            wordsPerMinute = wpm,
            longPauses = longPauses,
            retakes = events.count { it.kind == AlignEvent.RETAKE },
            offScript = events.count { it.kind == AlignEvent.OFF_SCRIPT },
            stuckSentences = stuck,
        )
    }

    private companion object {
        const val MAX_TICK_MS = 250L
        const val RHYTHM_PAUSE_MS = 1_500
        const val RHYTHM_AHEAD = 3
        const val RHYTHM_SHARE = 0.35f
        const val LONG_PAUSE_MS = 2_000
    }
}
