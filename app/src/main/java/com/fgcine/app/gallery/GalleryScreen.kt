package com.fgcine.app.gallery

import android.app.Application
import android.content.ContentUris
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaPlayer
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fgcine.core.help.HelpIds
import com.fgcine.core.storage.ClipNaming
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgSegmented
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.HELP_BACK
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.teleprompter.ui.ConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.abs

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
)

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
    private val thumbs = android.util.LruCache<String, Bitmap>(THUMB_CACHE)

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _items.value = (query(true) + query(false) + privates()).sortedByDescending { it.takenMs }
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
                out += MediaItem(
                    uri = ContentUris.withAppendedId(collection, c.getLong(0)),
                    name = c.getString(1).orEmpty(),
                    isVideo = video,
                    durationMs = if (video) c.getLong(7) else 0L,
                    bytes = c.getLong(2),
                    width = c.getInt(3),
                    height = c.getInt(4),
                    takenMs = c.getLong(5) * 1000,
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
                takenMs = file.lastModified(),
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
                json["imagem"]?.jsonPrimitive?.content?.let { put("Conferência da imagem", it) }
                json["perfil_de_cor"]?.jsonPrimitive?.content?.let { put("Perfil de cor", it) }
                json["caminho"]?.jsonPrimitive?.content?.let { put("Caminho de gravação", it) }
                json["marcadores"]?.toString()?.takeIf { it != "[]" }?.let { put("Marcadores", it.trim('[', ']').replace("\"", "").replace(",", ", ")) }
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

    /** Apaga. Arquivo de outra instalação pede a confirmação do Android. */
    fun delete(item: MediaItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = item.file
            if (file != null) {
                if (file.delete()) {
                    privateMedia.notesOf(file)?.delete()
                    refresh()
                } else {
                    _message.value = "O arquivo privado não pôde ser apagado."
                }
                return@launch
            }
            try {
                if (getApplication<Application>().contentResolver.delete(item.uri, null, null) > 0) refresh()
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 30) {
                    val sender = MediaStore.createDeleteRequest(getApplication<Application>().contentResolver, listOf(item.uri)).intentSender
                    _consent.value = ConsentRequest(sender) { refresh() }
                } else {
                    _message.value = "O Android não deixou apagar este arquivo."
                }
            }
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
                _busy.value = "Confirme no Android para tirar ${waiting.size} arquivo(s) da galeria do celular…"
                val sender = runCatching { MediaStore.createDeleteRequest(getApplication<Application>().contentResolver, waiting.map { it.first.uri }).intentSender }.getOrNull()
                if (sender != null && ask(sender)) {
                    waiting.forEach { (item, copy) ->
                        done++
                        settle(item, copy)
                    }
                } else {
                    // Negado: as cópias privadas são desfeitas e tudo continua como estava.
                    waiting.forEach { it.second?.delete() }
                    failures += "o Android não confirmou, e ${waiting.size} arquivo(s) continuam na galeria do celular"
                }
            }
            _busy.value = null
            refresh()
            _message.value = when {
                failures.isEmpty() -> if (toPrivate) "$done arquivo(s) no álbum privado." else "$done arquivo(s) publicados na galeria do celular."
                done == 0 -> "Nada mudou: ${failures.joinToString("; ").take(300)}."
                else -> "Concluídos $done. Não deu certo: ${failures.joinToString("; ").take(300)}."
            }
        }
    }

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
        const val THUMB_CACHE = 160
    }
}

