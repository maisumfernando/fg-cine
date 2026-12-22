package com.fgcine.app.gallery

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgAsk
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgEmpty
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgSegmented
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgSpace
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.HELP_BACK
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.fadingEdges
import com.fgcine.designsystem.fgControl
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A galeria do FG Cine. O título escolhe o álbum e o trilho escolhe o tipo: um filtro em cada lugar, sem dois iguais
 * brigando. Toque abre em tela cheia; segurar começa a escolher vários.
 * @param newest a captura que a miniatura da câmera mostra. Ela pode mudar com a galeria aberta: uma foto ainda estava
 * sendo montada.
 * @param startAtNewest veio da miniatura da câmera: abre já nessa captura, e Voltar retorna à câmera.
 */
@Composable
fun GalleryScreen(viewModel: GalleryViewModel, newest: Uri?, startAtNewest: Boolean, onBack: () -> Unit, onOpen: (MediaItem) -> Unit, onShare: (List<MediaItem>) -> Unit) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val loads by viewModel.loads.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(GalleryFilter.TUDO) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var albumsOpen by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<MediaItem?>(null) }
    var erasing by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    // Veio da miniatura da câmera: enquanto for assim, não há grade por trás, e fechar volta para a câmera.
    var fromCamera by remember { mutableStateOf(startAtNewest) }
    val loadsAtEntry = remember { viewModel.loads.value }
    LaunchedEffect(newest) { viewModel.refresh() }
    LaunchedEffect(loads) {
        if (fromCamera && viewing == null && loads > loadsAtEntry) {
            val list = viewModel.items.value
            if (list.isNotEmpty()) viewing = list.indexOfFirst { it.isAt(newest) }.coerceAtLeast(0) else fromCamera = false
        }
    }
    // O aviso de resultado some sozinho; o de andamento fica enquanto durar.
    LaunchedEffect(message, busy) {
        if (message != null && busy == null) {
            delay(MESSAGE_MS)
            viewModel.dismissMessage()
        }
    }

    val shown = remember(items, album, filter) {
        items.filter { (album == null || it.album == album) && (filter == GalleryFilter.TUDO || it.isVideo == (filter == GalleryFilter.VIDEOS)) }
    }
    val selection = chosen?.let { keys -> shown.filter { it.uri.toString() in keys } }
    // O álbum esvaziou (tudo apagado ou movido): volta para todos em vez de mostrar uma tela vazia sem saída.
    LaunchedEffect(items, album) { if (album != null && items.none { it.album == album }) album = null }

    fun closeViewer() {
        if (fromCamera) onBack() else viewing = null
    }

    fun showGrid() {
        fromCamera = false
        viewing = null
    }

    fun move(targets: List<MediaItem>) {
        // Os arquivos mudam de lugar: o andamento e o resultado aparecem na grade.
        showGrid()
        chosen = null
        val toPrivate = targets.any { !it.private }
        viewModel.changeVisibility(targets.filter { it.private != toPrivate }, toPrivate)
    }
    BackHandler {
        when {
            erasing.isNotEmpty() -> erasing = emptyList()
            details != null -> details = null
            albumsOpen -> albumsOpen = false
            chosen != null -> chosen = null
            else -> onBack()
        }
    }

    Box(Modifier.fillMaxSize().background(if (fromCamera) Color.Black else FgColors.Surface)) {
        if (!fromCamera) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                if (selection == null) {
                    GridBar(album, shown.size, onBack) { albumsOpen = true }
                } else {
                    SelectionBar(selection.size, shown.size, onClose = { chosen = null }) {
                        chosen = if (selection.size == shown.size) emptySet() else shown.map { it.uri.toString() }.toSet()
                    }
                }
                FgSegmented(GalleryFilter.entries, { it.label }, { it == filter }, HelpIds.GALLERY_ITEM, { filter = it }, Modifier.padding(horizontal = FgSpace.Page, vertical = 4.dp))
                AnimatedVisibility(busy != null || message != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    FgCard(Modifier.padding(horizontal = FgSpace.Page, vertical = 6.dp).fgControl(HelpIds.GALLERY_VISIBILITY, pressScale = 0.98f) { viewModel.dismissMessage() }) {
                        Text(busy ?: message.orEmpty(), style = FgType.Body, modifier = Modifier.padding(vertical = 6.dp))
                    }
                }
                Box(Modifier.weight(1f)) {
                    // A grade vazia ficaria por cima do aviso e tomaria o toque do botão dele.
                    when {
                        shown.isNotEmpty() -> Grid(shown, viewModel, chosen, bottomSpace = if (selection != null) 84f else 0f, onOpen = { viewing = it }) { chosen = it }
                        loads == loadsAtEntry -> Unit
                        items.isEmpty() -> FgEmpty(FgIcons.Camera, "Nenhuma captura ainda", "As fotos e os vídeos que você fizer com o FG Cine aparecem aqui.") { FgButton("Abrir a câmera", HelpIds.GENERAL_BACK, onBack) }
                        else -> FgEmpty(FgIcons.Gallery, if (filter == GalleryFilter.VIDEOS) "Nenhum vídeo aqui" else "Nenhuma foto aqui", "Escolha “Tudo” para ver o resto${if (album != null) " deste álbum" else ""}.")
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        selection != null, Modifier.align(Alignment.BottomCenter),
                        enter = slideInVertically(FgMotion.sheetOffset) { it } + fadeIn(), exit = slideOutVertically(FgMotion.sheetOffset) { it } + fadeOut(),
                    ) {
                        Column(Modifier.fillMaxWidth().background(FgColors.Card).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = FgSpace.Page, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            MediaActions(selection.orEmpty(), onShare, ::move, { erasing = it }, onDetails = null)
                        }
                    }
                }
            }
        }
        viewing?.let { start ->
            Viewer(
                shown, start, viewModel,
                follow = if (fromCamera) newest else null,
                onClose = { closeViewer() },
                onGrid = if (fromCamera) { { showGrid() } } else null,
                onOptions = { details = it },
                onShare = onShare,
                onVisibility = ::move,
                onDelete = { erasing = it },
                message = message,
                onMessageRead = viewModel::dismissMessage,
                covered = erasing.isNotEmpty() || details != null,
            )
        }
        FgSheet(albumsOpen, { albumsOpen = false }, title = "Álbuns") {
            val albums = items.groupBy { it.album }.toSortedMap(compareBy<String> { it != "Geral" }.thenBy { it.lowercase(Locale.ROOT) })
            FgCard {
                FgListRow("Todos", HelpIds.GALLERY_ALBUM, { album = null; albumsOpen = false }, icon = FgIcons.Gallery, value = "${items.size}", chevron = false, tint = if (album == null) FgColors.Amber else FgColors.TextPrimary)
                albums.forEach { (name, list) ->
                    FgDivider()
                    val hidden = list.count { it.private }
                    FgListRow(
                        name, HelpIds.GALLERY_ALBUM, { album = name; albumsOpen = false }, icon = FgIcons.Folder, value = "${list.size}", chevron = false,
                        subtitle = if (hidden == 0) null else if (hidden == list.size) "Tudo privado" else "$hidden ${if (hidden == 1) "privado" else "privados"}",
                        tint = if (album == name) FgColors.Amber else FgColors.TextPrimary,
                    )
                }
            }
            Text("Cada projeto escolhido nos ajustes da câmera vira um álbum.", style = FgType.Secondary)
        }
        FgSheet(details != null, { details = null }, title = "Detalhes") { details?.let { Details(it, viewModel, onOpen) } }
        val count = erasing.size
        FgAsk(
            count > 0,
            title = if (count == 1) (if (erasing[0].isVideo) "Apagar este vídeo?" else "Apagar esta foto?") else "Apagar $count arquivos?",
            body = "Não dá para desfazer.",
            confirm = "Apagar",
            onConfirm = {
                viewModel.delete(erasing)
                erasing = emptyList()
                details = null
                chosen = null
            },
            onDismiss = { erasing = emptyList() }, helpId = HelpIds.GALLERY_DELETE, danger = true,
        )
    }
}

