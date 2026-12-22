package com.fgcine.feature.video.ui

import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fgcine.core.color.Look
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconBack
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalTurn
import com.fgcine.designsystem.RotatedFrame
import com.fgcine.designsystem.fadingEdges
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.quarterTurn
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import kotlin.math.roundToInt

/**
 * Os looks no lugar dos controles: a imagem continua inteira à vista e já mostra o look escolhido, do jeito que ele vai
 * para o arquivo. Cada miniatura é a cena de agora. Em pé, as miniaturas correm para o lado; deitado, para baixo.
 *
 * Escolher um look não empurra as miniaturas: em pé, a força dele entra no lugar do título; deitado, há altura de sobra
 * e ela ganha uma linha.
 */
@Composable
internal fun LooksDeck(state: CameraState, viewModel: CameraViewModel, orientation: Int, bottomInset: Float, onErase: (Look) -> Unit) {
    val context = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            viewModel.importLook(uri, name)
        }
    }
    val import = {
        // Abrir os arquivos do celular tira a câmera da tela, e isso encerraria a gravação.
        if (state.busy) viewModel.showNotice(state.busyText("importar um look")) else importer.launch(arrayOf("*/*"))
    }
    val selected = state.looks.firstOrNull { it.id == state.settings.lookId }
    val all: List<Look?> = remember(state.looks) { listOf<Look?>(null) + state.looks }
    // Sair do painel nunca deixa a comparação presa no original.
    DisposableEffect(Unit) { onDispose { viewModel.compareLook(false) } }

    // Um toque nos cantos do painel não pode focar a câmera que está atrás dele.
    Box(Modifier.fillMaxSize().background(FgColors.Black).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        RotatedFrame(orientation, Modifier.fillMaxSize()) {
            val turn = LocalTurn.current
            val sideways = turn == 90 || turn == -90
            Column(Modifier.fillMaxSize().padding(freePadding(turn, 0f, bottomInset))) {
                Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AnimatedContent(
                        selected != null && !sideways, Modifier.weight(1f),
                        transitionSpec = { fadeIn(FgMotion.fade()) togetherWith fadeOut(FgMotion.fade(120)) },
                        contentAlignment = Alignment.CenterStart, label = "força no título",
                    ) { strength ->
                        if (strength) Strength(state, viewModel) else Text(selected?.name ?: "Looks", style = FgType.Section, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                    }
                    if (selected?.imported == true) FgIconButton(FgIcons.Trash, HelpIds.VIDEO_LOOK_IMPORT, "Apagar este look", { onErase(selected) })
                    FgIconButton(FgIcons.Close, HelpIds.GENERAL_BACK, "Fechar", viewModel::closePanel, size = 34.dp, back = FgIconBack.SOLID, ignoresHelpMode = true)
                }
                AnimatedVisibility(selected != null && sideways, enter = fadeIn(FgMotion.fade()) + expandVertically(FgMotion.snappy()), exit = fadeOut(FgMotion.fade()) + shrinkVertically(FgMotion.snappy())) {
                    Strength(state, viewModel, Modifier.padding(start = 16.dp, end = 4.dp))
                }
                if (sideways) {
                    LazyVerticalGrid(
                        GridCells.Fixed(2),
                        Modifier.weight(1f).fillMaxWidth().fadingEdges(top = 8.dp, bottom = 12.dp),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(all, key = { it?.id ?: "" }) { look -> LookCard(look, state.lookThumbs[look?.id ?: ""], turn, look?.id == state.settings.lookId, Modifier.fillMaxWidth(), 1.45f) { viewModel.updatePrefs { it.copy(lookId = look?.id) } } }
                        item(key = "importar") { ImportCard(Modifier.fillMaxWidth(), 1.45f, import) }
                    }
                } else {
                    val list = rememberLazyListState()
                    // Ao abrir, o look em uso já está à vista.
                    LaunchedEffect(all.size) { list.scrollToItem((all.indexOfFirst { it?.id == state.settings.lookId } - 1).coerceAtLeast(0)) }
                    LazyRow(
                        Modifier.weight(1f).fillMaxWidth().fadingEdges(start = 14.dp, end = 14.dp),
                        state = list,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        items(all, key = { it?.id ?: "" }) { look -> LookCard(look, state.lookThumbs[look?.id ?: ""], turn, look?.id == state.settings.lookId, Modifier.width(74.dp), 0.98f) { viewModel.updatePrefs { it.copy(lookId = look?.id) } } }
                        item(key = "importar") { ImportCard(Modifier.width(74.dp), 0.98f, import) }
                    }
                }
            }
        }
    }
}

