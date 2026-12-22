package com.fgcine.feature.teleprompter.engine

import kotlin.math.abs

enum class AlignStatus { TRACKING, OFF_SCRIPT, LOST }

enum class AlignEvent { RETAKE, SKIP, RELOCATED, OFF_SCRIPT, BACK_ON_SCRIPT }

/**
 * @param pointer a próxima palavra a ser lida; a última lida é `pointer - 1`.
 * @param from de onde o ponteiro saiu, quando houve um evento.
 */
data class AlignState(val pointer: Int, val status: AlignStatus, val event: AlignEvent? = null, val from: Int = -1)

/**
 * @param minContent quantas palavras de conteúdo precisam bater para avançar: é a sensibilidade da voz.
 */
data class AlignerConfig(
    val tailMax: Int = 8,
    val back: Int = 15,
    val ahead: Int = 60,
    val offScriptWords: Int = 4,
    val lostWords: Int = 12,
    val minContent: Int = 2,
)

/**
 * O motor de alinhamento da seção 17.3. Recebe o que o reconhecedor ouviu e decide em que palavra do
 * roteiro a pessoa está. Só avança com confiança, volta quando um trecho é repetido, para quando ela
 * improvisa e, se se perder de vez, procura no roteiro inteiro com exigência maior.
 */
class Aligner(private val script: Script, var config: AlignerConfig = AlignerConfig()) {
    /**
     * Um caminho do alinhamento. [fresh] e [freshContent] contam os acertos fortes em palavras do roteiro
     * ainda não lidas: é o que prova um avanço, já que acertos antigos não dizem nada sobre o que vem agora.
     */
    private class Cell(
        val score: Double,
        val strong: Int,
        val content: Int,
        val lastHeard: Int,
        val lastScript: Int,
        val lastSim: Double = 0.0,
        val fresh: Int = 0,
        val freshContent: Int = 0,
        val runStart: Int = -1,
        val recent: Int = 0,
        val recentContent: Int = 0,
        val reread: Int = 0,
        val rereadContent: Int = 0,
    ) {
        fun shifted(newScore: Double) =
            Cell(newScore, strong, content, lastHeard, lastScript, lastSim, fresh, freshContent, runStart, recent, recentContent, reread, rereadContent)
    }

    private data class Candidate(
        val end: Int,
        val score: Double,
        val strong: Int,
        val content: Int,
        val lastHeard: Int,
        val lastSim: Double,
        val fresh: Int,
        val freshContent: Int,
        val runStart: Int,
        val recent: Int,
        val recentContent: Int,
        val reread: Int,
        val rereadContent: Int,
        val margin: Double,
    )

    var pointer = 0
        private set
    var status = AlignStatus.TRACKING
        private set

    /** Por que o ponteiro mudou da última vez: ajuda a entender um relatório de tomada. */
    var lastReason = ""
        private set

    /** O melhor trecho encontrado na última vez, aceito ou não. */
    var lastCandidate = ""
        private set

    private val history = ArrayList<String>()
    private var utterance: List<String> = emptyList()

    /**
     * Para cada palavra ouvida (histórico + fala atual), onde estava o ponteiro quando ela apareceu pela
     * primeira vez. Releitura é só a palavra que bate num trecho que já tinha sido lido *quando ela foi dita*:
     * o reconhecedor reenvia e corrige palavras antigas, e isso não é a pessoa voltando no texto.
     */
    private val firstPointer = ArrayList<Int>()
    private var lastUtterance: List<String> = emptyList()
    private var ignoredPrefix = 0
    private var seen = 0
    private var streak = 0
    private var lastTail: List<String> = emptyList()

    /** Quantas palavras já tinham sido ouvidas quando a pessoa parou para respirar pela última vez. */
    private var breathAt = Int.MAX_VALUE

    /** O começo de um recomeço: a pessoa se calou por um instante. O que vier agora pode ser a frase de novo, do início. */
    fun breath() { breathAt = history.size + utterance.size }

