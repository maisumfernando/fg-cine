package com.fgcine.feature.teleprompter.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgAsk
import com.fgcine.designsystem.FgBadge
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgChip
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgEmpty
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgPage
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgSpace
import com.fgcine.designsystem.FgTextField
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fadingEdges
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.engine.ScriptParser
import com.fgcine.feature.teleprompter.library.ScriptDoc
import java.text.DateFormat
import java.util.Date
import kotlin.math.ceil

private const val ALL = "Todos"
private const val FAVORITES = "Favoritos"
private val IMPORTABLE = arrayOf("text/*", "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream")

/**
 * Os roteiros guardados no celular.
 * @param onUse o roteiro foi escolhido: volta para a câmera no modo teleprompter.
 * @param onEdit abre o editor (nulo é um roteiro novo).
 */
@Composable
fun ScriptLibraryScreen(viewModel: TeleprompterViewModel, onBack: () -> Unit, onUse: () -> Unit, onEdit: (ScriptDoc?) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf(ALL) }
    var erasing by remember { mutableStateOf<ScriptDoc?>(null) }
    var options by remember { mutableStateOf<ScriptDoc?>(null) }
    var adding by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            viewModel.import(uri) { doc ->
                importing = false
                if (doc != null) onUse()
            }
        }
    }
    BackHandler { if (erasing != null) erasing = null else if (options != null) options = null else if (adding) adding = false else onBack() }
    // Ao abrir, relê a pasta: um roteiro pode ter chegado por compartilhamento enquanto a tela estava fechada.
    LaunchedEffect(Unit) { viewModel.refreshScripts() }

    val folders = listOf(ALL, FAVORITES) + state.scripts.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
    LaunchedEffect(folders) { if (folder !in folders) folder = ALL }
    val shown = state.scripts.filter { doc ->
        val inFolder = when (folder) {
            ALL -> true
            FAVORITES -> doc.favorite
            else -> doc.folder == folder
        }
        inFolder && (query.isBlank() || doc.title.contains(query, ignoreCase = true) || doc.text.contains(query, ignoreCase = true))
    }

    Box(Modifier.fillMaxSize()) {
        FgPage("Roteiros", onBack, action = { FgIconButton(FgIcons.Plus, HelpIds.SCRIPT_NEW, "Adicionar roteiro", { adding = true }) }, scroll = false) {
            Column(Modifier.padding(horizontal = FgSpace.Page), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FgTextField(query, { query = it }, "Buscar no título ou no texto", HelpIds.SCRIPT_SEARCH, icon = FgIcons.Search, clearable = true)
            }
            // Com um roteiro ou dois numa pasta só, não há o que filtrar.
            if (state.scripts.size > 2 || folders.size > 2) {
                LazyRow(Modifier.fillMaxWidth().padding(top = 4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = FgSpace.Page), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(folders, key = { it }) { name -> FgChip(name, HelpIds.SCRIPT_FOLDER, name == folder, { folder = name }, icon = if (name == FAVORITES) FgIcons.Star else null) }
                }
            }
            AnimatedVisibility(importing || state.message != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                FgCard(Modifier.padding(horizontal = FgSpace.Page, vertical = 6.dp).fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f) { viewModel.dismissMessage() }) {
                    Text(if (importing) "Lendo o arquivo…" else state.message.orEmpty(), style = FgType.Body, modifier = Modifier.padding(vertical = 6.dp))
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().fadingEdges(top = 8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = FgSpace.Page, end = FgSpace.Page, top = 10.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (shown.isEmpty()) {
                    item {
                        when {
                            query.isNotBlank() -> FgEmpty(FgIcons.Search, "Nada encontrado", "Nenhum roteiro tem “$query”.")
                            folder == FAVORITES -> FgEmpty(FgIcons.Star, "Nenhum favorito", "Nas opções de um roteiro, toque em “Marcar como favorito”.")
                            else -> FgEmpty(FgIcons.Document, "Nenhum roteiro ainda", "Escreva, cole ou importe um texto para ler olhando para a câmera.") { FgButton("Adicionar", HelpIds.SCRIPT_NEW, { adding = true }, style = FgButtonStyle.PRIMARY) }
                        }
                    }
                }
                items(shown, key = { it.id }) { doc ->
                    ScriptCard(
                        doc, current = doc.id == state.current?.id, minutes = viewModel.estimateMinutes(doc), Modifier.animateItem(),
                        onUse = {
                            viewModel.select(doc)
                            onUse()
                        },
                        onOptions = { options = doc },
                    )
                }
                item { androidx.compose.foundation.layout.Spacer(Modifier.navigationBarsPadding()) }
            }
        }
        FgSheet(adding, { adding = false }, title = "Adicionar roteiro") {
            FgCard {
                FgListRow("Escrever", HelpIds.SCRIPT_NEW, { adding = false; onEdit(null) }, icon = FgIcons.Edit)
                FgDivider()
                FgListRow("Colar o texto copiado", HelpIds.SCRIPT_PASTE, {
                    adding = false
                    val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (viewModel.createFromText(text) != null) onUse()
                }, icon = FgIcons.Document)
                FgDivider()
                FgListRow("Importar um arquivo", HelpIds.SCRIPT_IMPORT, { adding = false; importer.launch(IMPORTABLE) }, icon = FgIcons.Import, subtitle = "Texto, Markdown, PDF ou Word")
            }
        }
        val chosen = remember { arrayOfNulls<ScriptDoc>(1) }
        options?.let { chosen[0] = it }
        FgSheet(options != null, { options = null }, title = chosen[0]?.title) {
            val doc = chosen[0] ?: return@FgSheet
            FgCard {
                FgListRow("Usar no teleprompter", HelpIds.SCRIPT_OPEN, {
                    options = null
                    viewModel.select(doc)
                    onUse()
                }, icon = FgIcons.Play, chevron = false)
                FgDivider()
                FgListRow("Editar", HelpIds.SCRIPT_EDIT, { options = null; onEdit(doc) }, icon = FgIcons.Edit)
                FgDivider()
                FgListRow(if (doc.favorite) "Tirar dos favoritos" else "Marcar como favorito", HelpIds.SCRIPT_FAVORITE, { options = null; viewModel.toggleFavorite(doc) }, icon = FgIcons.Star, chevron = false)
                FgDivider()
                FgListRow("Apagar", HelpIds.SCRIPT_DELETE, { options = null; erasing = doc }, icon = FgIcons.Trash, chevron = false)
            }
        }
        FgAsk(
            erasing != null, "Apagar “${erasing?.title.orEmpty()}”?", "O roteiro e as versões anteriores dele somem deste celular. Não dá para desfazer.", "Apagar",
            onConfirm = {
                erasing?.let { viewModel.delete(it.id) }
                erasing = null
            },
            onDismiss = { erasing = null }, helpId = HelpIds.SCRIPT_DELETE, danger = true,
        )
    }
}

