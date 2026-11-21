package com.fgcine.app.diagnostics

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Guarda o motivo de cada vez que o app fechou sozinho. O autodiagnóstico junta tudo no relatório,
 * para não depender de alguém descrever o que aconteceu.
 */
class CrashLog(filesDir: File) {
    private val folder = File(filesDir, "falhas")

    fun record(threadName: String, error: Throwable, versionName: String) {
        runCatching {
            folder.mkdirs()
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
            File(folder, "falha_$stamp.txt").writeText("versão $versionName\nthread $threadName\n${error.stackTraceToString()}")
            folder.listFiles()?.sortedByDescending { it.name }?.drop(MAX_FILES)?.forEach { it.delete() }
        }
    }

    fun read(): List<Pair<String, String>> =
        folder.listFiles()?.sortedBy { it.name }?.map { it.name to runCatching { it.readText() }.getOrDefault("") }.orEmpty()

    fun hasAny(): Boolean = folder.listFiles()?.isNotEmpty() == true

    /** Depois de entrar num relatório, as falhas antigas saem, para a próxima vez mostrar só o que é novo. */
    fun clear() {
        folder.listFiles()?.forEach { it.delete() }
    }

    private companion object {
        const val MAX_FILES = 20
    }
}