    /** Até onde o que foi ouvido já serviu para confirmar a posição. O resto é recente. */
    private var confirmedUpTo = 0

    /**
     * @param words o que o reconhecedor ouviu na fala atual, até agora (parcial) ou de vez (final).
     */
    fun hear(words: List<String>, final: Boolean): AlignState {
        val keys = words.map { if (it.startsWith("[")) UNKNOWN else PtPhonetic.key(it) }.filter { it.isNotEmpty() }
        utterance = if (ignoredPrefix > 0) keys.drop(ignoredPrefix) else keys
        trackFirstPointers()
        val all = history + utterance
        val fresh = (all.size - seen).coerceAtLeast(0)
        seen = maxOf(seen, all.size)
        // O reconhecedor corrige palavras sem acrescentar nenhuma ("paciênc" vira "paciência"): também conta.
        val tail = all.takeLast(config.tailMax)
        val state = if (fresh == 0 && tail == lastTail) {
            AlignState(pointer, status)
        } else {
            lastTail = tail
            val recentFrom = (confirmedUpTo - (all.size - tail.size)).coerceIn(0, tail.size)
            decide(tail, firstPointer.subList(all.size - tail.size, all.size).toList(), fresh, recentFrom, all.size)
        }
        if (final) {
            history += utterance
            var dropped = 0
            while (history.size > HISTORY_MAX) {
                history.removeAt(0)
                firstPointer.removeAt(0)
                dropped++
            }
            confirmedUpTo = (confirmedUpTo - dropped).coerceAtLeast(0)
            if (breathAt != Int.MAX_VALUE) breathAt = (breathAt - dropped).coerceAtLeast(0)
            seen = history.size
            utterance = emptyList()
            lastUtterance = emptyList()
            ignoredPrefix = 0
        }
        return state
    }

    /**
     * Atualiza [firstPointer] para a fala atual. Palavras acrescentadas no fim ganham o ponteiro de agora.
     * Se o reconhecedor reescreveu o meio da fala, as palavras dali em diante ficam com o ponteiro de quando
     * a primeira delas foi ouvida: corrigir não é reler.
     */
    private fun trackFirstPointers() {
        val base = history.size
        var common = 0
        while (common < lastUtterance.size && common < utterance.size && lastUtterance[common] == utterance[common]) common++
        val revised = common < lastUtterance.size
        val fill = if (revised) minOf(firstPointer.getOrNull(base + common) ?: pointer, pointer) else pointer
        while (firstPointer.size > base + common) firstPointer.removeAt(firstPointer.size - 1)
        while (firstPointer.size < base + utterance.size) firstPointer += fill
        lastUtterance = utterance
    }

    /** Pulo pedido pela pessoa (toque, botão, controle): o que foi ouvido antes deixa de contar. */
    fun moveTo(word: Int, currentUtteranceSize: Int = utterance.size + ignoredPrefix) {
        pointer = word.coerceIn(0, script.size)
        history.clear()
        firstPointer.clear()
        lastUtterance = emptyList()
        ignoredPrefix = currentUtteranceSize
        utterance = emptyList()
        seen = 0
        streak = 0
        confirmedUpTo = 0
        breathAt = Int.MAX_VALUE
        status = AlignStatus.TRACKING
    }

