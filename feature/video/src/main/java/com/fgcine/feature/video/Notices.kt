package com.fgcine.feature.video

/** O peso de um aviso: decide o ícone, a cor e se ele sai sozinho. */
enum class NoticeKind { INFO, DONE, WARN }

/** Para onde um toque no aviso leva. */
enum class NoticeAction(val label: String) { OPEN_LATEST("Ver"), OPEN_SETTINGS("Ajustes"), OPEN_FORMATS("Formatos") }

/** @param sticky fica até um toque: um problema não pode sumir sem ser lido. */
data class Notice(val text: String, val kind: NoticeKind = NoticeKind.INFO, val sticky: Boolean = false, val action: NoticeAction? = null, val id: Long = 0) {
    /** O tempo de ler: uma base, mais um tanto por letra, até um teto. */
    val showForMs: Long get() = (2_200L + text.length * 50L).coerceAtMost(9_000L)
}

/**
 * Um aviso por vez, num lugar só. Um problema fica na frente até ser lido; informações passageiras se substituem em vez
 * de formar fila.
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