/**
 * A galeria do FG Cine: álbuns por projeto, fotos e vídeos públicos e privados. Toque abre em tela cheia
 * (pinça e dois toques ampliam, deslizar passa, arrastar para baixo fecha); toque longo abre as opções.
 * @param startAtLatest veio da miniatura da câmera: abre já na captura mais nova, e Voltar retorna à câmera.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    viewModel: GalleryViewModel,
    startAtLatest: Boolean,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onShare: (MediaItem) -> Unit,
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val loads by viewModel.loads.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(GalleryFilter.TUDO) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf<MediaItem?>(null) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var organize by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<MediaItem?>(null) }
    // Veio da miniatura da câmera: enquanto for assim, não há grade por trás, e fechar volta para a câmera.
    var fromCamera by remember { mutableStateOf(startAtLatest) }
    val loadsAtEntry = remember { viewModel.loads.value }
    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(loads) {
        if (fromCamera && viewing == null && loads > loadsAtEntry) {
            if (viewModel.items.value.isNotEmpty()) viewing = 0 else fromCamera = false
        }
    }
    // O aviso de resultado some sozinho; o de andamento fica enquanto durar.
    LaunchedEffect(message, busy) {
        if (message != null && busy == null) {
            delay(MESSAGE_MS)
            viewModel.dismissMessage()
        }
    }
    fun closeViewer() {
        if (fromCamera) onBack() else viewing = null
    }

    fun showGrid() {
        fromCamera = false
        viewing = null
    }
    BackHandler {
        when {
            options != null -> options = null
            organize -> organize = false
            viewing != null -> closeViewer()
            else -> onBack()
        }
    }

    val albums = items.groupBy { it.album }.toSortedMap(compareBy<String> { it != "Geral" }.thenBy { it.lowercase(Locale.ROOT) })
    val shown = items.filter { (album == null || it.album == album) && when (filter) {
        GalleryFilter.TUDO -> true
        GalleryFilter.VIDEOS -> it.isVideo
        GalleryFilter.FOTOS -> !it.isVideo
    } }

    Box(Modifier.fillMaxSize().background(if (fromCamera) Color.Black else FgColors.Surface)) {
        if (!fromCamera) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FgIconButton(FgIcons.Back, HELP_BACK, "Voltar", onBack, size = 40.dp)
                    Text(album ?: "Galeria", style = FgType.Title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (album != null) FgIconButton(FgIcons.Folder, HelpIds.GALLERY_ALBUM, "Organizar álbum", { organize = true }, size = 40.dp)
                    Text("${shown.size}", style = FgType.Secondary, modifier = Modifier.padding(end = 12.dp))
                }
                // Álbuns: um por projeto, mais o Geral.
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AlbumChip("Todos", items.size, album == null) { album = null }
                    albums.forEach { (name, list) -> AlbumChip(name, list.size, album == name) { album = name } }
                }
                FgSegmented(GalleryFilter.entries, { it.label }, { it == filter }, HelpIds.GALLERY_ITEM, { filter = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                AnimatedVisibility(busy != null || message != null) {
                    FgCard(Modifier.padding(horizontal = 16.dp).fgControl(HelpIds.GALLERY_VISIBILITY, pressScale = 0.98f) { viewModel.dismissMessage() }) {
                        Text(busy ?: message.orEmpty(), style = FgType.Body)
                    }
                }
                if (shown.isEmpty() && loads > 0) {
                    Text(
                        if (items.isEmpty()) "Nada por aqui ainda. O que você fotografar e gravar no FG Cine aparece aqui." else "Nada neste álbum com este filtro.",
                        style = FgType.Secondary,
                        modifier = Modifier.padding(24.dp),
                    )
                }
                val days = remember(shown) { shown.groupBy { dayOf(it.takenMs) } }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    days.forEach { (day, list) ->
                        item(key = "dia-$day", span = { GridItemSpan(maxLineSpan) }, contentType = "dia") {
                            Text(dayLabel(day), style = FgType.Label.copy(color = FgColors.TextSecondary, fontSize = 13.sp), modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp))
                        }
                        items(list, key = { it.uri.toString() }, contentType = { "arquivo" }) { item ->
                            Tile(item, viewModel, Modifier.animateItem(), onClick = { viewing = shown.indexOf(item).coerceAtLeast(0) }, onLongClick = { options = item })
                        }
                    }
                }
            }
        }
        viewing?.let { start ->
            Viewer(
                shown,
                start,
                viewModel,
                onClose = { closeViewer() },
                onGrid = if (fromCamera) { { showGrid() } } else null,
                onOptions = { options = it },
                onShare = onShare,
                onVisibility = { item ->
                    // O arquivo muda de lugar: volta para a grade, onde o andamento e o resultado aparecem.
                    showGrid()
                    viewModel.changeVisibility(listOf(item), toPrivate = !item.private)
                },
                onDelete = { confirmDelete = it },
            )
        }
        FgSheet(visible = options != null, onDismiss = { options = null }) {
            options?.let { item ->
                Options(
                    item,
                    viewModel,
                    onOpen = onOpen,
                    onShare = onShare,
                    onVisibility = {
                        options = null
                        showGrid()
                        viewModel.changeVisibility(listOf(item), toPrivate = !item.private)
                    },
                    onDelete = { confirmDelete = item },
                )
            }
        }
        FgSheet(visible = organize, onDismiss = { organize = false }) {
            val inAlbum = items.filter { it.album == album }
            val publicOnes = inAlbum.filter { !it.private }
            val privateOnes = inAlbum.filter { it.private }
            Text("Álbum ${album.orEmpty()}", style = FgType.Title)
            Text("${publicOnes.size} na galeria do celular, ${privateOnes.size} privados. Cada arquivo é copiado, conferido e só então sai da origem.", style = FgType.Secondary)
            FgButton("Tornar privados (${publicOnes.size})", HelpIds.GALLERY_VISIBILITY, { organize = false; viewModel.changeVisibility(publicOnes, toPrivate = true) }, Modifier.fillMaxWidth(), enabled = publicOnes.isNotEmpty() && busy == null)
            FgButton("Publicar na galeria do celular (${privateOnes.size})", HelpIds.GALLERY_VISIBILITY, { organize = false; viewModel.changeVisibility(privateOnes, toPrivate = false) }, Modifier.fillMaxWidth(), enabled = privateOnes.isNotEmpty() && busy == null)
        }
    }
    confirmDelete?.let { item ->
        ConfirmDialog(
            title = "Apagar ${if (item.isVideo) "o vídeo" else "a foto"}?",
            body = "${item.name} sai do celular. Não dá para desfazer.",
            confirm = "Apagar",
            onConfirm = {
                // No visualizador, ele continua aberto e passa para o arquivo seguinte.
                confirmDelete = null
                options = null
                viewModel.delete(item)
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

private const val MESSAGE_MS = 6_000L

private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

private fun dayLabel(epochDay: Long): String {
    val today = LocalDate.now()
    val day = LocalDate.ofEpochDay(epochDay)
    return when (epochDay) {
        today.toEpochDay() -> "Hoje"
        today.toEpochDay() - 1 -> "Ontem"
        else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "d 'de' MMMM" else "d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("pt-BR")))
    }
}

@Composable
private fun AlbumChip(name: String, count: Int, active: Boolean, onClick: () -> Unit) {
    Text(
        "$name  $count",
        style = FgType.Label.copy(fontSize = 14.sp, color = if (active) FgColors.Black else FgColors.TextPrimary),
        modifier = Modifier
            .clip(FgShapes.Small)
            .background(if (active) FgColors.Amber else FgColors.Card)
            .fgControl(HelpIds.GALLERY_ALBUM, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        maxLines = 1,
    )
}

/** Miniatura: toque abre em tela cheia, toque longo abre as opções (no modo ajuda, mostra a ajuda). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(item: MediaItem, viewModel: GalleryViewModel, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cached = remember(item.uri) { viewModel.cachedThumbnail(item) }
    val bitmap by produceState(cached, item.uri) { if (value == null) value = viewModel.thumbnail(item) }
    // A que já estava na memória aparece na hora; a que acabou de ser lida entra suave.
    val alpha by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(if (cached != null) 0 else 260), label = "miniatura")
    val helpMode = LocalHelpMode.current
    val requestHelp = LocalHelpRequest.current
    Box(
        modifier
            .aspectRatio(1f)
            .clip(FgShapes.Medium)
            .background(FgColors.Card)
            .combinedClickable(
                onClick = { if (helpMode) requestHelp(HelpIds.GALLERY_VIEWER) else onClick() },
                onLongClick = onLongClick,
            ),
    ) {
        bitmap?.let { thumb ->
            val image = remember(thumb) { thumb.asImageBitmap() }
            Image(image, item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha })
        }
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(6.dp).clip(FgShapes.Small).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(FgIcons.Play, null, tint = Color.White, modifier = Modifier.size(10.dp))
                Text(duration(item.durationMs), style = FgType.Mono.copy(color = Color.White, fontSize = 11.sp))
            }
        }
        if (item.private) {
            Icon(FgIcons.Lock, "Privado", tint = FgColors.Amber, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(14.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Visualizador em tela cheia

private const val MAX_SCALE = 8f
private const val DOUBLE_TAP_SCALE = 2.5f
private const val ZOOMED_FROM = 1.02f
private const val BASE_SIDE = 2048
private const val DETAIL_SIDE = 4096
private const val DETAIL_FROM_SCALE = 1.4f
private val PULL_CLOSE = 110.dp
private const val PULL_VELOCITY = 1_800f
private const val CHROME_HIDE_MS = 3_500L

/** O zoom de uma foto: quanto está ampliada e para onde foi arrastada. */
private class ZoomState {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    /** O espaço da tela e o tamanho da imagem, para o arrasto parar na borda da foto. */
    var box by mutableStateOf(IntSize.Zero)
    var content by mutableStateOf(androidx.compose.ui.geometry.Size.Zero)