    private fun decide(tail: List<String>, tailFirst: List<Int>, fresh: Int, recentFrom: Int, heardSize: Int): AlignState {
        // A janela sempre alcança o começo da frase de agora e o da anterior: é para lá que se volta depois de um erro.
        val top = script.sentenceStarts.lastOrNull { it < pointer } ?: 0
        val before = script.sentenceStarts.lastOrNull { it < top } ?: 0
        val lo = minOf(pointer - config.back, maxOf(before, pointer - BACK_MAX)).coerceAtLeast(0)
        val hi = (pointer + config.ahead).coerceAtMost(script.size)
        startedOver(tail, tailFirst, lo, hi, heardSize)?.let { end ->
            val from = pointer
            pointer = end + 1
            confirmedUpTo = heardSize
            breathAt = Int.MAX_VALUE
            streak = 0
            status = AlignStatus.TRACKING
            return AlignState(pointer, status, AlignEvent.RETAKE, from)
        }
        val local = align(tail, tailFirst, lo, hi, expectedEnd = pointer - 1 + fresh, unread = pointer, recentFrom = recentFrom)
        lastCandidate = local?.let {
            "fim ${it.end}, início ${it.runStart}, fortes ${it.strong}/${it.content}, novos ${it.fresh}/${it.freshContent}, " +
                "recentes ${it.recent}/${it.recentContent} desde $recentFrom, relidos ${it.reread}/${it.rereadContent}, margem ${"%.2f".format(java.util.Locale.ROOT, it.margin)}"
        } ?: "nenhum"
        if (local != null) {
            val from = pointer
            val accepted = acceptLocal(local, atTip = local.lastHeard == tail.size - 1)
            if (accepted != null) {
                // Só um movimento de verdade gasta o que foi ouvido; confirmar o lugar não gasta.
                if (pointer != from) confirmedUpTo = heardSize
                return accepted
            }
        }
        if (local == null || local.lastHeard < tail.size - 1) streak += fresh
        if (streak >= config.lostWords) {
            val global = align(tail, tailFirst, 0, script.size, expectedEnd = -1, unread = 0, recentFrom = recentFrom)
            if (global != null && global.content >= GLOBAL_CONTENT && global.margin >= GLOBAL_MARGIN) {
                val from = pointer
                pointer = global.end + 1
                confirmedUpTo = heardSize
                streak = 0
                status = AlignStatus.TRACKING
                return AlignState(pointer, status, AlignEvent.RELOCATED, from)
            }
            status = AlignStatus.LOST
            return AlignState(pointer, status)
        }
        if (streak >= config.offScriptWords && status == AlignStatus.TRACKING) {
            status = AlignStatus.OFF_SCRIPT
            return AlignState(pointer, status, AlignEvent.OFF_SCRIPT)
        }
        return AlignState(pointer, status)
    }

    /**
     * Quem erra costuma parar e voltar ao começo da frase. Olhando só para o que foi dito depois da parada, sem o peso do que
     * veio antes, duas palavras seguidas já mostram isso.
     * @return a última palavra relida, ou nulo se não é um recomeço.
     */
    private fun startedOver(tail: List<String>, tailFirst: List<Int>, lo: Int, hi: Int, heardSize: Int): Int? {
        val since = heardSize - breathAt
        if (since !in 2..RESTART_WORDS + LATE_WORDS) return null
        // As últimas palavras de antes da parada chegam do reconhecedor um pouco depois dela: podem estar no meio destas.
        for (count in minOf(since, RESTART_WORDS, tail.size) downTo maxOf(2, since - LATE_WORDS)) {
            val c = align(tail.takeLast(count), tailFirst.takeLast(count), lo, hi, expectedEnd = -1, unread = pointer, recentFrom = 0) ?: continue
            val top = script.sentenceStarts.lastOrNull { it <= c.runStart } ?: 0
            val clear = c.reread == count && c.content >= 1 && c.lastHeard == count - 1 && c.lastSim >= STRONG && c.margin >= LOOSE_MARGIN
            if (clear && c.runStart - top <= TOP_WORDS && c.runStart <= pointer - RETAKE_DISTANCE && c.end < pointer - 1) return c.end
        }
        return null
    }

