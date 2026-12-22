package com.fgcine.app.gallery

import android.app.Application
import android.content.ContentUris
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fgcine.core.storage.ClipNaming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Uma foto ou vídeo do FG Cine. [file] existe só nos privados (dentro do app); [album] é o projeto.
 */
data class MediaItem(
    val uri: Uri,
    val name: String,
    val isVideo: Boolean,
    val durationMs: Long,
    val bytes: Long,
    val width: Int,
    val height: Int,
    val takenMs: Long,
    val folder: String,
    val album: String = "Geral",
    val private: Boolean = false,
    val file: File? = null,
) {
    /** É o arquivo deste endereço? A câmera conhece os privados pelo caminho, e a galeria, por um endereço que outro app pode abrir. */
    fun isAt(address: Uri?): Boolean = address != null && (uri == address || file != null && address.scheme == "file" && file.absolutePath == address.path)
}

enum class GalleryFilter(val label: String) { TUDO("Tudo"), VIDEOS("Vídeos"), FOTOS("Fotos") }

/** Um pedido de confirmação do Android para apagar arquivos de outra instalação, e o que fazer com a resposta. */
class ConsentRequest(val sender: IntentSender, val onResult: (Boolean) -> Unit)

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _consent = MutableStateFlow<ConsentRequest?>(null)
    val consent: StateFlow<ConsentRequest?> = _consent.asStateFlow()
    private val privateMedia = PrivateMedia(app)
    private val _loads = MutableStateFlow(0)

    /** Quantas vezes a lista já foi carregada: quem abre a galeria sabe quando a carga dela chegou. */
    val loads: StateFlow<Int> = _loads.asStateFlow()

    /** Miniaturas já lidas: rolar a grade para cima e para baixo não relê nem pisca. */
    private val thumbs = object : android.util.LruCache<String, Bitmap>(THUMB_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            // No mesmo instante (uma sequência), vale o número no fim do nome.
            _items.value = (query(true) + query(false) + privates()).sortedWith(compareByDescending<MediaItem> { it.takenMs }.thenByDescending { it.name })
            _loads.value = _loads.value + 1
        }
    }

    fun cachedThumbnail(item: MediaItem, side: Int = THUMB_SIDE): Bitmap? = thumbs.get("${item.uri}@$side")

    fun dismissMessage() {
        _message.value = null
    }

    private fun query(video: Boolean): List<MediaItem> = runCatching {
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.RELATIVE_PATH)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            if (video) add(MediaStore.Video.VideoColumns.DURATION)
        }.toTypedArray()
        val out = ArrayList<MediaItem>()
        getApplication<Application>().contentResolver.query(
            collection,
            projection,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("DCIM/FGCine/%"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(6).orEmpty()
                // Os clipes do autodiagnóstico são apagados no fim; se sobrou algum, não aparece aqui.
                if (path.contains("Diagnostico")) continue
                val folder = path.removePrefix("DCIM/FGCine/").trimEnd('/')
                val name = c.getString(1).orEmpty()
                out += MediaItem(
                    uri = ContentUris.withAppendedId(collection, c.getLong(0)),
                    name = name,
                    isVideo = video,
                    durationMs = if (video) c.getLong(8) else 0L,
                    bytes = c.getLong(2),
                    width = c.getInt(3),
                    height = c.getInt(4),
                    takenMs = ClipNaming.takenAt(name, c.getLong(7), c.getLong(5) * 1000),
                    folder = folder,
                    album = ClipNaming.albumOf(folder),
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Os privados, guardados dentro do app. */
    private fun privates(): List<MediaItem> = runCatching {
        privateMedia.list().map { file ->
            val video = file.extension.equals("mp4", ignoreCase = true)
            val duration = if (video) {
                runCatching {
                    val r = android.media.MediaMetadataRetriever()
                    try {
                        r.setDataSource(file.absolutePath)
                        r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    } finally {
                        r.release()
                    }
                }.getOrDefault(0L)
            } else {
                0L
            }
            MediaItem(
                uri = privateMedia.uriOf(file),
                name = file.name,
                isVideo = video,
                durationMs = duration,
                bytes = file.length(),
                width = 0,
                height = 0,
                takenMs = ClipNaming.takenAt(file.name, 0, file.lastModified()),
                folder = privateMedia.albumOf(file),
                album = privateMedia.albumOf(file),
                private = true,
                file = file,
            )
        }
    }.getOrDefault(emptyList())

    suspend fun thumbnail(item: MediaItem, side: Int = THUMB_SIDE): Bitmap? {
        val key = "${item.uri}@$side"
        thumbs.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val file = item.file
                when {
                    file != null && item.isVideo -> ThumbnailUtils.createVideoThumbnail(file, Size(side, side), null)
                    file != null -> ThumbnailUtils.createImageThumbnail(file, Size(side, side), null)
                    else -> getApplication<Application>().contentResolver.loadThumbnail(item.uri, Size(side, side), null)
                }
            }.getOrNull()
        }?.also { thumbs.put(key, it) }
    }

    /** A foto em tamanho de tela, já de pé (a orientação EXIF é aplicada). */
    suspend fun photo(item: MediaItem, maxSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val source = item.file?.let { ImageDecoder.createSource(it) } ?: ImageDecoder.createSource(getApplication<Application>().contentResolver, item.uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val scale = maxOf(info.size.width, info.size.height).toFloat() / maxSide
                if (scale > 1f) decoder.setTargetSize((info.size.width / scale).toInt(), (info.size.height / scale).toInt())
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
    }

    /** O que o app anotou sobre o clipe ao gravar: a conferência da imagem, o perfil de cor e os marcadores. */
    suspend fun clipNotes(item: MediaItem): Map<String, String> = withContext(Dispatchers.IO) {
        if (!item.isVideo) return@withContext emptyMap()
        runCatching {
            val text = item.file?.let { privateMedia.notesOf(it)?.readText() } ?: publicNotes(item) ?: return@runCatching emptyMap()
            val json = Json.parseToJsonElement(text).jsonObject
            buildMap {
                json["imagem"]?.jsonPrimitive?.content?.let { put("Conferência", it) }
                json["perfil_de_cor"]?.jsonPrimitive?.content?.takeIf { it != "normal" }?.let { put("Cor", it.substringBefore(" (")) }
                (json["marcadores"] as? JsonArray)?.mapNotNull { mark ->
                    val at = mark.jsonObject["s"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                    "${duration((at * 1000).toLong())} ${mark.jsonObject["tipo"]?.jsonPrimitive?.content.orEmpty()}".trim()
                }?.takeIf { it.isNotEmpty() }?.let { put("Marcadores", it.joinToString("\n")) }
            }
        }.getOrDefault(emptyMap())
    }

    /** As anotações de um clipe público ficam em Documents/FGCine, com o mesmo nome. */
    private fun publicNotes(item: MediaItem): String? {
        val base = item.name.substringBeforeLast('.')
        val resolver = getApplication<Application>().contentResolver
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val id = resolver.query(files, arrayOf(MediaStore.Files.FileColumns._ID), "${MediaStore.Files.FileColumns.DISPLAY_NAME} = ?", arrayOf("$base.json"), null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        } ?: return null
        return resolver.openInputStream(ContentUris.withAppendedId(files, id))?.use { it.readBytes().decodeToString() }
    }

    /** Apaga um ou vários. Os de outra instalação vão juntos numa confirmação só do Android. */
    fun delete(targets: List<MediaItem>) {
        if (targets.isEmpty() || _busy.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            var failed = 0
            val foreign = ArrayList<Uri>()
            for (item in targets) {
                val file = item.file
                if (file != null) {
                    val notes = privateMedia.notesOf(file)
                    if (file.delete()) notes?.delete() else failed++
                    continue
                }
                try {
                    getApplication<Application>().contentResolver.delete(item.uri, null, null)
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= 30) foreign += item.uri else failed++
                }
            }
            if (foreign.isNotEmpty() && Build.VERSION.SDK_INT >= 30) {
                val sender = runCatching { MediaStore.createDeleteRequest(getApplication<Application>().contentResolver, foreign).intentSender }.getOrNull()
                if (sender == null || !ask(sender)) failed += foreign.size
            }
            refresh()
            if (failed > 0) _message.value = if (failed == 1) "Um arquivo não foi apagado: o Android não deixou." else "$failed arquivos não foram apagados: o Android não deixou."
        }
    }

    /** Tornar privado ou publicar uma lista de arquivos, um de cada vez, conferindo cada cópia. */
    fun changeVisibility(targets: List<MediaItem>, toPrivate: Boolean) {
        if (targets.isEmpty() || _busy.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            var done = 0
            val failures = ArrayList<String>()
            // Arquivos de outra instalação: a cópia privada já está pronta e espera a confirmação do Android,
            // pedida uma vez só para todos no fim (Android 11 ou mais novo).
            val waiting = ArrayList<Pair<MediaItem, File?>>()
            for ((index, item) in targets.withIndex()) {
                _busy.value = "${if (toPrivate) "Tornando privado" else "Publicando"} ${index + 1} de ${targets.size}…"
                when (val move = if (toPrivate) privateMedia.makePrivate(item) else privateMedia.publish(item)) {
                    PrivateMedia.Move.Done -> done++
                    is PrivateMedia.Move.Failed -> failures += "${item.name}: ${move.reason}"
                    is PrivateMedia.Move.NeedsConsent -> {
                        if (Build.VERSION.SDK_INT >= 30) {
                            waiting += item to move.pendingCopy
                        } else if (ask(move.sender)) {
                            done++
                            settle(item, move.pendingCopy)
                        } else {
                            move.pendingCopy?.delete()
                        }
                    }
                }
            }
            if (waiting.isNotEmpty() && Build.VERSION.SDK_INT >= 30) {
                _busy.value = "Confirme no aviso do Android para tirar ${files(waiting.size)} da galeria do celular…"
                val sender = runCatching { MediaStore.createDeleteRequest(getApplication<Application>().contentResolver, waiting.map { it.first.uri }).intentSender }.getOrNull()
                if (sender != null && ask(sender)) {
                    waiting.forEach { (item, copy) ->
                        done++
                        settle(item, copy)
                    }
                } else {
                    // Negado: as cópias privadas são desfeitas e tudo continua como estava.
                    waiting.forEach { it.second?.delete() }
                    failures += "sem a confirmação, ${files(waiting.size)} ${if (waiting.size == 1) "continua" else "continuam"} na galeria do celular"
                }
            }
            _busy.value = null
            refresh()
            _message.value = when {
                failures.isEmpty() -> if (toPrivate) "${files(done).replaceFirstChar { it.uppercase() }} no álbum privado." else "${files(done).replaceFirstChar { it.uppercase() }} na galeria do celular."
                done == 0 -> "Nada mudou: ${failures.joinToString("; ").take(300)}."
                else -> "Pronto: ${files(done)}. O resto não mudou: ${failures.joinToString("; ").take(300)}."
            }
        }
    }

    private fun files(count: Int): String = if (count == 1) "um arquivo" else "$count arquivos"

    /** Mostra a confirmação do Android e espera a resposta. */
    private suspend fun ask(sender: IntentSender): Boolean {
        val answered = kotlinx.coroutines.CompletableDeferred<Boolean>()
        _consent.value = ConsentRequest(sender) { ok -> answered.complete(ok) }
        return answered.await()
    }

    /** Depois da confirmação: a cópia privada fica com a data da captura e as anotações do clipe. */
    private fun settle(item: MediaItem, copy: File?) {
        copy ?: return
        if (item.takenMs > 0) copy.setLastModified(item.takenMs)
        privateMedia.moveNotesIn(item, copy)
    }

    /** Resposta da confirmação do Android. */
    fun onConsentResult(ok: Boolean) {
        val request = _consent.value ?: return
        _consent.value = null
        request.onResult(ok)
    }

    private companion object {
        const val THUMB_SIDE = 360

        /** Quanta memória as miniaturas podem ocupar: umas 120 da grade. */
        const val THUMB_CACHE_KB = 64 * 1024
    }
}