    val zoomed: Boolean get() = scale > ZOOMED_FROM

    /** A imagem ajustada à tela, sem zoom. */
    private fun fitted(): androidx.compose.ui.geometry.Size {
        val w = box.width.toFloat()
        val h = box.height.toFloat()
        if (content.width <= 0f || content.height <= 0f || w <= 0f || h <= 0f) return androidx.compose.ui.geometry.Size(w, h)
        val fit = minOf(w / content.width, h / content.height)
        return androidx.compose.ui.geometry.Size(content.width * fit, content.height * fit)
    }

    private fun limit(forScale: Float): Offset {
        val image = fitted()
        return Offset(maxOf(0f, (image.width * forScale - box.width) / 2f), maxOf(0f, (image.height * forScale - box.height) / 2f))
    }

    private fun clamp(value: Offset, forScale: Float): Offset {
        val max = limit(forScale)
        return Offset(value.x.coerceIn(-max.x, max.x), value.y.coerceIn(-max.y, max.y))
    }

    /** Dá para arrastar a foto para esse lado, ou ela já está na borda (aí quem anda é a página)? */
    fun canPan(dx: Float): Boolean {
        val max = limit(scale).x
        return if (dx > 0f) offset.x < max - 1f else offset.x > -max + 1f
    }

    /** Amplia em torno de um ponto da tela (o meio dos dedos) e arrasta junto. */
    fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val next = (scale * zoom).coerceIn(1f, MAX_SCALE)
        val around = centroid - Offset(box.width / 2f, box.height / 2f)
        offset = clamp((offset - around) * (next / scale) + around + pan, next)
        scale = next
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    /** Dois toques: amplia no ponto tocado, ou volta ao tamanho da tela. */
    suspend fun toggle(point: Offset) {
        val fromScale = scale
        val fromOffset = offset
        val toScale = if (zoomed) 1f else DOUBLE_TAP_SCALE
        val around = point - Offset(box.width / 2f, box.height / 2f)
        val toOffset = if (toScale == 1f) Offset.Zero else clamp((fromOffset - around) * (toScale / fromScale) + around, toScale)
        animate(0f, 1f, animationSpec = tween(220)) { t, _ ->
            scale = fromScale + (toScale - fromScale) * t
            offset = Offset(fromOffset.x + (toOffset.x - fromOffset.x) * t, fromOffset.y + (toOffset.y - fromOffset.y) * t)
        }
    }
}

