package com.fgcine.feature.video

import android.content.Context

/**
 * Tamanhos e taxas que a câmera não anuncia, mas que o autodiagnóstico gravou com imagem certa e na
 * taxa pedida neste aparelho. A frontal do Pura 80 Pro anuncia até 30 fps; o app nativo grava 4K a 60.
 */
class ProvenRates(context: Context) {
    private val prefs = context.getSharedPreferences("taxas_comprovadas", Context.MODE_PRIVATE)

    /** "LxA" para as taxas comprovadas naquela câmera. */
    fun forCamera(cameraId: String): Map<String, List<Int>> {
        val out = HashMap<String, MutableList<Int>>()
        prefs.all.keys.forEach { key ->
            val parts = key.split("|")
            if (parts.size == 3 && parts[0] == cameraId && prefs.getBoolean(key, false)) {
                parts[2].toIntOrNull()?.let { out.getOrPut(parts[1]) { ArrayList() } += it }
            }
        }
        return out.mapValues { it.value.sorted() }
    }

    fun set(cameraId: String, width: Int, height: Int, fps: Int, proven: Boolean) {
        prefs.edit().putBoolean("$cameraId|${width}x$height|$fps", proven).apply()
    }

    companion object {
        /** Junta o que veio do ajuste do aparelho com o que foi comprovado aqui. */
        fun merge(a: Map<String, List<Int>>, b: Map<String, List<Int>>): Map<String, List<Int>> =
            (a.keys + b.keys).associateWith { key -> (a[key].orEmpty() + b[key].orEmpty()).distinct().sorted() }
    }
}