    /** @param atTip a última palavra ouvida é a que bateu; não veio nada estranho depois dela. */
    private fun acceptLocal(c: Candidate, atTip: Boolean): AlignState? {
        val target = c.end + 1
        val delta = target - pointer
        val wasLost = status != AlignStatus.TRACKING
        val needed = config.minContent
        if (c.lastSim < GOOD) return null
        val event: AlignEvent?
        // Leitura contínua: o trecho que bateu começa no que já foi lido. Um trecho solto mais à frente
        // pode ser só uma expressão repetida no roteiro, então precisa de mais prova.
        val connected = c.runStart in 0..pointer
        // Retomada: palavras ouvidas agora relendo um trecho já lido. Marca mesmo se a leitura já voltou ao ponto antigo.
        // Frases começam com palavras curtas ("para retratos, ela é a"): basta uma de conteúdo entre as relidas.
        val retake = c.reread >= needed + 1 && c.rereadContent >= 1 && c.runStart <= pointer - RETAKE_DISTANCE && c.margin >= RETAKE_MARGIN
        // No fim do roteiro não há nada depois para confundir: uma palavra forte basta para fechar.
        val closing = c.end >= script.size - 2 && delta in 1..LOOSE_STEP && c.freshContent >= 1 && c.lastSim >= STRONG && c.margin >= LOOSE_MARGIN
        // Retomada notada tarde: a leitura já passou do ponto antigo, mas o caminho até aqui passa por palavras relidas.
        // Só marca para a edição, sem mover o texto: pode exigir uma margem menor.
        val lateRetake = c.reread >= needed && c.rereadContent >= 1 && c.runStart <= pointer - RETAKE_DISTANCE && c.margin >= LOOSE_MARGIN
        val forwardEvent = if (lateRetake) AlignEvent.RETAKE else null
        // A próxima palavra forte, logo depois de palavras curtas que o reconhecedor costuma perder ("se os
        // sintomas"), e única por perto: anda sem esperar a segunda palavra. É o que faz o texto voltar
        // logo depois de uma pausa.
        val nextStrong = delta in 1..SHORT_SKIP && onlyShortWordsBefore(c.end) && c.freshContent >= 1 && c.lastSim >= STRONG && c.margin >= LOOSE_MARGIN
        // A próxima palavra é curta ("muito", "não"), mas foi ouvida inteira, em seguida de outras que já batiam: não há dúvida.
        val nextInLine = delta == 1 && atTip && connected && c.strong >= NEXT_STRONG && c.fresh >= 1 && c.lastSim >= STRONG
        when {
            retake -> event = AlignEvent.RETAKE
            closing || nextInLine && !wasLost -> event = forwardEvent
            nextStrong -> event = forwardEvent
            delta in 1..2 -> {
                val ok = when {
                    wasLost -> c.fresh >= 2 && c.freshContent >= 1
                    connected -> (c.freshContent >= 1 || c.fresh >= 2) && (c.strong >= 2 || (pointer <= 1 && c.content >= 1 && c.lastSim >= STRONG))
                    else -> c.fresh >= 2 && c.freshContent >= 1
                }
                if (!ok) return null
                event = forwardEvent
            }
            delta in 3..SMALL_STEP -> {
                val ok = when {
                    wasLost -> c.fresh >= needed + 1 && c.freshContent >= needed
                    connected -> c.fresh >= 2 && (c.freshContent >= 1 || c.fresh >= 3) && c.margin >= MULTI_MARGIN
                    else -> (c.fresh >= needed + 1 && c.freshContent >= needed && c.margin >= LOOSE_MARGIN) ||
                        (delta <= LOOSE_STEP && c.fresh >= 2 && c.freshContent >= 1 && c.margin >= JUMP_MARGIN)
                }
                if (!ok) return null
                event = forwardEvent
            }
            delta > SMALL_STEP -> {
                if (c.fresh < needed + 1 || c.freshContent < needed || c.margin < JUMP_MARGIN) return null
                event = AlignEvent.SKIP
            }
            delta >= -2 -> {
                // Atraso pequeno do reconhecedor: confirma onde está, sem voltar.
                if (c.content < 1) return null
                streak = 0
                return if (wasLost) back(AlignEvent.BACK_ON_SCRIPT, pointer) else AlignState(pointer, status)
            }
            else -> return null
        }
        val from = pointer
        pointer = target
        streak = 0
        lastReason = "fim ${c.end}, início ${c.runStart}, fortes ${c.strong}, conteúdo ${c.content}, novos ${c.fresh}/${c.freshContent}, " +
            "última ${"%.2f".format(java.util.Locale.ROOT, c.lastSim)}, margem ${"%.2f".format(java.util.Locale.ROOT, c.margin)}"
        if (wasLost) {
            status = AlignStatus.TRACKING
            return AlignState(pointer, status, event ?: AlignEvent.BACK_ON_SCRIPT, from)
        }
        return AlignState(pointer, status, event, from)
    }