/** O vídeo da página atual: o tocador fica na página e os controles ficam na barra de baixo. */
private class VideoControl {
    /** Já saiu do cartaz (a pessoa mandou tocar). */
    var started by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var error by mutableStateOf<String?>(null)
    var view: VideoView? = null
    var player: MediaPlayer? = null

    /** Depois de arrastar a barra, a leitura da posição espera o tocador chegar lá. */
    var seekingUntil = 0L

    fun toggle() {
        val video = view
        when {
            !started -> started = true
            video == null || !ready -> Unit
            playing -> {
                runCatching { video.pause() }
                playing = false
            }
            else -> {
                if (ended) seekTo(0f)
                runCatching { video.start() }
                ended = false
                playing = true
            }
        }
    }

    fun seekTo(fraction: Float) {
        if (!ready || durationMs <= 0) return
        val target = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        positionMs = target
        ended = false
        seekingUntil = android.os.SystemClock.elapsedRealtime() + 400
        // No ponto exato, não no quadro-chave mais próximo: senão a barra "pula" de segundo em segundo.
        runCatching { player?.seekTo(target, MediaPlayer.SEEK_CLOSEST) }.onFailure { runCatching { view?.seekTo(target.toInt()) } }
    }

    /** Volta ao cartaz: ao trocar de página ou sair do app. */
    fun reset() {
        runCatching { view?.stopPlayback() }
        started = false
        ready = false
        playing = false
        ended = false
        positionMs = 0
        error = null
    }
}

