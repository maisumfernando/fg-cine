package com.fgcine.feature.teleprompter.engine

import java.util.Locale

/**
 * Chave fonética simples do português do Brasil (seção 17.3). Duas grafias que soam parecido ganham
 * chaves parecidas: "sessão", "seção" e "cessão" viram a mesma coisa. É o que deixa o alinhamento
 * tolerante aos erros do reconhecedor, que troca palavras por outras de som próximo.
 */
object PtPhonetic {
    fun key(word: String): String {
        var s = word.lowercase(Locale.ROOT).replace('ç', 's')
        s = PtNormalizer.stripAccents(s).filter { it in 'a'..'z' }
        if (s.isEmpty()) return s
        s = s.replace("ch", "x").replace("sh", "x").replace("lh", "li").replace("nh", "ni")
        s = s.replace(Regex("qu(?=[ei])"), "k").replace("qu", "ku").replace(Regex("gu(?=[ei])"), "g")
        s = s.replace(Regex("sc(?=[ei])"), "s").replace(Regex("xc(?=[ei])"), "s")
        s = s.replace(Regex("c(?=[ei])"), "s").replace('c', 'k').replace('q', 'k')
        s = s.replace(Regex("g(?=[ei])"), "j")
        s = s.replace('x', 's').replace('z', 's').replace("h", "").replace('y', 'i').replace('w', 'v')
        s = collapseRepeats(s)
        // L no fim da sílaba soa como U ("Brasil", "mal").
        s = s.replace(Regex("l(?=[^aeiou]|$)"), "u")
        // M antes de consoante é só nasal, como N.
        s = s.replace(Regex("m(?=[^aeiou]|$)"), "n")
        // Vogais finais átonas: "leite" ~ "leiti", "carro" ~ "carru".
        s = s.replace(Regex("e(s?)$"), "i$1").replace(Regex("o(s?)$"), "u$1")
        s = s.replace(Regex("an$"), "ao").replace(Regex("en$"), "ei")
        return collapseRepeats(s)
    }

    private fun collapseRepeats(s: String): String {
        val out = StringBuilder(s.length)
        for (c in s) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }

    /** 1 para chaves iguais, 0 para nada em comum. */
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val distance = levenshtein(a, b)
        return 1.0 - distance.toDouble() / maxOf(a.length, b.length)
    }

    fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
