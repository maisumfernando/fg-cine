package com.fgcine.core.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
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
            return ClipHandle(Uri.fromFile(temp), target.name, file, target)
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
        return ClipHandle(uri, "$baseName.mp4", file)
    }

    fun publish(clip: ClipHandle): Uri {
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
        var best: Pair<Long, Uri>? = null
        fun offer(timeMs: Long, uri: Uri) {
            if (timeMs > (best?.first ?: Long.MIN_VALUE)) best = timeMs to uri
        }
        for (collection in listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)) {
            runCatching {
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} NOT LIKE ?",
                    arrayOf("DCIM/FGCine/%", "%Diagnostico%"),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC",
                )?.use { c -> if (c.moveToFirst()) offer(c.getLong(1) * 1000, ContentUris.withAppendedId(collection, c.getLong(0))) }
            }
        }
        runCatching { privates.list().maxByOrNull { it.lastModified() } }.getOrNull()?.let { offer(it.lastModified(), Uri.fromFile(it)) }
        return best?.second
    }

    fun freeBytes(): Long = runCatching {
        val stat = StatFs(Environment.getExternalStorageDirectory().path)
        stat.availableBlocksLong * stat.blockSizeLong
    }.getOrDefault(0L)
}
