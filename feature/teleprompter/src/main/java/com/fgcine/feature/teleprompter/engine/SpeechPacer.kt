package com.fgcine.feature.teleprompter.engine

/**
 * O passo da leitura. O reconhecedor diz *onde* a pessoa está, mas só um instante depois de a palavra acabar: esperar por ele
 * deixaria o texto sempre atrás da voz. O detector de voz, esse sim, sabe na hora se ela está falando. Aqui os dois se juntam:
 * enquanto há voz, o texto anda no ritmo dela; quando a voz para, ele para; e cada palavra reconhecida acerta o lugar.
 *
 * O tempo aqui é o *tempo de fala*: um relógio que só corre enquanto há voz.
 */
internal class SpeechPacer(private val script: Script) {
    /** O tamanho falado do roteiro até cada palavra. Palavra comprida demora mais que artigo. */
    private val upTo = DoubleArray(script.size + 1).also { sum -> for (i in 0 until script.size) sum[i + 1] = sum[i] + size(i) }

    /** De cada palavra, onde começa a frase seguinte. */
    private val nextSentence = IntArray(script.size + 1) { script.size }.also { next ->
        for (i in script.size - 2 downTo 0) next[i] = if (script.words[i + 1].sentence != script.words[i].sentence) i + 1 else next[i + 1]
    }

    /** Tamanho falado por segundo. Vai aprendendo com a leitura. */
    var rate = DEFAULT_RATE
        private set

    private var clock = 0.0

    /** Relógio da parede e relógio da fala, lado a lado, do último segundo e pouco: é preciso saber quanto se falou desde a palavra que só agora foi reconhecida. */
    private val walls = LongArray(MEMORY)
    private val spoken = DoubleArray(MEMORY)
    private var written = 0

    private var anchor = 0
    private var anchorAt = 0.0
    private var lead = START_LEAD_S

    /** O trecho em que o ritmo está sendo medido. */
    private var measureFrom = 0
    private var measureAt = 0.0

    /** A primeira palavra de uma frase custa mais: quem lê respira antes dela, e o texto não deve entrar na frase nova sozinho. */
    private fun size(index: Int): Double {
        val word = script.words[index]
        val opens = index > 0 && script.words[index - 1].sentence != word.sentence
        return word.spoken.length + WORD_GAP + if (opens) SENTENCE_GAP else 0.0
    }

    /** O ritmo de quem lê, em palavras por minuto, de leituras anteriores. */
    fun expect(wordsPerMinute: Float) {
        if (script.size == 0) return
        rate = (upTo[script.size] / script.size * wordsPerMinute / 60.0).coerceIn(MIN_RATE, MAX_RATE)
    }

    fun advance(nowMs: Long, dtMs: Long, voiced: Boolean) {
        if (voiced) clock += dtMs / 1000.0
        walls[written % MEMORY] = nowMs
        spoken[written % MEMORY] = clock
        written++
    }

    /** O roteiro mudou de lugar por ordem da pessoa, ou a leitura foi reencontrada em outro ponto: o passo recomeça daqui. */
    fun restart(pointer: Int) {
        anchor = pointer
        anchorAt = clock
        lead = START_LEAD_S
        measureFrom = pointer
        measureAt = clock
    }

    /** Fora do roteiro não há passo para adivinhar: só anda de novo quando a leitura voltar. */
    fun hold() { lead = 0.0 }

    /** O reconhecedor confirmou a leitura até [pointer], com o som que chegou até [soundMs]. */
    fun confirm(pointer: Int, soundMs: Long) {
        val at = spokenAt(soundMs - HEARING_MS)
        if (pointer < anchor || lead == 0.0) return restart(pointer).also { anchorAt = at }
        anchor = pointer
        anchorAt = at
        lead = LEAD_S
        val seconds = at - measureAt
        if (seconds >= MEASURE_S) {
            val seen = (upTo[pointer] - upTo[measureFrom]) / seconds
            // Um trecho com improviso ou salto daria um ritmo absurdo: não ensina nada.
            if (seen in MIN_RATE..MAX_RATE) rate += (seen - rate) * LEARN
            measureFrom = pointer
            measureAt = at
        }
    }

    /** Onde a leitura deve estar agora, em palavras com fração. Nunca passa muito do que já foi confirmado. */
    fun estimate(): Float {
        val ahead = (clock - anchorAt).coerceIn(0.0, lead)
        // No fim da frase quase todo mundo respira, olha para a câmera ou improvisa: o texto mostra o começo da próxima e
        // espera ali até o fim desta ser ouvido.
        val stop = nextSentence[(anchor + 1).coerceAtMost(script.size)]
        val goal = minOf(upTo[anchor] + ahead * rate, upTo[stop])
        var word = anchor
        while (word < script.size && upTo[word + 1] <= goal) word++
        // A última palavra do roteiro só é dada como lida quando foi ouvida.
        if (word >= script.size) return if (anchor >= script.size) script.size.toFloat() else script.size - 0.01f
        return word + ((goal - upTo[word]) / (upTo[word + 1] - upTo[word])).toFloat().coerceIn(0f, 0.999f)
    }

    private fun spokenAt(wallMs: Long): Double {
        val oldest = (written - MEMORY).coerceAtLeast(0)
        for (i in written - 1 downTo oldest) if (walls[i % MEMORY] <= wallMs) return spoken[i % MEMORY]
        return if (written > oldest) spoken[oldest % MEMORY] else clock
    }

    private companion object {
        const val WORD_GAP = 2.0
        const val SENTENCE_GAP = 3.0

        /** Perto de 150 palavras por minuto em português. */
        const val DEFAULT_RATE = 17.0
        const val MIN_RATE = 8.0
        const val MAX_RATE = 32.0
        const val LEARN = 0.35
        const val MEASURE_S = 1.5

        /** Quanto som depois do fim de uma palavra o reconhecedor precisa para ter certeza dela, mais o caminho do microfone até aqui. */
        const val HEARING_MS = 350L

        /** Quanto o texto pode andar sem confirmação. Passado isso, quem fala deve estar improvisando. */
        const val LEAD_S = 1.0
        const val START_LEAD_S = 0.7
        const val MEMORY = 64
    }
}
