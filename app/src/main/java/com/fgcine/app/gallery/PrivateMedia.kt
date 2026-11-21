package com.fgcine.app.gallery

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.fgcine.core.storage.ClipNaming
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.storage.PrivateStore
import java.io.File

/**
 * Leva arquivos entre a galeria do celular e o álbum privado do FG Cine ([PrivateStore]).
 *
 * Toda mudança copia, confere a cópia e só então apaga a origem: uma falha no meio nunca deixa a pessoa
 * sem o arquivo, e no fim nunca ficam duas cópias.
 */
class PrivateMedia(private val context: Context) {
    /** Resultado de uma mudança: feita, precisa da confirmação do Android para apagar a origem, ou falhou. */
    sealed interface Move {
        data object Done : Move
        class NeedsConsent(val sender: IntentSender, val pendingCopy: File?) : Move
        class Failed(val reason: String) : Move
    }

    private val store = PrivateStore(context)

    fun list(): List<File> = store.list()

    fun albumOf(file: File): String = store.albumOf(file)

    fun uriOf(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.relatorios", file)

    /** As anotações de um vídeo privado (ficam ao lado dele), se houver. */
    fun notesOf(file: File): File? = File(file.parentFile, file.nameWithoutExtension + ".json").takeIf { it.isFile }

    /** Da galeria do celular para o privado. */
    fun makePrivate(item: MediaItem): Move {
        val target = try {
            store.copyIn(item.uri, item.album, item.name, item.isVideo, item.bytes)
        } catch (t: Throwable) {
            return Move.Failed(t.message ?: "falha ao copiar")
        }
        // A data da captura continua a mesma (a galeria ordena por ela).
        if (item.takenMs > 0) target.setLastModified(item.takenMs)
        return try {
            if (context.contentResolver.delete(item.uri, null, null) > 0) {
                moveNotesIn(item, target)
                Move.Done
            } else {
                target.delete()
                Move.Failed("A origem não pôde ser apagada; a cópia privada foi desfeita.")
            }
        } catch (e: SecurityException) {
            // Arquivo de outra instalação do app: o Android pede para a pessoa confirmar.
            consent(item.uri, e)?.let { Move.NeedsConsent(it, target) } ?: Move.Failed("O Android não deixou apagar a origem.").also { target.delete() }
        }
    }

    /** Do privado para a galeria do celular. */
    fun publish(item: MediaItem): Move {
        val file = item.file ?: return Move.Failed("Arquivo privado não encontrado.")
        val collection = if (item.isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val album = item.album.takeIf { it != "Geral" }.orEmpty()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (item.isVideo) "video/mp4" else "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (item.isVideo) ClipNaming.videoRelativePath(album) else ClipNaming.photoRelativePath(album))
            put(MediaStore.MediaColumns.DATE_TAKEN, file.lastModified())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return Move.Failed("O sistema não criou o arquivo na galeria.")
        return try {
            val copied = resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: -1L
            check(copied == file.length()) { "A cópia não conferiu." }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            // As anotações do clipe vão junto, para a galeria continuar mostrando a conferência da imagem.
            notesOf(file)?.let { notes ->
                if (ClipStore(context).writeMetadata(file.nameWithoutExtension, album, notes.readText())) notes.delete()
            }
            check(file.delete()) { "O privado não pôde ser apagado." }
            Move.Done
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            Move.Failed(t.message ?: "falha ao publicar")
        }
    }

    /**
     * As anotações de um clipe que ficou privado vão para o lado dele, dentro do app: nem o nome do arquivo
     * continua visível fora. Se não der, ficam onde estavam (a galeria acha pelo nome).
     */
    fun moveNotesIn(item: MediaItem, target: File) {
        if (!item.isVideo) return
        runCatching {
            val resolver = context.contentResolver
            val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val base = item.name.substringBeforeLast('.')
            val id = resolver.query(files, arrayOf(MediaStore.Files.FileColumns._ID), "${MediaStore.Files.FileColumns.DISPLAY_NAME} = ?", arrayOf("$base.json"), null)?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else null
            } ?: return
            val uri = android.content.ContentUris.withAppendedId(files, id)
            val text = resolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: return
            val notes = File(target.parentFile, target.nameWithoutExtension + ".json")
            notes.writeText(text)
            if (notes.length() > 0) resolver.delete(uri, null, null)
        }
    }

    private fun consent(uri: Uri, e: SecurityException): IntentSender? = when {
        Build.VERSION.SDK_INT >= 30 -> MediaStore.createDeleteRequest(context.contentResolver, listOf(uri)).intentSender
        e is RecoverableSecurityException -> e.userAction.actionIntent.intentSender
        else -> null
    }
}
