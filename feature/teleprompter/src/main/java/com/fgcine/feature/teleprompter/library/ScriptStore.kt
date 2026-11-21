package com.fgcine.feature.teleprompter.library

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class ScriptVersion(val savedAt: Long, val text: String)

@Serializable
data class ScriptDoc(
    val id: String,
    val title: String,
    val text: String,
    val folder: String = "",
    val favorite: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val versions: List<ScriptVersion> = emptyList(),
) {
    val wordCount: Int get() = text.split(Regex("\\s+")).count { word -> word.any { it.isLetterOrDigit() } }
}

/**
 * A biblioteca de roteiros (seção 17.10): um arquivo por roteiro, dentro do app. Cada vez que o texto
 * muda, a versão anterior vai para o histórico.
 */
class ScriptStore(context: Context) {
    private val folder = File(context.filesDir, "roteiros").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    fun list(): List<ScriptDoc> =
        folder.listFiles { f -> f.extension == "json" }?.mapNotNull { file ->
            runCatching { json.decodeFromString(ScriptDoc.serializer(), file.readText()) }.getOrNull()
        }?.sortedWith(compareByDescending<ScriptDoc> { it.favorite }.thenByDescending { it.updatedAt }).orEmpty()

    fun get(id: String): ScriptDoc? = runCatching { json.decodeFromString(ScriptDoc.serializer(), File(folder, "$id.json").readText()) }.getOrNull()

    fun create(title: String, text: String, folderName: String = ""): ScriptDoc {
        val now = System.currentTimeMillis()
        val doc = ScriptDoc(UUID.randomUUID().toString(), title.ifBlank { "Roteiro sem título" }, text, folderName, false, now, now)
        write(doc)
        return doc
    }

    /** Salva, guardando a versão anterior no histórico se o texto mudou. */
    fun save(doc: ScriptDoc): ScriptDoc {
        val previous = get(doc.id)
        val versions = if (previous != null && previous.text != doc.text) {
            (listOf(ScriptVersion(previous.updatedAt, previous.text)) + previous.versions).take(MAX_VERSIONS)
        } else {
            previous?.versions ?: doc.versions
        }
        val updated = doc.copy(updatedAt = System.currentTimeMillis(), versions = versions)
        write(updated)
        return updated
    }

    fun delete(id: String) {
        File(folder, "$id.json").delete()
    }

    private fun write(doc: ScriptDoc) {
        // Escreve num arquivo temporário e troca: um roteiro nunca fica pela metade se o app fechar.
        val target = File(folder, "${doc.id}.json")
        val temp = File(folder, "${doc.id}.tmp")
        temp.writeText(json.encodeToString(ScriptDoc.serializer(), doc))
        if (!temp.renameTo(target)) {
            target.delete()
            temp.renameTo(target)
        }
    }

    /** Na primeira vez, um roteiro de exemplo que mostra as marcações. */
    fun seedIfEmpty() {
        if (folder.listFiles { f -> f.extension == "json" }?.isNotEmpty() == true) return
        create("Exemplo: como usar o teleprompter", SAMPLE, "Exemplos")
    }

    private companion object {
        const val MAX_VERSIONS = 20
        val SAMPLE = """
            # Abertura
            Olá! Este é um roteiro de exemplo para você testar o teleprompter do FG Cine.
            // Comentários assim não aparecem no alinhamento e não precisam ser lidos.
            Leia em voz alta e veja o texto acompanhar a sua voz. Quando você para de falar, **o texto para**. [PAUSA]

            Se você errar e começar a frase de novo, o app percebe, volta para o lugar certo e marca uma retomada no clipe.
            Se você improvisar, o texto espera você voltar ao roteiro. [RESPIRA]

            # Marcações
            Use dois asteriscos para **dar ênfase** a uma palavra. Use PAUSA entre colchetes para lembrar de parar, e OLHE AQUI para lembrar de olhar para a lente. [OLHE AQUI]
            O título com cerquilha vira um atalho para pular de seção.
            [CORTE]
            # Encerramento
            Números também funcionam: em 2026 o app custa R$ 0 e lê 100% offline. Obrigado e boa gravação!
        """.trimIndent()
    }
}
