package com.fgcine.feature.teleprompter.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgPage
import com.fgcine.designsystem.FgSectionTitle
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.library.ScriptDoc
import java.text.DateFormat
import java.util.Date

private const val ALL = "Todos"
private const val FAVORITES = "Favoritos"

/**
 * A biblioteca de roteiros (seção 17.10): busca, pastas, favoritos, novo, importar e colar.
 * @param onUse o roteiro foi escolhido: volta para a câmera no modo teleprompter.
 * @param onEdit abre o editor (nulo é um roteiro novo).
 */
@Composable
fun ScriptLibraryScreen(viewModel: TeleprompterViewModel, onBack: () -> Unit, onUse: () -> Unit, onEdit: (ScriptDoc?) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf(ALL) }
    var confirmDelete by remember { mutableStateOf<ScriptDoc?>(null) }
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
    BackHandler(onBack = onBack)
    // Ao abrir, relê a pasta: um roteiro pode ter chegado por compartilhamento enquanto a tela estava fechada.
    LaunchedEffect(Unit) { viewModel.refreshScripts() }

    val folders = listOf(ALL, FAVORITES) + state.scripts.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
    val shown = state.scripts.filter { doc ->
        val inFolder = when (folder) {
            ALL -> true
            FAVORITES -> doc.favorite
            else -> doc.folder == folder
        }
        inFolder && (query.isBlank() || doc.title.contains(query, ignoreCase = true) || doc.text.contains(query, ignoreCase = true))
    }

    Box(Modifier.fillMaxSize()) {
        FgPage("Roteiros", onBack, action = {
            FgIconButton(FgIcons.Plus, HelpIds.SCRIPT_NEW, "Novo roteiro", { onEdit(null) }, active = true, size = 40.dp)
        }) {
            SearchField(query) { query = it }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                folders.forEach { name ->
                    val active = name == folder
                    Text(
                        name,
                        style = FgType.Label.copy(fontSize = 14.sp, color = if (active) FgColors.Black else FgColors.TextPrimary),
                        modifier = Modifier
                            .clip(FgShapes.Small)
                            .background(if (active) FgColors.Amber else FgColors.Card)
                            .fgControl(HelpIds.SCRIPT_FOLDER) { folder = name }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FgButton("Importar", HelpIds.SCRIPT_IMPORT, {
                    importer.launch(arrayOf("text/*", "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream"))
                }, Modifier.weight(1f), icon = FgIcons.Import)
                FgButton("Colar texto", HelpIds.SCRIPT_PASTE, {
                    val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (viewModel.createFromText(text) != null) onUse()
                }, Modifier.weight(1f), icon = FgIcons.Document)
            }
            AnimatedVisibility(importing, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Text("Lendo o arquivo…", style = FgType.Secondary)
            }
            state.message?.let { message ->
                FgCard(Modifier.fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f) { viewModel.dismissMessage() }) {
                    Text(message, style = FgType.Body)
                    Text("Toque para fechar", style = FgType.Caption)
                }
            }
            if (shown.isEmpty()) {
                Text(if (query.isBlank()) "Nenhum roteiro nesta pasta." else "Nada encontrado para \"$query\".", style = FgType.Secondary, modifier = Modifier.padding(8.dp))
            }
            shown.forEach { doc ->
                ScriptCard(
                    doc,
                    current = doc.id == state.current?.id,
                    minutes = viewModel.estimateMinutes(doc),
                    onUse = {
                        viewModel.select(doc)
                        onUse()
                    },
                    onEdit = { onEdit(doc) },
                    onFavorite = { viewModel.toggleFavorite(doc) },
                    onDelete = { confirmDelete = doc },
                )
            }
            Spacer(Modifier.size(24.dp))
        }
    }
    confirmDelete?.let { doc ->
        ConfirmDialog(
            title = "Apagar \"${doc.title}\"?",
            body = "O roteiro e o histórico de versões somem deste celular. Não dá para desfazer.",
            confirm = "Apagar",
            onConfirm = {
                viewModel.delete(doc.id)
                confirmDelete = null
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(FgShapes.Medium)
            .background(FgColors.Card)
            .semantics { contentDescription = "Buscar roteiros" }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(FgIcons.Search, null, tint = FgColors.TextSecondary, modifier = Modifier.size(18.dp).fgControl(HelpIds.SCRIPT_SEARCH, pressScale = 1f) { })
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Buscar no título ou no texto", style = FgType.Body.copy(color = FgColors.TextTertiary))
            BasicTextField(value, onChange, singleLine = true, textStyle = FgType.Body, cursorBrush = SolidColor(FgColors.Amber), modifier = Modifier.fillMaxWidth())
        }
        AnimatedVisibility(value.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
            Icon(FgIcons.Close, "Limpar busca", tint = FgColors.TextSecondary, modifier = Modifier.size(18.dp).fgControl(HelpIds.SCRIPT_SEARCH) { onChange("") })
        }
    }
}

