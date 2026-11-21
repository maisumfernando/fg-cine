package com.fgcine.core.capabilities.report

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportedReport(
    val baseName: String,
    val shareFiles: List<File>,
    val downloadsUris: List<Uri>,
    val downloadsError: String?,
)

/** Salva o relatório em Downloads e mantém uma cópia privada para o botão de compartilhar. */
object ReportExporter {

    fun fileBaseName(model: String, date: Date = Date()): String {
        val cleanModel = model.trim().replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifEmpty { "aparelho" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(date)
        return "fgcine_probe_${cleanModel}_$stamp"
    }

    fun export(context: Context, model: String, json: String, text: String): ExportedReport {
        val base = fileBaseName(model)
        val shareDir = File(context.cacheDir, "relatorios").apply {
            deleteRecursively()
            mkdirs()
        }
        val jsonFile = File(shareDir, "$base.json").apply { writeText(json) }
        val textFile = File(shareDir, "$base.txt").apply { writeText(text) }

        val uris = ArrayList<Uri>()
        var error: String? = null
        for ((file, mime) in listOf(jsonFile to "application/json", textFile to "text/plain")) {
            try {
                uris += saveToDownloads(context, file, mime)
            } catch (t: Throwable) {
                error = "${t.javaClass.simpleName}: ${t.message}"
            }
        }
        return ExportedReport(base, listOf(textFile, jsonFile), uris, error)
    }

    private fun saveToDownloads(context: Context, file: File, mime: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("o sistema não criou o arquivo em Downloads")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("o sistema não abriu o arquivo em Downloads")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }
}