/** O título é o álbum em vista, e tocar nele troca de álbum. */
@Composable
private fun GridBar(album: String?, count: Int, onBack: () -> Unit, onAlbums: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = FgSpace.Page - 12.dp), verticalAlignment = Alignment.CenterVertically) {
        FgIconButton(FgIcons.Back, HELP_BACK, "Voltar", onBack, ignoresHelpMode = true)
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fgControl(HelpIds.GALLERY_ALBUM, label = "Trocar de álbum", onClick = onAlbums).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(album ?: "Galeria", style = FgType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { heading() })
                Icon(FgIcons.ChevronDown, null, tint = FgColors.TextSecondary, modifier = Modifier.size(20.dp))
            }
            Text(if (count == 1) "1 arquivo" else "$count arquivos", style = FgType.Secondary, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun SelectionBar(count: Int, total: Int, onClose: () -> Unit, onAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = FgSpace.Page - 12.dp), verticalAlignment = Alignment.CenterVertically) {
        FgIconButton(FgIcons.Close, HELP_BACK, "Parar de escolher", onClose, ignoresHelpMode = true)
        Text(if (count == 0) "Escolha os arquivos" else if (count == 1) "1 escolhido" else "$count escolhidos", style = FgType.Title, modifier = Modifier.weight(1f).padding(horizontal = 4.dp), maxLines = 1)
        FgButton(if (count == total) "Nenhum" else "Todos", HelpIds.GALLERY_ITEM, onAll, style = com.fgcine.designsystem.FgButtonStyle.QUIET, compact = true)
    }
}

