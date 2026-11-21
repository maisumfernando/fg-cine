package com.fgcine.feature.teleprompter.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/** Um roteiro lido de fora: título (do nome do arquivo) e texto. */
data class ImportedText(val title: String, val text: String)

class ImportException(message: String) : Exception(message)

/**
 * Importação de roteiros (seção 17.10): texto, Markdown, Word (.docx) e PDF com texto. Títulos do Word
 * viram "# Título", para continuarem como atalhos de seção.
 */
object ScriptImport {
    fun read(context: Context, uri: Uri): ImportedText {
        val name = displayName(context, uri) ?: "Roteiro importado"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw ImportException("Não foi possível abrir o arquivo.")
        if (bytes.size > MAX_BYTES) throw ImportException("O arquivo é grande demais para um roteiro.")
        val lower = name.lowercase()
        val mime = context.contentResolver.getType(uri).orEmpty()
        val text = when {
            lower.endsWith(".docx") || mime.contains("wordprocessingml") -> docx(bytes)
            lower.endsWith(".pdf") || mime == "application/pdf" -> pdf(context, bytes)
            lower.endsWith(".doc") -> throw ImportException("Arquivos .doc antigos não são lidos. No Word, salve como .docx.")
            else -> plain(bytes)
        }.trim()
        if (text.isEmpty()) throw ImportException("O arquivo não tem texto para ler. PDFs escaneados são só imagem.")
        return ImportedText(name.substringBeforeLast('.'), text)
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** UTF-8; se não for, tenta o padrão do Windows (acentos de arquivos antigos). */
    fun plain(bytes: ByteArray): String {
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching { utf8.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
            .getOrElse { String(bytes, Charset.forName("windows-1252")) }
            .removePrefix("\uFEFF")
    }

    /** O .docx é um zip com XML: lê os parágrafos e marca os títulos. */
    fun docx(bytes: ByteArray): String {
        val xml = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { it.name == "word/document.xml" }?.let { zip.readBytes() }
        } ?: throw ImportException("Este .docx não tem o texto onde o Word costuma guardar.")
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xml), "UTF-8")
        val out = StringBuilder()
        val paragraph = StringBuilder()
        var heading = false
        var inText = false
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "w:p" -> {
                        paragraph.setLength(0)
                        heading = false
                    }
                    "w:pStyle" -> {
                        val style = parser.getAttributeValue(null, "w:val").orEmpty().lowercase()
                        if (style.startsWith("heading") || style.startsWith("ttulo") || style.startsWith("titulo") || style == "title") heading = true
                    }
                    "w:t" -> inText = true
                    "w:tab" -> paragraph.append(' ')
                    "w:br" -> paragraph.append('\n')
                }
                XmlPullParser.TEXT -> if (inText) paragraph.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "w:t" -> inText = false
                    "w:p" -> {
                        val line = paragraph.toString().trim()
                        if (line.isNotEmpty()) {
                            if (heading) out.append("# ")
                            out.append(line).append("\n\n")
                        }
                    }
                }
            }
        }
        return out.toString()
    }

    private fun pdf(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        return try {
            PDDocument.load(bytes).use { document ->
                if (document.isEncrypted) throw ImportException("O PDF está protegido por senha.")
                PDFTextStripper().getText(document)
            }
        } catch (e: ImportException) {
            throw e
        } catch (t: Throwable) {
            throw ImportException("O PDF não pôde ser lido (${t.javaClass.simpleName}). Se tiver senha, remova antes de importar.")
        }
    }

    private const val MAX_BYTES = 30 * 1024 * 1024
}