private enum class Gesture { UNDECIDED, ZOOM, PULL, PAGER }

/**
 * Os gestos de uma página. Decide no começo de quem é o movimento: dois dedos, ou um dedo com a foto
 * ampliada, mexem na foto; um dedo para baixo sem zoom puxa para fechar; o resto é da troca de página
 * (inclusive arrastar para o lado com a foto já na borda).
 */
private suspend fun PointerInputScope.zoomAndPull(zoom: ZoomState, zoomable: Boolean, onPull: (Float) -> Unit, onPullEnd: (Float) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var gesture = Gesture.UNDECIDED
        var travelled = Offset.Zero
        var pulled = 0f
        val tracker = VelocityTracker()
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            val pan = event.calculatePan()
            if (zoomable && fingers >= 2 && gesture != Gesture.PULL) gesture = Gesture.ZOOM
            if (gesture == Gesture.UNDECIDED && fingers == 1) {
                travelled += pan
                if (travelled.getDistance() > viewConfiguration.touchSlop) {
                    val sideways = abs(travelled.x) > abs(travelled.y)
                    gesture = when {
                        zoom.zoomed && (!sideways || zoom.canPan(travelled.x)) -> Gesture.ZOOM
                        zoom.zoomed -> Gesture.PAGER
                        !sideways && travelled.y > 0f -> Gesture.PULL
                        else -> Gesture.PAGER
                    }
                }
            }
            when (gesture) {
                Gesture.ZOOM -> {
                    val centroid = event.calculateCentroid(useCurrent = false)
                    if (centroid.isSpecified) zoom.transform(centroid, pan, if (fingers >= 2) event.calculateZoom() else 1f)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                Gesture.PULL -> {
                    pulled += pan.y
                    event.changes.firstOrNull { it.pressed }?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                    onPull(pulled)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                else -> Unit
            }
        } while (event.changes.any { it.pressed })
        if (gesture == Gesture.PULL) onPullEnd(tracker.calculateVelocity().y)
        if (gesture == Gesture.ZOOM && !zoom.zoomed) zoom.reset()
    }
}