@Composable
private fun Grid(shown: List<MediaItem>, viewModel: GalleryViewModel, chosen: Set<String>?, bottomSpace: Float, onOpen: (Int) -> Unit, onChoose: (Set<String>?) -> Unit) {
    val days = remember(shown) { shown.withIndex().groupBy { dayOf(it.value.takenMs) } }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        contentPadding = PaddingValues(start = FgSpace.Page, end = FgSpace.Page, top = 4.dp, bottom = bottom + 16.dp + bottomSpace.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize().fadingEdges(top = 8.dp),
    ) {
        days.forEach { (day, list) ->
            item(key = "dia-$day", span = { GridItemSpan(maxLineSpan) }, contentType = "dia") {
                Text(dayLabel(day), style = FgType.Section, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp).semantics { heading() })
            }
            items(list, key = { it.value.uri.toString() }, contentType = { "arquivo" }) { (index, item) ->
                val key = item.uri.toString()
                Thumb(
                    item, viewModel, picked = chosen?.contains(key), Modifier.animateItem(),
                    onClick = { if (chosen == null) onOpen(index) else onChoose(if (key in chosen) chosen - key else chosen + key) },
                    onLongClick = { onChoose((chosen ?: emptySet()) + key) },
                )
            }
        }
    }
}

/** @param picked nulo fora da escolha; dentro dela, se este está entre os escolhidos. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumb(item: MediaItem, viewModel: GalleryViewModel, picked: Boolean?, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val cached = remember(item.uri) { viewModel.cachedThumbnail(item) }
    val bitmap by produceState(cached, item.uri) { if (value == null) value = viewModel.thumbnail(item) }
    // A que já estava na memória aparece na hora; a que acabou de ser lida entra suave.
    val alpha by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(if (cached != null) 0 else 260), label = "miniatura")
    val inset by animateDpAsState(if (picked == true) 7.dp else 0.dp, FgMotion.snappy(), label = "escolhido")
    val helpMode = LocalHelpMode.current
    val requestHelp = LocalHelpRequest.current
    Box(
        modifier
            .aspectRatio(1f)
            .semantics {
                contentDescription = "${if (item.isVideo) "Vídeo" else "Foto"} de ${whenTaken(item.takenMs)}"
                if (picked != null) selected = picked
            }
            .combinedClickable(
                onClick = { if (helpMode) requestHelp(HelpIds.GALLERY_VIEWER) else onClick() },
                onLongClick = onLongClick,
            )
            .background(if (picked == true) FgColors.AmberSoft else Color.Transparent, FgShapes.Small)
            // A mola passa um pouco do ponto ao voltar, e uma margem negativa derruba o app.
            .padding(inset.coerceAtLeast(0.dp))
            .clip(FgShapes.Small)
            .background(FgColors.Card),
    ) {
        bitmap?.let { thumb ->
            val image = remember(thumb) { thumb.asImageBitmap() }
            Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha })
        }
        if (item.isVideo || item.private) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xA6000000)))).padding(start = 7.dp, end = 7.dp, top = 14.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.private) Icon(FgIcons.Lock, "Privado", tint = Color.White, modifier = Modifier.size(12.dp))
                Box(Modifier.weight(1f))
                if (item.isVideo) Text(duration(item.durationMs), style = FgType.Tiny.copy(color = Color.White), maxLines = 1)
            }
        }
        if (picked != null) {
            val fill by animateColorAsState(if (picked) FgColors.Amber else Color(0x66000000), FgMotion.fade(), label = "marca")
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(if (picked) fill else Color.White.copy(alpha = 0.85f)).padding(if (picked) 0.dp else 1.5.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
                if (picked) Icon(FgIcons.Check, null, tint = FgColors.Black, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** O que se sabe do arquivo. */
