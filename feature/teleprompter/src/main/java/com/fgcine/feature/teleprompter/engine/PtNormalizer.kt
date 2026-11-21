package com.fgcine.feature.teleprompter.engine

import java.text.Normalizer
import java.util.Locale

/**
 * Como um trecho escrito é falado em português do Brasil (seção 17.3): "R$ 50" vira "cinquenta reais",
 * "2026" vira "dois mil e vinte e seis", "Dr." vira "doutor". As palavras saem em minúsculas e com
 * acento, porque é assim que o reconhecedor as escreve; a comparação tira os acentos depois.
 */
object PtNormalizer {
    /** O que se fala para uma palavra do roteiro. [spelled] existe para siglas, que podem ser soletradas. */
    data class Spoken(val words: List<String>, val spelled: List<String>? = null)

    private val units = listOf(
        "zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove",
        "dez", "onze", "doze", "treze", "quatorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove",
    )
    private val tens = listOf("", "", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa")
    private val hundreds = listOf(
        "", "cento", "duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos", "novecentos",
    )
    private val ordinals = listOf(
        "", "primeiro", "segundo", "terceiro", "quarto", "quinto", "sexto", "sétimo", "oitavo", "nono", "décimo",
    )
    private val letterNames = mapOf(
        'a' to "a", 'b' to "bê", 'c' to "cê", 'd' to "dê", 'e' to "é", 'f' to "efe", 'g' to "gê", 'h' to "agá",
        'i' to "i", 'j' to "jota", 'k' to "cá", 'l' to "ele", 'm' to "eme", 'n' to "ene", 'o' to "ó", 'p' to "pê",
        'q' to "quê", 'r' to "erre", 's' to "esse", 't' to "tê", 'u' to "u", 'v' to "vê", 'w' to "dáblio",
        'x' to "xis", 'y' to "ípsilon", 'z' to "zê",
    )
    private val abbreviations = mapOf(
        "dr." to "doutor", "dra." to "doutora", "sr." to "senhor", "sra." to "senhora", "srta." to "senhorita",
        "prof." to "professor", "profa." to "professora", "etc." to "etcétera", "etc" to "etcétera", "ex." to "exemplo",
        "nº" to "número", "n°" to "número", "obs." to "observação", "vs." to "versus", "km" to "quilômetros",
        "kg" to "quilos", "vc" to "você", "pq" to "porque", "tb" to "também", "tbm" to "também",
    )
    private val unitSuffixes = mapOf("h" to "horas", "min" to "minutos", "km" to "quilômetros", "kg" to "quilos", "x" to "vezes")

    private val number = Regex("""^(\d{1,3}(\.\d{3})+|\d+)(,\d+)?$""")
    private val wordChars = Regex("""[\p{L}\p{N}ºª°%$]+""")

    fun stripAccents(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /**
     * Fala de cada palavra escrita, olhando as vizinhas: "R$" muda a palavra seguinte e não é falado sozinho.
     * A lista de saída tem o mesmo tamanho da de entrada.
     */
    fun spokenTokens(tokens: List<String>): List<Spoken> {
        val out = ArrayList<Spoken>(tokens.size)
        var currency = false
        for (raw in tokens) {
            val lower = raw.lowercase(Locale.ROOT)
            if (lower == "r$") {
                currency = true
                out += Spoken(emptyList())
                continue
            }
            out += spoken(raw, currency)
            currency = false
        }
        return out
    }

    fun spoken(raw: String, currency: Boolean = false): Spoken {
        val lower = raw.lowercase(Locale.ROOT)
        val trimmed = lower.trim { !it.isLetterOrDigit() && it != '$' && it != '%' && it != 'º' && it != 'ª' && it != '°' && it != '.' }
        val noDots = trimmed.trimEnd('.')
        (abbreviations[trimmed] ?: abbreviations["$noDots."] ?: abbreviations[noDots])?.let { return Spoken(it.split(' ')) }
        val clean = trimmed.trimEnd('.', ',')
        if (clean.startsWith("r$")) return Spoken(money(clean.removePrefix("r$")) ?: emptyList())
        if (currency) money(clean)?.let { return Spoken(it) }
        numberWords(clean)?.let { return Spoken(it) }
        acronym(raw)?.let { return it }
        val words = wordChars.findAll(lower).map { it.value }.flatMap { it.split('-') }.filter { it.isNotEmpty() }.toList()
        return Spoken(words)
    }

    /** "50", "1.500", "3,5", "10%", "1º", "10h", "2x". Nulo se não for número. */
    private fun numberWords(text: String): List<String>? {
        if (text.isEmpty() || !text.first().isDigit()) return null
        if (text.endsWith("%")) return numberWords(text.dropLast(1))?.plus(listOf("por", "cento"))
        if (text.endsWith("º") || text.endsWith("°") || text.endsWith("ª")) {
            val n = text.dropLast(1).toIntOrNull() ?: return null
            val word = ordinal(n) ?: return null
            return listOf(if (text.endsWith("ª")) word.dropLast(1) + "a" else word)
        }
        unitSuffixes.entries.firstOrNull { (suffix, _) -> text.endsWith(suffix) && number.matches(text.removeSuffix(suffix)) }?.let { (suffix, unit) ->
            return numberWords(text.removeSuffix(suffix))?.plus(unit.split(' '))
        }
        if (!number.matches(text)) return null
        val parts = text.split(',')
        val integer = parts[0].replace(".", "").toLongOrNull() ?: return null
        val words = integerWords(integer).toMutableList()
        if (parts.size > 1) {
            words += "vírgula"
            val decimals = parts[1]
            if (decimals.startsWith("0")) decimals.forEach { words += units[it - '0'] } else words += integerWords(decimals.toLong())
        }
        return words
    }

    private fun money(text: String): List<String>? {
        val clean = text.trim()
        if (!number.matches(clean)) return null
        val parts = clean.split(',')
        val reais = parts[0].replace(".", "").toLongOrNull() ?: return null
        val cents = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toIntOrNull() ?: 0
        val words = ArrayList<String>()
        if (reais > 0 || cents == 0) {
            words += integerWords(reais)
            words += if (reais == 1L) "real" else "reais"
        }
        if (cents > 0) {
            if (words.isNotEmpty()) words += "e"
            words += integerWords(cents.toLong())
            words += if (cents == 1) "centavo" else "centavos"
        }
        return words
    }

    private fun ordinal(n: Int): String? = when {
        n in 1..10 -> ordinals[n]
        n in 11..19 -> "décimo ${ordinals[n - 10]}"
        n == 20 -> "vigésimo"
        else -> null
    }

    /** Número inteiro por extenso, com o "e" do português: 2026 → dois mil e vinte e seis. */
    fun integerWords(value: Long): List<String> {
        if (value == 0L) return listOf("zero")
        val words = ArrayList<String>()
        val groups = listOf(
            1_000_000_000L to ("bilhão" to "bilhões"),
            1_000_000L to ("milhão" to "milhões"),
            1_000L to ("mil" to "mil"),
        )
        var rest = value
        for ((size, names) in groups) {
            val count = rest / size
            if (count == 0L) continue
            if (words.isNotEmpty()) words += "e"
            if (!(size == 1_000L && count == 1L)) words += belowThousand(count.toInt())
            words += if (count == 1L) names.first else names.second
            rest %= size
        }
        if (rest > 0) {
            if (words.isNotEmpty() && (rest < 100 || rest % 100 == 0L)) words += "e"
            words += belowThousand(rest.toInt())
        }
        return words
    }

    private fun belowThousand(n: Int): List<String> {
        if (n == 100) return listOf("cem")
        val words = ArrayList<String>()
        val h = n / 100
        val rest = n % 100
        if (h > 0) words += hundreds[h]
        if (rest > 0) {
            if (h > 0) words += "e"
            if (rest < 20) {
                words += units[rest]
            } else {
                words += tens[rest / 10]
                if (rest % 10 > 0) {
                    words += "e"
                    words += units[rest % 10]
                }
            }
        }
        return words
    }

    /** Sigla em maiúsculas: lida como palavra ("inss") ou soletrada ("i ene esse esse"). */
    private fun acronym(raw: String): Spoken? {
        val letters = raw.filter { it.isLetter() }
        if (letters.length !in 2..6 || letters != letters.uppercase(Locale.ROOT) || letters.any { it.lowercaseChar() !in letterNames }) return null
        val lower = letters.lowercase(Locale.ROOT)
        return Spoken(listOf(lower), lower.map { checkNotNull(letterNames[it]) })
    }
}