/**
 * Tela cheia. Deslizar para os lados passa; pinça e dois toques ampliam a foto; um toque esconde ou mostra
 * os botões; arrastar para baixo fecha; toque longo abre as opções.
 * @param onGrid mostra a grade da galeria (só quando o visualizador foi aberto direto da câmera).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Viewer(
    list: List<MediaItem>,
    start: Int,
    viewModel: GalleryViewModel,
    onClose: () -> Unit,
    onGrid: (() -> Unit)?,
    onOptions: (MediaItem) -> Unit,
    onShare: (MediaItem) -> Unit,
    onVisibility: (MediaItem) -> Unit,
    onDelete: (MediaItem) -> Unit,
) {
    if (list.isEmpty()) {
        // O último arquivo saiu (apagado ou movido): fecha.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, list.lastIndex)) { list.size }
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var pull by remember { mutableFloatStateOf(0f) }
    var video by remember { mutableStateOf<VideoControl?>(null) }
    // Um vídeo tocando esconde os botões sozinho depois de uns segundos; um toque traz de volta.
    val autoHide = video?.playing == true
    LaunchedEffect(autoHide, chrome) {
        if (autoHide && chrome) {
            delay(CHROME_HIDE_MS)
            chrome = false
        }
    }
    val closeDistance = with(LocalDensity.current) { PULL_CLOSE.toPx() }
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(appear, enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.96f), exit = fadeOut() + scaleOut()) {
        // Puxando para baixo, o fundo clareia e a imagem encolhe um pouco: dá para ver que vai fechar.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1f - (pull / (closeDistance * 3f)).coerceIn(0f, 0.6f)))) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize().graphicsLayer {
                    translationY = pull
                    val shrink = 1f - (pull / (closeDistance * 8f)).coerceIn(0f, 0.2f)
                    scaleX = shrink
                    scaleY = shrink
                },
                key = { list[it].uri.toString() },
                pageSpacing = 16.dp,
            ) { page ->
                MediaPage(
                    list[page],
                    viewModel,
                    active = pager.currentPage == page,
                    chrome = chrome,
                    onTap = { chrome = !chrome },
                    onLongPress = { onOptions(list[page]) },
                    onPull = { pull = it.coerceAtLeast(0f) },
                    onPullEnd = { velocity ->
                        if (pull > closeDistance || velocity > PULL_VELOCITY) {
                            onClose()
                        } else {
                            scope.launch { animate(pull, 0f) { value, _ -> pull = value } }
                        }
                    },
                    onVideo = { video = it },
                )
            }
            val current = list.getOrNull(pager.currentPage)
            val bars = chrome && pull == 0f && current != null
            AnimatedVisibility(bars, modifier = Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FgIconButton(FgIcons.Back, HELP_BACK, "Voltar", onClose, size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(current?.name.orEmpty(), style = FgType.Secondary.copy(color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${pager.currentPage + 1} de ${list.size}" + (current?.let { " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.takenMs)) } ?: ""),
                            style = FgType.Caption.copy(color = Color(0xCCFFFFFF), letterSpacing = 0.sp),
                            maxLines = 1,
                        )
                    }
                    if (current?.private == true) Icon(FgIcons.Lock, "Privado", tint = FgColors.Amber, modifier = Modifier.size(18.dp))
                    if (onGrid != null) FgIconButton(FgIcons.Grid, HelpIds.GALLERY_ALBUM, "Ver a galeria toda", onGrid, size = 40.dp)
                }
            }
            AnimatedVisibility(bars, modifier = Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000), Color(0xF2000000))))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val playing = video
                    if (current?.isVideo == true && playing != null && playing.started && playing.error == null) {
                        Row(
                            Modifier.clip(FgShapes.Medium).background(Color(0xB3000000)).padding(horizontal = 12.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(duration(playing.positionMs), style = FgType.Mono.copy(color = Color.White, fontSize = 12.sp))
                            FgSlider(
                                if (playing.durationMs > 0) playing.positionMs.toFloat() / playing.durationMs else 0f,
                                0f..1f,
                                HelpIds.GALLERY_VIDEO,
                                { fraction -> playing.seekTo(fraction) },
                                Modifier.weight(1f),
                            )
                            Text(duration(playing.durationMs), style = FgType.Mono.copy(color = Color.White, fontSize = 12.sp))
                        }
                    }
                    if (current != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            ViewerAction(FgIcons.Share, "Compartilhar", HelpIds.GALLERY_SHARE) { onShare(current) }
                            ViewerAction(FgIcons.Lock, if (current.private) "Publicar" else "Privado", HelpIds.GALLERY_VISIBILITY) { onVisibility(current) }
                            ViewerAction(FgIcons.Trash, "Apagar", HelpIds.GALLERY_DELETE, FgColors.RecRed) { onDelete(current) }
                            ViewerAction(FgIcons.Info, "Detalhes", HelpIds.GALLERY_VIEWER) { onOptions(current) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, helpId: String, tint: Color = Color.White, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(FgShapes.Medium)
            .semantics { contentDescription = label }
            .fgControl(helpId, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, style = FgType.Caption.copy(color = tint, letterSpacing = 0.sp), maxLines = 1)
    }
}

/** Uma página do visualizador: a foto (com zoom) ou o vídeo, e os gestos em cima. */
@Composable
private fun MediaPage(
    item: MediaItem,
    viewModel: GalleryViewModel,
    active: Boolean,
    chrome: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onPull: (Float) -> Unit,
    onPullEnd: (Float) -> Unit,
    onVideo: (VideoControl?) -> Unit,
) {
    val zoom = remember(item.uri) { ZoomState() }
    val control = remember(item.uri) { if (item.isVideo) VideoControl() else null }
    val scope = rememberCoroutineScope()
    val helpMode = LocalHelpMode.current
    val requestHelp = LocalHelpRequest.current
    // Só a página na tela toca e fica ampliada: ao sair dela, o vídeo volta ao cartaz e a foto ao tamanho da tela.
    LaunchedEffect(active) {
        if (active) {
            onVideo(control)
        } else {
            zoom.reset()
            control?.reset()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { zoom.box = it }
            .pointerInput(item.isVideo, helpMode) {
                detectTapGestures(
                    onTap = { if (helpMode) requestHelp(if (item.isVideo) HelpIds.GALLERY_VIDEO else HelpIds.GALLERY_VIEWER) else onTap() },
                    onLongPress = { onLongPress() },
                    // Sem zoom no vídeo, o toque responde na hora (não espera para ver se vem um segundo).
                    onDoubleTap = if (item.isVideo) null else { point -> scope.launch { zoom.toggle(point) } },
                )
            }
            .pointerInput(item.isVideo) { zoomAndPull(zoom, zoomable = !item.isVideo, onPull, onPullEnd) },
        contentAlignment = Alignment.Center,
    ) {
        if (control != null) VideoPage(item, viewModel, active, control, chrome) else PhotoPage(item, viewModel, zoom)
    }
}

@Composable
private fun PhotoPage(item: MediaItem, viewModel: GalleryViewModel, zoom: ZoomState) {
    // A miniatura da grade aparece na hora, enquanto a foto do tamanho da tela é lida.
    val base by produceState(viewModel.cachedThumbnail(item), item.uri) { viewModel.photo(item, BASE_SIDE)?.let { value = it } }
    // Ampliada, a foto é relida com mais detalhe: a do tamanho da tela ficaria borrada.
    var detail by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    val wantsDetail = zoom.scale > DETAIL_FROM_SCALE
    LaunchedEffect(item.uri, wantsDetail) {
        if (wantsDetail && detail == null) detail = viewModel.photo(item, DETAIL_SIDE)
    }
    val bitmap = detail ?: base ?: return
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    SideEffect { zoom.content = androidx.compose.ui.geometry.Size(bitmap.width.toFloat(), bitmap.height.toFloat()) }
    Image(
        image,
        item.name,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.offset.x
            translationY = zoom.offset.y
        },
    )
}

