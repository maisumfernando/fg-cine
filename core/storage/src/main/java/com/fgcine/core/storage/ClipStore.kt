package com.fgcine.core.storage

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import java.io.File

/**
 * Um clipe em gravação: fica pendente, invisível para a galeria, até ser publicado. Clipe privado grava
 * num temporário oculto dentro do app ([privateTarget] é o nome final) e nunca passa pela galeria do celular.
 */
class ClipHandle(val uri: Uri, val displayName: String, val file: ParcelFileDescriptor, val privateTarget: File? = null)

/** Grava no MediaStore, sem permissão de armazenamento. O clipe só aparece quando o arquivo fecha direito. */
class ClipStore(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val privates by lazy { PrivateStore(context) }

    /** @param private grava direto no álbum privado do app, sem aparecer na galeria do celular. */
    fun create(baseName: String, project: String, private: Boolean = false): ClipHandle {
        if (private) {
            val target = privates.destination(project, "$baseName.mp4", video = true)
            val temp = privates.pendingOf(target)
            val file = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
            return ClipHandle(Uri.fromFile(temp), target.name, file, target).also { recording += it.uri }
        }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$baseName.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, ClipNaming.videoRelativePath(project))
            put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("O sistema não criou o arquivo do clipe.")
        val file = try {
            resolver.openFileDescriptor(uri, "rw") ?: error("O sistema não abriu o arquivo do clipe.")
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return ClipHandle(uri, "$baseName.mp4", file).also { recording += uri }
    }

    /** Um clipe que começou e não terminou: o celular desligou, a bateria acabou ou o app caiu no meio. */
    class Unfinished(val uri: Uri, val displayName: String, val startedAtMs: Long, internal val privateTarget: File?)

    /** Os clipes pela metade, menos os que este app está gravando agora. */
    fun unfinished(): List<Unfinished> {
        val found = ArrayList<Unfinished>()
        runCatching {
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATE_ADDED)
            val selection = "${MediaStore.Video.Media.IS_PENDING} = 1 AND ${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("DCIM/FGCine/%")
            val cursor = if (Build.VERSION.SDK_INT >= 30) {
                val query = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                }
                resolver.query(collection, columns, query, null)
            } else {
                @Suppress("DEPRECATION") resolver.query(MediaStore.setIncludePending(collection), columns, selection, args, null)
            }
            cursor?.use { c ->
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(collection, c.getLong(0))
                    if (uri !in recording) found += Unfinished(uri, plainName(c.getString(1).orEmpty()), c.getLong(2) * 1_000, null)
                }
            }
        }
        runCatching {
            privates.pendingVideos().forEach { (file, target) ->
                val uri = Uri.fromFile(file)
                if (uri !in recording) found += Unfinished(uri, target.name, file.lastModified(), target)
            }
        }
        return found
    }

    /** Enquanto grava, alguns sistemas mostram o nome como ".pending-1790000000-A001.mp4". */
    private fun plainName(name: String): String = if (name.startsWith(".pending-")) name.removePrefix(".pending-").substringAfter('-') else name

    fun openToRepair(clip: Unfinished): ParcelFileDescriptor? =
        if (clip.privateTarget != null) {
            ParcelFileDescriptor.open(File(checkNotNull(clip.uri.path)), ParcelFileDescriptor.MODE_READ_WRITE)
        } else {
            resolver.openFileDescriptor(clip.uri, "rw")
        }

    fun publish(clip: Unfinished): Uri? = runCatching {
        clip.privateTarget?.let { target ->
            check(File(checkNotNull(clip.uri.path)).renameTo(target))
            return@runCatching Uri.fromFile(target)
        }
        resolver.update(clip.uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        clip.uri
    }.getOrNull()

    fun discard(clip: Unfinished) {
        if (clip.privateTarget != null) File(clip.uri.path.orEmpty()).delete() else runCatching { resolver.delete(clip.uri, null, null) }
    }

    fun publish(clip: ClipHandle): Uri {
        recording -= clip.uri
        runCatching { clip.file.close() }
        clip.privateTarget?.let { target ->
            val temp = privates.pendingOf(target)
            check(temp.length() > 0 && temp.renameTo(target)) { "O clipe privado não pôde ser guardado." }
            return Uri.fromFile(target)
        }
        val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        resolver.update(clip.uri, values, null, null)
        return clip.uri
    }

    fun discard(clip: ClipHandle) {
        recording -= clip.uri
        runCatching { clip.file.close() }
        clip.privateTarget?.let { target ->
            privates.pendingOf(target).delete()
            return
        }
        runCatching { resolver.delete(clip.uri, null, null) }
    }

    /**
     * O MediaStore não aceita JSON em DCIM: os metadados ficam em Documents/FGCine. Os de um clipe privado
     * ficam ao lado dele, dentro do app (nem o nome do arquivo aparece fora).
     */
    fun writeMetadata(baseName: String, project: String, json: String, privateClip: File? = null): Boolean = runCatching {
        if (privateClip != null) {
            val target = File(privateClip.parentFile, privateClip.nameWithoutExtension + ".json")
            val temp = File(target.parentFile, ".${target.name}.pending")
            temp.writeText(json)
            check(temp.renameTo(target) || (target.delete() && temp.renameTo(target)))
            return@runCatching
        }
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, "$baseName.json")
            put(MediaStore.Files.FileColumns.MIME_TYPE, "application/json")
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, ClipNaming.metadataRelativePath(project))
        }
        val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("sem arquivo")
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: error("sem saída")
    }.isSuccess

    /** Salva uma foto em DCIM/FGCine/Fotos. @param orientation graus, para a galeria abrir em pé. */
    fun savePhoto(baseName: String, jpeg: ByteArray, orientation: Int, project: String = ""): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, ClipNaming.photoRelativePath(project))
            put(MediaStore.Images.Media.ORIENTATION, orientation)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "O sistema não criou a foto." }
        try {
            checkNotNull(resolver.openOutputStream(uri)) { "Sem acesso ao arquivo da foto." }.use { it.write(jpeg) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return uri
    }

    /**
     * A foto ou o vídeo mais novo do app, na galeria do celular ou no álbum privado: é a miniatura que a
     * câmera mostra. Nulo se não há nada (ou se tudo foi apagado).
     */
    fun latestCapture(): Uri? {
        val found = ArrayList<Triple<Long, String, Uri>>()
        for (collection in listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)) {
            runCatching {
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DISPLAY_NAME),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} NOT LIKE ?",
                    arrayOf("DCIM/FGCine/%", "%Diagnostico%"),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC",
                )?.use { c ->
                    // Os que entraram por último nem sempre são os mais novos: um deles pode ter saído do álbum privado.
                    while (c.moveToNext() && c.position < LATEST_LOOK) {
                        val name = c.getString(3).orEmpty()
                        found += Triple(ClipNaming.takenAt(name, c.getLong(2), c.getLong(1) * 1000), name, ContentUris.withAppendedId(collection, c.getLong(0)))
                    }
                }
            }
        }
        runCatching { privates.list().maxByOrNull { it.lastModified() } }.getOrNull()?.let { found += Triple(ClipNaming.takenAt(it.name, 0, it.lastModified()), it.name, Uri.fromFile(it)) }
        return found.maxWithOrNull(compareBy({ it.first }, { it.second }))?.third
    }

    fun freeBytes(): Long = runCatching {
        val stat = StatFs(Environment.getExternalStorageDirectory().path)
        stat.availableBlocksLong * stat.blockSizeLong
    }.getOrDefault(0L)

    private companion object {
        /** Quantos dos últimos arquivos olhar para achar a captura mais nova. */
        const val LATEST_LOOK = 60

        /** Os clipes que este processo está gravando agora: não são restos de uma queda. */
        val recording: MutableSet<Uri> = java.util.Collections.synchronizedSet(HashSet())
    }
}
