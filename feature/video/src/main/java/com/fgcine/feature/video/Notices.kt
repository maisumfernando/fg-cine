package com.fgcine.feature.video

/** O peso de um aviso: decide o ícone, a cor e se ele sai sozinho. */
enum class NoticeKind { INFO, DONE, WARN }

/** Para onde um toque no aviso leva. */
enum class NoticeAction(val label: String) { OPEN_LATEST("Ver"), ALLOW("Permitir"), OPEN_FORMATS("Formatos") }

/**
 * @param sticky não sai sozinho: um problema não pode sumir sem ser lido.
 * @param recordingOnly só faz sentido com a gravação em curso: quando ela para, o aviso sai junto.
 * @param read ficou na tela o tempo de ler. A próxima ação da pessoa o tira do caminho.
 */
data class Notice(
    val text: String,
    val kind: NoticeKind = NoticeKind.INFO,
    val sticky: Boolean = false,
    val action: NoticeAction? = null,
    val recordingOnly: Boolean = false,
    val read: Boolean = false,
    val id: Long = 0,
) {
    /** O tempo de ler: uma base, mais um tanto por letra, até um teto. */
    val showForMs: Long get() = (2_200L + text.length * 50L).coerceAtMost(9_000L)
}

/**
 * Um aviso por vez, num lugar só. Um problema fica na frente até ser lido; informações passageiras se substituem em vez
 * de formar fila. Nenhum sobrevive ao assunto dele: o que é da gravação acaba com ela.
 */
class NoticeBoard {
    private val waiting = ArrayDeque<Notice>()
    private var nextId = 1L

    val current: Notice? get() = waiting.firstOrNull()

    /** @return o que deve estar na tela agora. */
    fun post(notice: Notice): Notice? {
        val stamped = notice.copy(id = nextId++)
        // O mesmo problema repetido a cada instante não vira uma pilha de cartões iguais.
        if (waiting.any { it.text == notice.text && it.sticky }) return current
        waiting.removeAll { !it.sticky }
        if (stamped.sticky) {
            waiting.addLast(stamped)
        } else if (waiting.isEmpty()) {
            waiting.addFirst(stamped)
        } else {
            // Há um problema na tela: a informação espera a vez.
            waiting.addLast(stamped)
        }
        return current
    }

    fun dismiss(id: Long): Notice? {
        waiting.removeAll { it.id == id }
        return current
    }

    /** O aviso ficou na tela o tempo de ler. */
    fun markRead(id: Long): Notice? {
        val at = waiting.indexOfFirst { it.id == id }
        if (at >= 0) waiting[at] = waiting[at].copy(read = true)
        return current
    }

    /** A pessoa seguiu em frente (outro modo, outra foto): o que já foi lido não vai junto. */
    fun moveOn(): Notice? {
        waiting.removeAll { it.read }
        return current
    }

    fun recordingEnded(): Notice? {
        waiting.removeAll { it.recordingOnly }
        return current
    }

    /** Troca o texto de um aviso que já está na tela ou na fila (a conferência do arquivo terminou, por exemplo). */
    fun replace(text: String, with: Notice): Notice? {
        val at = waiting.indexOfFirst { it.text == text }
        if (at >= 0) waiting[at] = with.copy(id = waiting[at].id)
        return current
    }

    fun clear(): Notice? {
        waiting.clear()
        return null
    }
}
