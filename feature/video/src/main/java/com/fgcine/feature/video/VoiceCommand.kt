package com.fgcine.feature.video

import java.text.Normalizer
import java.util.Locale

/**
 * Os comandos de voz da câmera e as frases que disparam cada um. Só frases de duas palavras ou mais:
 * uma palavra solta ("gravar") aparece demais numa conversa.
 */
enum class VoiceCommand(val label: String, val phrases: List<String>) {
    GRAVAR("gravar vídeo", listOf("gravar vídeo", "grava vídeo", "começar gravação", "iniciar gravação", "começar a gravar", "começa a gravar")),
    PARAR("parar gravação", listOf("parar gravação", "para gravação", "parar de gravar", "para de gravar", "encerrar gravação", "parar o vídeo")),
    FOTO("tirar foto", listOf("tirar foto", "tira foto", "tirar uma foto", "tira uma foto")),
    MODO_FOTO("modo foto", listOf("modo foto")),
    MODO_VIDEO("modo vídeo", listOf("modo vídeo")),
    VIRAR("virar câmera", listOf("virar câmera", "vira câmera", "virar a câmera", "vira a câmera", "trocar câmera", "trocar a câmera")),
    APAGAR_TELA("apagar a tela", listOf("apagar a tela", "apaga a tela", "desligar a tela", "desliga a tela", "apagar tela", "desligar tela")),
    ACENDER_TELA("acender a tela", listOf("acender a tela", "acende a tela", "ligar a tela", "liga a tela", "acender tela", "ligar tela")),
}

object VoiceCommands {
    /** Tudo o que o reconhecedor procura; o resto ele marca como desconhecido ("[unk]"). */
    val grammar: List<String> = VoiceCommand.entries.flatMap { it.phrases }.distinct()

    private val byPhrase: Map<String, VoiceCommand> = VoiceCommand.entries
        .flatMap { command -> command.phrases.map { normalize(it) to command } }
        .toMap()

    /**
     * O comando de uma frase fechada pelo reconhecedor, ou nulo. A frase precisa ser dita sozinha: com
     * qualquer outra fala junto ("[unk]"), não vale, para não disparar no meio de uma conversa ou leitura.
     */
    fun match(words: List<String>): VoiceCommand? {
        val spoken = words.filter { it.isNotBlank() }
        if (spoken.isEmpty() || spoken.any { it.contains("unk") }) return null
        return byPhrase[normalize(spoken.joinToString(" "))]
    }

    /** Sem acento, minúsculas e espaços simples: "Gravar  Vídeo" vira "gravar video". */
    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z ]"), " ")
            .replace(Regex(" +"), " ")
            .trim()
}
