package com.fgcine.feature.video

import android.content.Context
import android.net.Uri
import android.util.Log
import com.fgcine.core.encoder.mp4.Mp4Recovery
import com.fgcine.core.storage.ClipStore
import java.io.FileInputStream
import java.io.FileOutputStream

/** Um vídeo interrompido que foi fechado e voltou para a galeria. */
class RescuedClip(val uri: Uri, val name: String, val durationMs: Long)

/**
 * Procura, ao abrir o app, vídeos que ficaram pela metade (o celular desligou, a bateria acabou, o app caiu) e
 * fecha cada um. Do fim se perde no máximo o último segundo.
 */
class ClipRescue(context: Context) {
    private val store = ClipStore(context)

    fun run(): List<RescuedClip> = store.unfinished().mapNotNull { clip ->
        runCatching {
            store.openToRepair(clip)?.use { file ->
                val result = Mp4Recovery.repair(FileInputStream(file.fileDescriptor).channel, FileOutputStream(file.fileDescriptor).channel, clip.startedAtMs)
                Log.i(LOG_TAG, "clipe interrompido ${clip.displayName}: ${result.outcome}, ${result.durationMs} ms")
                when (result.outcome) {
                    Mp4Recovery.Outcome.RECOVERED, Mp4Recovery.Outcome.COMPLETE -> store.publish(clip)?.let { RescuedClip(it, clip.displayName, result.durationMs) }
                    Mp4Recovery.Outcome.EMPTY -> {
                        store.discard(clip)
                        null
                    }
                    // Um arquivo das versões antigas, sem como fechar: fica onde está, e o Android o apaga sozinho.
                    Mp4Recovery.Outcome.UNKNOWN -> null
                }
            }
        }.onFailure { Log.w(LOG_TAG, "clipe interrompido ${clip.displayName}", it) }.getOrNull()
    }

    private companion object {
        const val LOG_TAG = "FGCine"
    }
}