@Composable
private fun ScriptCard(doc: ScriptDoc, current: Boolean, minutes: Double, onUse: () -> Unit, onEdit: () -> Unit, onFavorite: () -> Unit, onDelete: () -> Unit) {
    val starScale by animateFloatAsState(if (doc.favorite) 1.15f else 1f, FgMotion.snappy(), label = "estrela")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(FgShapes.Large)
            .background(if (current) FgColors.CardHigh else FgColors.Card)
            .fgControl(HelpIds.SCRIPT_OPEN, pressScale = 0.98f, onClick = onUse)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .animateContentSize(FgMotion.snappy()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(doc.title, style = FgType.Label, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (current) {
                Text(
                    "EM USO",
                    style = FgType.Caption.copy(color = FgColors.Black),
                    modifier = Modifier.clip(FgShapes.Small).background(FgColors.Amber).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Text(doc.text.replace(Regex("\\s+"), " ").take(140), style = FgType.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val folder = if (doc.folder.isNotBlank()) "${doc.folder} · " else ""
            Text("$folder${doc.wordCount} palavras · ${minutes(minutes)}", style = FgType.Caption, modifier = Modifier.weight(1f))
            Icon(
                FgIcons.Star,
                if (doc.favorite) "Tirar dos favoritos" else "Marcar como favorito",
                tint = if (doc.favorite) FgColors.Amber else FgColors.TextTertiary,
                modifier = Modifier.size(22.dp).graphicsLayer { scaleX = starScale; scaleY = starScale }.fgControl(HelpIds.SCRIPT_FAVORITE, onClick = onFavorite),
            )
            Icon(FgIcons.Edit, "Editar", tint = FgColors.TextSecondary, modifier = Modifier.size(22.dp).fgControl(HelpIds.SCRIPT_EDIT, onClick = onEdit))
            Icon(FgIcons.Trash, "Apagar", tint = FgColors.TextSecondary, modifier = Modifier.size(22.dp).fgControl(HelpIds.SCRIPT_DELETE, onClick = onDelete))
        }
    }
}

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
 * O editor de roteiro: título, pasta, texto e botões que escrevem as marcações. Salva ao voltar; a
 * versão anterior vai para o histórico.
 * @param doc o roteiro a editar, ou nulo para um novo.
 */
@Composable
fun ScriptEditorScreen(viewModel: TeleprompterViewModel, doc: ScriptDoc?, onDone: () -> Unit, onUse: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(doc?.title.orEmpty()) }
    var folder by rememberSaveable { mutableStateOf(doc?.folder.orEmpty()) }
    var body by remember { mutableStateOf(TextFieldValue(doc?.text.orEmpty())) }
    var showHistory by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(doc) }
    val changed = title != (saved?.title ?: "") || folder != (saved?.folder ?: "") || body.text != (saved?.text ?: "")

    fun save(): ScriptDoc? {
        if (body.text.isBlank()) return saved
        val current = saved
        val result = if (current == null) {
            viewModel.create(title.ifBlank { body.text.lineSequence().first().trimStart('#', ' ').take(48) }, body.text, folder.trim())
        } else {
            viewModel.save(current.copy(title = title.ifBlank { current.title }, text = body.text, folder = folder.trim()))
        }
        saved = result
        return result
    }

    fun leave() {
        if (changed) save()
        onDone()
    }
    BackHandler { leave() }

    fun insert(snippet: String) {
        val selection = body.selection
        val text = body.text
        val newText: String
        val cursor: Int
        if (snippet == "**" && !selection.collapsed) {
            // Ênfase em volta do que está selecionado.
            newText = text.substring(0, selection.min) + "**" + text.substring(selection.min, selection.max) + "**" + text.substring(selection.max)
            cursor = selection.max + 4
        } else {
            newText = text.substring(0, selection.min) + snippet + text.substring(selection.max)
            cursor = selection.min + snippet.length
        }
        body = TextFieldValue(newText, TextRange(cursor))
    }

    Box(Modifier.fillMaxSize()) {
        FgPage(if (doc == null) "Novo roteiro" else "Editar roteiro", ::leave, Modifier.imePadding(), action = {
            FgButton("Usar", HelpIds.SCRIPT_OPEN, {
                val result = save()
                if (result != null) {
                    viewModel.select(result)
                    onUse()
                }
            }, style = FgButtonStyle.PRIMARY, enabled = body.text.isNotBlank())
        }) {
            EditorField("Título", title, singleLine = true) { title = it }
            EditorField("Pasta (opcional)", folder, singleLine = true) { folder = it }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MARKUP.forEach { (label, snippet) ->
                    Text(
                        label,
                        style = FgType.Label.copy(fontSize = 14.sp, color = FgColors.Blue),
                        modifier = Modifier
                            .clip(FgShapes.Small)
                            .background(FgColors.Blue.copy(alpha = 0.14f))
                            .fgControl(HelpIds.SCRIPT_EDIT) { insert(snippet) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 320.dp)
                    .clip(FgShapes.Large)
                    .background(FgColors.Card)
                    .padding(16.dp),
            ) {
                if (body.text.isEmpty()) {
                    Text("Escreva ou cole o roteiro aqui. Use # para títulos, **ênfase**, [PAUSA] e // comentários.", style = FgType.Body.copy(color = FgColors.TextTertiary))
                }
                BasicTextField(
                    body,
                    { body = it },
                    textStyle = FgType.Body.copy(fontSize = 17.sp, lineHeight = 26.sp),
                    cursorBrush = SolidColor(FgColors.Amber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val words = body.text.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } }
            val wpm = viewModel.state.value.prefs.learnedWpm.takeIf { it > 40 } ?: 130
            Text("$words palavras · cerca de ${minutes(words / wpm.toDouble())} de leitura", style = FgType.Caption)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FgButton("Salvar", HelpIds.SCRIPT_EDIT, { save() }, Modifier.weight(1f), enabled = changed && body.text.isNotBlank())
                FgButton("Histórico", HelpIds.SCRIPT_HISTORY, { showHistory = true }, Modifier.weight(1f), enabled = (saved?.versions?.isNotEmpty() == true))
            }
            Spacer(Modifier.size(80.dp))
        }
        FgSheet(visible = showHistory, onDismiss = { showHistory = false }) {
            Text("Versões anteriores", style = FgType.Title)
            Text("O app guarda as últimas 20. Tocar numa versão traz o texto dela de volta; o texto atual vira mais uma versão.", style = FgType.Secondary)
            val current = saved
            current?.versions?.forEach { version ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(FgShapes.Medium)
                        .background(FgColors.Card)
                        .fgControl(HelpIds.SCRIPT_HISTORY, pressScale = 0.98f) {
                            viewModel.restore(current, version)
                            body = TextFieldValue(version.text)
                            saved = viewModel.state.value.scripts.firstOrNull { it.id == current.id } ?: current
                            showHistory = false
                        }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(version.savedAt)), style = FgType.Label)
                    Text(version.text.replace(Regex("\\s+"), " ").take(120), style = FgType.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun EditorField(label: String, value: String, singleLine: Boolean, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = FgType.Caption)
        BasicTextField(
            value,
            onChange,
            singleLine = singleLine,
            textStyle = FgType.Body,
            cursorBrush = SolidColor(FgColors.Amber),
            modifier = Modifier.fillMaxWidth().clip(FgShapes.Medium).background(FgColors.Card).padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

/** Pergunta antes de algo que não dá para desfazer. */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.clip(FgShapes.Sheet).background(FgColors.Surface).padding(22.dp).width(320.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = FgType.Title.copy(fontSize = 19.sp))
            Text(body, style = FgType.Body)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FgButton("Cancelar", HelpIds.GENERAL_BACK, onDismiss, Modifier.weight(1f))
                FgButton(confirm, HelpIds.SCRIPT_DELETE, onConfirm, Modifier.weight(1f), style = FgButtonStyle.DANGER)
            }
        }
    }
}