/** Um roteiro na lista. Tocar usa; os três pontos abrem o resto. */
@Composable
private fun ScriptCard(doc: ScriptDoc, current: Boolean, minutes: Double, modifier: Modifier, onUse: () -> Unit, onOptions: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .fgControl(HelpIds.SCRIPT_OPEN, pressScale = 0.985f, label = "Usar no teleprompter", onClick = onUse)
            .clip(FgShapes.Large)
            .background(FgColors.Card)
            .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(doc.title, style = FgType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val preview = remember(doc.text) { ScriptParser.preview(doc.text) }
            Text(preview, style = FgType.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // O estado fica na linha das medidas: o título tem a largura toda para ele.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${if (doc.folder.isNotBlank()) "${doc.folder}, " else ""}${doc.wordCount} palavras, ${minutes(minutes)}",
                    style = FgType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (doc.favorite) Icon(FgIcons.Star, "Favorito", tint = FgColors.TextSecondary, modifier = Modifier.size(15.dp))
                if (current) FgBadge("em uso", FgColors.Amber)
            }
        }
        FgIconButton(FgIcons.More, HelpIds.SCRIPT_EDIT, "Opções de ${doc.title}", onOptions, tint = FgColors.TextSecondary)
    }
}

/** As marcações que o teleprompter entende, com o que cada botão escreve no texto. */
private val MARKUP = listOf(
    "Título" to "\n# ",
    "Ênfase" to "**",
    "Pausa" to " [PAUSA] ",
    "Respira" to " [RESPIRA] ",
    "Olhe aqui" to " [OLHE AQUI] ",
    "Corte" to "\n[CORTE]\n",
    "Produto" to " [PRODUTO] ",
    "Comentário" to " // ",
)