/** O cartaz do vídeo: um quadro dele, parado. */
@Composable
private fun Poster(item: MediaItem, viewModel: GalleryViewModel) {
    val bitmap by produceState(viewModel.cachedThumbnail(item), item.uri) { viewModel.thumbnail(item, 720)?.let { value = it } }
    bitmap?.let { poster ->
        val image = remember(poster) { poster.asImageBitmap() }
        Image(image, item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/**
 * O vídeo toca dentro do app. Começa parado, no cartaz; o botão do meio toca e pausa, e a barra de tempo
 * fica com os outros botões, embaixo.
 */
@Composable
private fun VideoPage(item: MediaItem, viewModel: GalleryViewModel, active: Boolean, control: VideoControl, chrome: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, control) {
        // Ao sair do app, o vídeo volta ao cartaz: o sistema solta o tocador de qualquer jeito.
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) control.reset() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            control.reset()
        }
    }
    if (control.started && active) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                VideoView(context).apply {
                    setOnPreparedListener { player ->
                        control.player = player
                        control.durationMs = player.duration.toLong().coerceAtLeast(0L)
                        control.ready = true
                        start()
                        control.playing = true
                    }
                    setOnCompletionListener {
                        control.playing = false
                        control.ended = true
                        control.positionMs = control.durationMs
                    }
                    // Devolver verdadeiro evita a janela de erro do sistema: o aviso é o do app.
                    setOnErrorListener { _, _, _ ->
                        control.playing = false
                        control.error = "Este vídeo não pôde ser tocado aqui. Em Detalhes, tente \"Outro app\"."
                        true
                    }
                    setVideoURI(item.uri)
                    control.view = this
                }
            },
            onRelease = { view ->
                runCatching { view.stopPlayback() }
                if (control.view === view) {
                    control.view = null
                    control.player = null
                }
            },
        )
        // A posição para a barra de tempo, e a tela acesa enquanto toca.
        val screen = LocalView.current
        DisposableEffect(control.playing) {
            screen.keepScreenOn = control.playing
            onDispose { screen.keepScreenOn = false }
        }
        LaunchedEffect(control.playing) {
            while (control.playing) {
                if (android.os.SystemClock.elapsedRealtime() > control.seekingUntil) {
                    runCatching { control.view?.currentPosition?.let { control.positionMs = it.toLong() } }
                }
                delay(200)
            }
        }
    } else {
        Poster(item, viewModel)
    }
    val error = control.error
    when {
        error != null -> Text(
            error,
            style = FgType.Body.copy(color = Color.White),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(32.dp).clip(FgShapes.Medium).background(Color(0xCC000000)).padding(16.dp),
        )
        control.started && !control.ready -> CircularProgressIndicator(color = FgColors.Amber, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
        else -> AnimatedVisibility(!control.playing || chrome, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Color(0x99000000))
                    .semantics { contentDescription = if (control.playing) "Pausar" else "Tocar" }
                    .fgControl(HelpIds.GALLERY_VIDEO) { control.toggle() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (control.playing) FgIcons.Pause else FgIcons.Play, null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    }
}

/** As opções do arquivo: ações no alto (sempre visíveis), informações embaixo. Rola se faltar espaço. */
@Composable
private fun Options(item: MediaItem, viewModel: GalleryViewModel, onOpen: (MediaItem) -> Unit, onShare: (MediaItem) -> Unit, onVisibility: () -> Unit, onDelete: () -> Unit) {
    val notes by produceState(emptyMap<String, String>(), item.uri) { value = viewModel.clipNotes(item) }
    Text(item.name, style = FgType.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FgButton("Compartilhar", HelpIds.GALLERY_SHARE, { onShare(item) }, Modifier.weight(1f), FgButtonStyle.PRIMARY, FgIcons.Share)
        FgButton("Outro app", HelpIds.GALLERY_ITEM, { onOpen(item) }, Modifier.weight(1f), icon = FgIcons.Play)
    }
    FgButton(if (item.private) "Publicar na galeria do celular" else "Tornar privado", HelpIds.GALLERY_VISIBILITY, onVisibility, Modifier.fillMaxWidth(), icon = FgIcons.Lock)
    FgButton("Apagar", HelpIds.GALLERY_DELETE, onDelete, Modifier.fillMaxWidth(), FgButtonStyle.DANGER, FgIcons.Trash)
    FgCard {
        Info("Onde está", if (item.private) "Álbum privado do FG Cine" else "Galeria do celular e FG Cine")
        Info("Álbum", item.album)
        Info("Data", DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.takenMs)))
        if (item.width > 0) Info("Tamanho da imagem", "${item.width} × ${item.height}")
        if (item.isVideo) Info("Duração", duration(item.durationMs))
        Info("Arquivo", "%.1f MB".format(Locale.ROOT, item.bytes / 1e6))
        notes.forEach { (k, v) -> Info(k, v) }
    }
}

@Composable
private fun Info(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = FgType.Secondary, modifier = Modifier.weight(0.45f))
        Text(value, style = FgType.Body, modifier = Modifier.weight(0.55f))
    }
}

private fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}