/** Quanto do look entra na imagem, e o olho que mostra como ela era. */
@Composable
private fun Strength(state: CameraState, viewModel: CameraViewModel, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FgSlider(state.settings.lookStrength, 0f..1f, HelpIds.VIDEO_LOOK_STRENGTH, { v -> viewModel.updatePrefs { it.copy(lookStrength = v) } }, Modifier.weight(1f), description = "Força do look")
        Text("${(state.settings.lookStrength * 100).roundToInt()}%", style = FgType.Secondary, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(40.dp))
        Compare(viewModel)
    }
}

/** Segurar mostra a imagem sem o look; soltar volta. */
@Composable
private fun Compare(viewModel: CameraViewModel) {
    val helpMode = LocalHelpMode.current
    var holding by remember { mutableStateOf(false) }
    val color by animateColorAsState(if (holding) FgColors.Amber else FgColors.TextPrimary, FgMotion.fade(), label = "comparar")
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = "Segure para ver sem o look" }
            .then(
                if (helpMode) {
                    Modifier.fgControl(HelpIds.VIDEO_LOOKS) { }
                } else {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown().consume()
                            holding = true
                            viewModel.compareLook(true)
                            waitForUpOrCancellation()
                            holding = false
                            viewModel.compareLook(false)
                        }
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) { Icon(FgIcons.Eye, null, tint = color, modifier = Modifier.size(24.dp)) }
}

/** O último da fila: trazer um look de fora. */
@Composable
private fun ImportCard(modifier: Modifier, ratio: Float, onClick: () -> Unit) {
    Column(
        modifier.semantics(mergeDescendants = true) { contentDescription = "Importar um look" }.fgControl(HelpIds.VIDEO_LOOK_IMPORT, pressScale = 0.96f, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).padding(4.dp).clip(FgShapes.Small).background(FgColors.Card), contentAlignment = Alignment.Center) { Icon(FgIcons.Plus, null, tint = FgColors.TextPrimary, modifier = Modifier.size(22.dp)) }
        Text("Importar .cube", style = FgType.Tiny, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** @param turn quanto o painel está girado: a miniatura gira de volta e fica na mesma posição da imagem grande. */
@Composable
private fun LookCard(look: Look?, thumb: Bitmap?, turn: Int, selected: Boolean, modifier: Modifier, ratio: Float, onSelect: () -> Unit) {
    val ring by animateColorAsState(if (selected) FgColors.Amber else Color.Transparent, FgMotion.fade(), label = "escolhido")
    val image = remember(thumb) { thumb?.asImageBitmap() }
    val name = look?.name ?: "Natural"
    Column(
        modifier
            .semantics(mergeDescendants = true) {
                contentDescription = name
                this.selected = selected
            }
            .fgControl(HelpIds.VIDEO_LOOKS, pressScale = 0.96f, onClick = onSelect),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // O anel fica por fora, com uma folga: assim ele não come a miniatura nem muda o tamanho dela.
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).border(2.dp, ring, FgShapes.Medium).padding(4.dp).clip(FgShapes.Small).background(FgColors.Card), contentAlignment = Alignment.Center) {
            if (image != null) Image(image, null, Modifier.fillMaxSize().quarterTurn(-turn), contentScale = ContentScale.Crop)
        }
        Text(
            name,
            style = FgType.Tiny.copy(color = if (selected) FgColors.Amber else FgColors.TextSecondary, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