/**
 * O editor de roteiro. O texto ocupa a tela; as marcações ficam sempre à mão, logo acima do teclado. Salva sozinho ao
 * sair, e a versão anterior vai para o histórico.
 * @param doc o roteiro a editar, ou nulo para um novo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScriptEditorScreen(viewModel: TeleprompterViewModel, doc: ScriptDoc?, onDone: () -> Unit, onUse: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(doc?.title.orEmpty()) }
    var folder by rememberSaveable { mutableStateOf(doc?.folder.orEmpty()) }
    val body = rememberTextFieldState(doc?.text.orEmpty(), TextRange.Zero)
    val text = body.text.toString()
    var history by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(doc) }
    val changed = title != (saved?.title ?: "") || folder != (saved?.folder ?: "") || text != (saved?.text ?: "")

    fun save(): ScriptDoc? {
        // O que está no campo agora, e não o que estava quando a tela foi desenhada.
        val written = body.text.toString()
        if (written.isBlank()) return saved
        val current = saved
        val result = if (current == null) {
            viewModel.create(title.ifBlank { written.lineSequence().first { it.isNotBlank() }.trimStart('#', ' ').take(48) }, written, folder.trim())
        } else {
            viewModel.save(current.copy(title = title.ifBlank { current.title }, text = written, folder = folder.trim()))
        }
        saved = result
        return result
    }

    fun leave() {
        if (changed) save()
        onDone()
    }
    BackHandler { if (history) history = false else leave() }
    // Quem sai para outro app pode não voltar, e o sistema pode fechar este: perder um roteiro digitado não é aceitável.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (changed) save() }

    fun insert(snippet: String) = body.edit {
        val from = selection.min
        val to = selection.max
        if (snippet == "**") {
            // Ênfase em volta do que está selecionado; sem seleção, o cursor fica no meio dos asteriscos.
            val inside = asCharSequence().subSequence(from, to).toString()
            replace(from, to, "**$inside**")
            selection = TextRange(if (inside.isEmpty()) from + 2 else to + 4)
        } else {
            replace(from, to, snippet)
            selection = TextRange(from + snippet.length)
        }
    }

    // Escrevendo, o título e a pasta saem do caminho: com o teclado aberto, cada linha de texto conta.
    var writing by remember { mutableStateOf(false) }
    val typing = writing && WindowInsets.isImeVisible
    val scroll = rememberScrollState()
    val textAbove by remember { derivedStateOf { scroll.value > 0 } }
    val textBelow by remember { derivedStateOf { scroll.value < scroll.maxValue } }
    var viewport by remember { mutableIntStateOf(0) }
    val laidOut = remember { arrayOfNulls<() -> TextLayoutResult?>(1) }
    // O teclado sobe e o campo encolhe: a linha do cursor continua à vista.
    LaunchedEffect(viewport, writing) {
        if (!writing || viewport == 0) return@LaunchedEffect
        val cursor = laidOut[0]?.invoke()?.let { it.getCursorRect(body.selection.end.coerceIn(0, it.layoutInput.text.length)) } ?: return@LaunchedEffect
        if (cursor.bottom > scroll.value + viewport) scroll.scrollTo(ceil(cursor.bottom - viewport).toInt()) else if (cursor.top < scroll.value) scroll.scrollTo(cursor.top.toInt())
    }

    Box(Modifier.fillMaxSize()) {
        FgPage(
            if (doc == null) "Novo roteiro" else "Editar roteiro", ::leave, scroll = false,
            action = {
                if (saved?.versions?.isNotEmpty() == true) FgIconButton(FgIcons.Restart, HelpIds.SCRIPT_HISTORY, "Versões anteriores", { history = true })
                FgButton("Usar", HelpIds.SCRIPT_OPEN, {
                    save()?.let {
                        viewModel.select(it)
                        onUse()
                    }
                }, Modifier.padding(start = 4.dp, end = 8.dp), style = FgButtonStyle.PRIMARY, enabled = text.isNotBlank(), compact = true)
            },
        ) {
            AnimatedVisibility(!typing, enter = fadeIn(FgMotion.fade()) + expandVertically(FgMotion.snappy()), exit = fadeOut(FgMotion.fade(120)) + shrinkVertically(FgMotion.snappy())) {
                Column(Modifier.fillMaxWidth().padding(start = FgSpace.Page, end = FgSpace.Page, top = 10.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FgTextField(title, { title = it }, "Título", HelpIds.SCRIPT_EDIT)
                    FgTextField(folder, { folder = it }, "Pasta (opcional)", HelpIds.SCRIPT_FOLDER, icon = FgIcons.Folder)
                }
            }
            BasicTextField(
                body,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = FgSpace.Page)
                    .onSizeChanged { viewport = it.height }
                    // Só some na borda onde há mais texto: a linha em que se escreve nunca fica apagada.
                    .fadingEdges(top = if (textAbove) 8.dp else 0.dp, bottom = if (textBelow) 8.dp else 0.dp)
                    .onFocusChanged { writing = it.isFocused }
                    .semantics { contentDescription = "Texto do roteiro" },
                textStyle = FgType.Body.copy(fontSize = 17.sp, lineHeight = 27.sp),
                cursorBrush = SolidColor(FgColors.Amber),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                onTextLayout = { result -> laidOut[0] = result },
                scrollState = scroll,
                decorator = { field ->
                    if (text.isEmpty()) {
                        Text("Escreva ou cole o roteiro aqui.\n\nUse os botões de baixo para marcar títulos, pausas e o que você quer frisar.", style = FgType.Body.copy(color = FgColors.TextTertiary, fontSize = 17.sp, lineHeight = 27.sp))
                    }
                    field()
                },
            )
            val words = remember(text) { text.split(Regex("\\s+")).count { word -> word.any { it.isLetterOrDigit() } } }
            val pace = viewModel.state.value.prefs.learnedWpm.takeIf { it > 40 } ?: 130
            Column(Modifier.fillMaxWidth().background(FgColors.Card).navigationBarsPadding()) {
                LazyRow(Modifier.fillMaxWidth().fadingEdges(start = 16.dp, end = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = FgSpace.Page), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(MARKUP, key = { it.first }) { (label, snippet) -> FgChip(label, HelpIds.SCRIPT_EDIT, selected = false, onClick = { insert(snippet) }) }
                }
                Text(
                    if (words == 1) "1 palavra" else "$words palavras, ${minutes(words / pace.toDouble())} de leitura",
                    style = FgType.Caption, modifier = Modifier.padding(start = FgSpace.Page, end = FgSpace.Page, bottom = 10.dp),
                )
            }
        }
        FgSheet(history, { history = false }, title = "Versões anteriores") {
            Text("O app guarda as últimas 20. Tocar numa delas traz o texto de volta, e o de agora vira mais uma versão.", style = FgType.Secondary)
            val current = saved
            if (current != null && current.versions.isNotEmpty()) {
                FgCard {
                    current.versions.forEachIndexed { index, version ->
                        if (index > 0) FgDivider()
                        FgListRow(
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.savedAt)), HelpIds.SCRIPT_HISTORY,
                            {
                                viewModel.restore(current, version)
                                body.edit {
                                    replace(0, length, version.text)
                                    selection = TextRange.Zero
                                }
                                saved = viewModel.state.value.scripts.firstOrNull { it.id == current.id } ?: current
                                history = false
                            },
                            subtitle = ScriptParser.preview(version.text, 90), chevron = false,
                        )
                    }
                }
            }
        }
    }
}