@Composable
private fun Details(item: MediaItem, viewModel: GalleryViewModel, onOpen: (MediaItem) -> Unit) {
    val notes by produceState(emptyMap<String, String>(), item.uri) { value = viewModel.clipNotes(item) }
    FgCard {
        val lines = buildList {
            // O nome do arquivo é uma palavra só: sem um lugar para quebrar, ele partiria no meio de um pedaço.
            add("Nome" to item.name.replace("_", "_\u200B"))
            add("Data" to whenTaken(item.takenMs))
            if (item.width > 0) add("Imagem" to "${item.width} × ${item.height}")
            if (item.isVideo) add("Duração" to duration(item.durationMs))
            add("Tamanho" to sizeText(item.bytes))
            add("Álbum" to item.album)
            add("Onde está" to if (item.private) "Só no FG Cine" else "Galeria do celular")
            addAll(notes.toList())
        }
        lines.forEachIndexed { index, (title, value) ->
            if (index > 0) FgDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = FgType.Body.copy(color = FgColors.TextSecondary), modifier = Modifier.weight(0.32f))
                Text(value, style = FgType.Body, modifier = Modifier.weight(0.68f))
            }
        }
    }
    FgButton("Abrir em outro app", HelpIds.GALLERY_ITEM, { onOpen(item) }, Modifier.fillMaxWidth(), icon = FgIcons.OpenWith)
}

internal fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(Locale.ROOT, bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(Locale.ROOT, bytes / 1e6)
    else -> "${(bytes / 1_000).coerceAtLeast(1)} KB"
}.replace('.', ',')

private val PT = Locale.forLanguageTag("pt-BR")
private const val MESSAGE_MS = 6_000L

private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

private fun dayLabel(epochDay: Long): String {
    val today = LocalDate.now()
    val day = LocalDate.ofEpochDay(epochDay)
    return when (epochDay) {
        today.toEpochDay() -> "Hoje"
        today.toEpochDay() - 1 -> "Ontem"
        else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "d 'de' MMMM" else "d 'de' MMMM 'de' yyyy", PT))
    }
}

/** "Hoje, 14:32", "Ontem, 9:05", "3 de dezembro, 18:20". */
internal fun whenTaken(ms: Long): String {
    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
    return "${dayLabel(at.toLocalDate().toEpochDay())}, ${at.format(DateTimeFormatter.ofPattern("H:mm", PT))}"
}