    /** Entre o ponteiro e a palavra que bateu só há palavras curtas (artigos, preposições), que o reconhecedor costuma perder. */
    private fun onlyShortWordsBefore(end: Int): Boolean = (pointer until end).all { script.words[it].weight < CONTENT_WEIGHT }

    private fun back(event: AlignEvent, from: Int): AlignState {
        status = AlignStatus.TRACKING
        return AlignState(pointer, status, event, from)
    }

    private fun score(heard: String, word: ScriptWord): Pair<Double, Double> {
        if (heard == UNKNOWN) return MISMATCH to 0.0
        val sim = maxOf(PtPhonetic.similarity(heard, word.key), word.spelledKey?.let { PtPhonetic.similarity(heard, it) } ?: 0.0)
        val points = when {
            sim >= STRONG -> word.weight
            sim >= GOOD -> 0.6 * word.weight
            sim >= WEAK -> 0.1
            else -> MISMATCH
        }
        return points to sim
    }

    /**
     * Alinhamento local (tipo Smith-Waterman) entre o fim do que foi ouvido e uma janela do roteiro.
     * Só valem alinhamentos que incluem uma das duas últimas palavras ouvidas: é onde a pessoa está agora.
     */
    private fun align(tail: List<String>, tailFirst: List<Int>, from: Int, to: Int, expectedEnd: Int, unread: Int, recentFrom: Int): Candidate? {
        val m = tail.size
        val n = to - from
        if (m == 0 || n <= 0) return null
        val empty = Cell(0.0, 0, 0, -1, -1)
        val rows = Array(m + 1) { arrayOfNulls<Cell>(n + 1) }
        for (i in 0..m) rows[i][0] = empty
        for (j in 0..n) rows[0][j] = empty
        var best: Candidate? = null
        var bestRaw = 0.0
        val byEnd = HashMap<Int, Double>()
        for (i in 1..m) {
            for (j in 1..n) {
                val word = script.words[from + j - 1]
                val diag = checkNotNull(rows[i - 1][j - 1])
                val (points, sim) = score(tail[i - 1], word)
                val scriptIndex = from + j - 1
                val isStrong = sim >= GOOD
                val isContent = isStrong && word.weight >= CONTENT_WEIGHT
                val isFresh = isStrong && scriptIndex >= unread
                val isRecent = isStrong && i - 1 >= recentFrom
                // Palavra recente que bate em texto que já tinha sido lido quando ela foi dita: quem voltou e começou de novo.
                val isReread = isRecent && scriptIndex < minOf(unread, tailFirst[i - 1])
                var cell = if (points > 0) {
                    Cell(
                        diag.score + points,
                        diag.strong + (if (isStrong) 1 else 0),
                        diag.content + (if (isContent) 1 else 0),
                        i - 1,
                        scriptIndex,
                        sim,
                        diag.fresh + (if (isFresh) 1 else 0),
                        diag.freshContent + (if (isFresh && isContent) 1 else 0),
                        if (diag.score <= 0.0) scriptIndex else diag.runStart,
                        diag.recent + (if (isRecent) 1 else 0),
                        diag.recentContent + (if (isRecent && isContent) 1 else 0),
                        diag.reread + (if (isReread) 1 else 0),
                        diag.rereadContent + (if (isReread && isContent) 1 else 0),
                    )
                } else {
                    diag.shifted(diag.score + points)
                }
                val up = checkNotNull(rows[i - 1][j])
                if (up.score - GAP_HEARD > cell.score) cell = up.shifted(up.score - GAP_HEARD)
                val left = checkNotNull(rows[i][j - 1])
                if (left.score - GAP_SCRIPT > cell.score) cell = left.shifted(left.score - GAP_SCRIPT)
                val spelled = word.spelledKey
                if (spelled != null) {
                    for (k in 2..minOf(SPELLED_MAX, i)) {
                        val joined = tail.subList(i - k, i).joinToString("")
                        val joinedSim = PtPhonetic.similarity(joined, spelled)
                        if (joinedSim >= GOOD) {
                            val start = checkNotNull(rows[i - k][j - 1])
                            val value = start.score + word.weight
                            val fresh = scriptIndex >= unread
                            val recent = i - 1 >= recentFrom
                            val reread = recent && scriptIndex < minOf(unread, tailFirst[i - 1])
                            if (value > cell.score) {
                                cell = Cell(
                                    value, start.strong + 1, start.content + 1, i - 1, scriptIndex, joinedSim,
                                    start.fresh + (if (fresh) 1 else 0), start.freshContent + (if (fresh) 1 else 0),
                                    if (start.score <= 0.0) scriptIndex else start.runStart,
                                    start.recent + (if (recent) 1 else 0), start.recentContent + (if (recent) 1 else 0),
                                    start.reread + (if (reread) 1 else 0), start.rereadContent + (if (reread) 1 else 0),
                                )
                            }
                        }
                    }
                }
                if (cell.score <= 0.0) cell = empty
                rows[i][j] = cell
                if (cell.lastHeard >= m - 2 && cell.lastScript >= 0 && cell.score > 0) {
                    val penalty = if (expectedEnd >= 0) DISTANCE_PENALTY * abs(cell.lastScript - expectedEnd) else 0.0
                    val adjusted = cell.score - penalty
                    byEnd[cell.lastScript] = maxOf(byEnd[cell.lastScript] ?: Double.NEGATIVE_INFINITY, cell.score)
                    if (best == null || adjusted > best.score) {
                        bestRaw = cell.score
                        best = Candidate(cell.lastScript, adjusted, cell.strong, cell.content, cell.lastHeard, cell.lastSim, cell.fresh, cell.freshContent, cell.runStart, cell.recent, cell.recentContent, cell.reread, cell.rereadContent, 0.0)
                    }
                }
            }
        }
        val chosen = best ?: return null
        // A margem compara pontuações sem a preferência pela distância: um salto precisa vencer por mérito.
        val second = byEnd.filterKeys { abs(it - chosen.end) > UNIQUE_DISTANCE }.values.maxOrNull() ?: 0.0
        return chosen.copy(margin = bestRaw - second)
    }

