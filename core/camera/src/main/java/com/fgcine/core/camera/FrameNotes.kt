package com.fgcine.core.camera

/** O que a câmera disse de um quadro. @param timestamp o carimbo dele; [zoom] o que ela aplicou; [lens] a lente que o captou. */
class FrameNote(val timestamp: Long, val zoom: Float, val lens: String?)

/** Os últimos quadros anotados. A câmera escreve numa thread e a GPU lê em outra. */
internal class FrameNotes {
    private val notes = arrayOfNulls<FrameNote>(SIZE)
    private var count = 0L

    @Synchronized
    fun add(note: FrameNote) {
        // A medida inteira de um quadro vem depois de uma parte dela: vale a última.
        for (i in 0 until SIZE) if (notes[i]?.timestamp == note.timestamp) {
            notes[i] = note
            return
        }
        notes[(count++ % SIZE).toInt()] = note
    }

    @Synchronized
    fun of(timestamp: Long): FrameNote? = notes.firstOrNull { it?.timestamp == timestamp } ?: latest()

    @Synchronized
    fun newest(): Long = latest()?.timestamp ?: Long.MIN_VALUE

    private fun latest(): FrameNote? = notes.filterNotNull().maxByOrNull { it.timestamp }

    @Synchronized
    fun clear() {
        notes.fill(null)
        count = 0
    }

    private companion object {
        const val SIZE = 24
    }
}
