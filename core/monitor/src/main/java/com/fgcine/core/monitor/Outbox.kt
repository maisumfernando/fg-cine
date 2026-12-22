package com.fgcine.core.monitor

import kotlin.concurrent.thread

/**
 * A fila do que vai para a TV. Num monitor, imagem atrasada não serve: se a rede engasga, o que ficou velho é jogado fora
 * e o vídeo recomeça do próximo quadro inteiro. Recados nunca são descartados.
 * @param onBehind a fila foi limpa e é preciso um quadro inteiro para continuar.
 * @param onLost a conversa caiu.
 */
class Outbox(private val wire: TvWire, private val now: () -> Long = { System.nanoTime() / 1_000_000 }, private val onBehind: () -> Unit, private val onLost: () -> Unit) {
    private class Item(val type: Int, val content: ByteArray, val at: Long)

    private val lock = Object()
    private val queue = ArrayDeque<Item>()
    private var needsKey = true
    private var closed = false

    /** Quantas vezes a fila precisou ser limpa desde a última consulta: é por aqui que a qualidade desce ou sobe. */
    private var cleaned = 0

    private val worker = thread(name = "fg-tv-envio", isDaemon = true) { run() }

    fun note(note: Note) = put(Item(Parcel.NOTE, note.encode(), now()))

    fun setup(width: Int, height: Int, headers: ByteArray) {
        synchronized(lock) {
            queue.removeAll { it.type == Parcel.FRAME }
            needsKey = true
        }
        put(Item(Parcel.SETUP, Parcel.setup(width, height, headers), now()))
    }

    /** @return falso se o quadro foi descartado. */
    fun frame(content: ByteArray, key: Boolean): Boolean {
        var behind = false
        val accepted = synchronized(lock) {
            val oldest = queue.firstOrNull { it.type == Parcel.FRAME }
            if (oldest != null && now() - oldest.at > MAX_LAG_MS) {
                queue.removeAll { it.type == Parcel.FRAME }
                needsKey = true
                cleaned++
                behind = !key
            }
            if (needsKey && !key) false else {
                needsKey = false
                push(Item(Parcel.FRAME, content, now()))
                true
            }
        }
        if (behind) onBehind()
        return accepted
    }

    fun sound(content: ByteArray) {
        synchronized(lock) {
            while (queue.count { it.type == Parcel.SOUND } >= MAX_SOUNDS) queue.remove(queue.first { it.type == Parcel.SOUND })
            push(Item(Parcel.SOUND, content, now()))
        }
    }

    fun takeCleaned(): Int = synchronized(lock) { cleaned.also { cleaned = 0 } }

    /** Manda o que falta (um recado de despedida, por exemplo) e encerra. */
    fun finish(waitMs: Long = 300) {
        synchronized(lock) {
            closed = true
            queue.removeAll { it.type != Parcel.NOTE }
            lock.notifyAll()
        }
        worker.join(waitMs)
        wire.close()
    }

    private fun put(item: Item) = synchronized(lock) { push(item) }

    private fun push(item: Item) {
        if (closed) return
        queue.addLast(item)
        lock.notifyAll()
    }

    private fun run() {
        try {
            while (true) {
                val item = synchronized(lock) {
                    while (queue.isEmpty() && !closed) lock.wait()
                    queue.removeFirstOrNull()
                } ?: return
                wire.send(item.type, item.content)
            }
        } catch (e: Exception) {
            synchronized(lock) { closed = true }
            onLost()
        }
    }

    private companion object {
        const val MAX_LAG_MS = 260L
        const val MAX_SOUNDS = 12
    }
}