    private companion object {
        const val UNKNOWN = "?"
        const val HISTORY_MAX = 32
        const val STRONG = 0.85
        const val GOOD = 0.7
        const val WEAK = 0.55
        const val MISMATCH = -0.7
        // Palavra a mais no que foi ouvido é comum (o reconhecedor inventa); pular várias do roteiro, não.
        const val GAP_HEARD = 0.5
        const val GAP_SCRIPT = 0.8
        const val CONTENT_WEIGHT = 0.9
        const val SPELLED_MAX = 6
        const val SMALL_STEP = 12
        const val JUMP_MARGIN = 1.0
        const val RETAKE_MARGIN = 0.8
        const val LOOSE_MARGIN = 0.6
        const val MULTI_MARGIN = 0.3
        const val RETAKE_DISTANCE = 3
        const val GLOBAL_CONTENT = 4
        const val GLOBAL_MARGIN = 1.5
        const val UNIQUE_DISTANCE = 2
        const val LOOSE_STEP = 6
        const val SHORT_SKIP = 4
        const val NEXT_STRONG = 3
        const val BACK_MAX = 45

        /** O reconhecedor pode perder o artigo que abre a frase. */
        const val TOP_WORDS = 2

        /** Passado isto, o recomeço já aparece pela conta comum. */
        const val RESTART_WORDS = 5
        const val LATE_WORDS = 3
        const val DISTANCE_PENALTY = 0.02
    }
}
