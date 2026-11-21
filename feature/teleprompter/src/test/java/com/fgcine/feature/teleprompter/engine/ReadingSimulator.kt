package com.fgcine.feature.teleprompter.engine

import kotlin.random.Random

/**
 * Imita uma pessoa lendo o roteiro e um reconhecedor de fala imperfeito. Cada palavra dita sabe onde está
 * de verdade no roteiro, então dá para conferir o alinhamento a cada resultado parcial.
 *
 * @param substitution chance de o reconhecedor trocar uma palavra; o modelo pequeno do Vosk erra cerca de 30%.
 */
class ReadingSimulator(
    private val script: Script,
    seed: Long,
    private val substitution: Double = 0.22,
    private val deletion: Double = 0.05,
    private val insertion: Double = 0.05,
    private val garbledLast: Double = 0.3,
) {
    /** Uma palavra dita: [truth] é o índice no roteiro, ou -1 se for improviso. */
    data class Said(val text: String, val truth: Int)

    /** O que o alinhamento recebe, com a posição verdadeira de quem lê naquele momento. */
    data class Step(val words: List<String>, val final: Boolean, val truthPointer: Int, val improvising: Boolean)

    private val random = Random(seed)
    private val plan = ArrayList<Said>()

    fun read(from: Int, to: Int): ReadingSimulator {
        for (i in from until to.coerceAtMost(script.size)) plan += Said(script.words[i].spoken, i)
        return this
    }

    fun improvise(count: Int): ReadingSimulator {
        repeat(count) { plan += Said(OFF_SCRIPT[random.nextInt(OFF_SCRIPT.size)], -1) }
        return this
    }

    /** Transforma o plano no que um reconhecedor entregaria: parciais palavra a palavra e um final por frase. */
    fun steps(): List<Step> {
        val out = ArrayList<Step>()
        var truth = 0
        var utterance = ArrayList<String>()
        var sinceFinal = 0
        var limit = 6 + random.nextInt(9)
        for ((index, said) in plan.withIndex()) {
            if (said.truth >= 0) truth = said.truth + 1
            val heard = recognize(said)
            utterance.addAll(heard)
            sinceFinal++
            if (heard.isNotEmpty()) {
                val partial = ArrayList(utterance)
                if (random.nextDouble() < garbledLast) partial[partial.size - 1] = garble(partial.last())
                out += Step(partial, false, truth, said.truth < 0)
            }
            val endOfSentence = said.truth >= 0 && (said.truth + 1 >= script.size || script.words[said.truth + 1].sentence != script.words[said.truth].sentence)
            val nextIsJump = plan.getOrNull(index + 1)?.let { next -> next.truth >= 0 && said.truth >= 0 && next.truth != said.truth + 1 } ?: true
            if (endOfSentence || sinceFinal >= limit || nextIsJump) {
                out += Step(ArrayList(utterance), true, truth, said.truth < 0)
                utterance = ArrayList()
                sinceFinal = 0
                limit = 6 + random.nextInt(9)
            }
        }
        if (utterance.isNotEmpty()) out += Step(utterance, true, truth, false)
        return out
    }

    private fun recognize(said: Said): List<String> {
        val roll = random.nextDouble()
        val words = ArrayList<String>()
        when {
            roll < deletion -> Unit
            roll < deletion + substitution -> words += substitute(said.text)
            else -> words += said.text
        }
        if (random.nextDouble() < insertion) words += FILLERS[random.nextInt(FILLERS.size)]
        return words
    }

    private fun substitute(word: String): String = when (random.nextInt(10)) {
        in 0..5 -> garble(word)
        in 6..7 -> script.words[random.nextInt(script.size)].spoken
        else -> OFF_SCRIPT[random.nextInt(OFF_SCRIPT.size)]
    }

    /** Troca uma vogal ou corta o fim: o erro mais comum de um reconhecedor com palavras parecidas. */
    private fun garble(word: String): String {
        if (word.length <= 2) return word
        val chars = word.toCharArray()
        return when (random.nextInt(3)) {
            0 -> {
                val vowelsAt = chars.indices.filter { chars[it] in "aeiouáéíóúâêôãõ" }
                if (vowelsAt.isEmpty()) word else {
                    chars[vowelsAt[random.nextInt(vowelsAt.size)]] = "aeiou"[random.nextInt(5)]
                    String(chars)
                }
            }
            1 -> word.dropLast(1 + random.nextInt(minOf(2, word.length - 2)))
            else -> word + "s"
        }
    }

    companion object {
        private val FILLERS = listOf("é", "né", "então", "tipo", "ah", "hum", "assim")
        private val OFF_SCRIPT = listOf(
            "gente", "deixa", "eu", "ver", "onde", "estava", "enfim", "vamos", "lá", "olha", "só", "isso", "interessante",
            "porque", "sempre", "esqueci", "falar", "rapidinho", "voltando", "ao", "assunto", "aliás", "ontem", "comentou",
            "alguém", "perguntou", "sobre", "aquele", "negócio", "beleza", "confesso", "verdade", "engraçado", "lembrei",
            "história", "cachorro", "vizinho", "chuva", "semana", "passada", "inclusive", "mandem", "mensagem", "ok",
        )
    }
}
