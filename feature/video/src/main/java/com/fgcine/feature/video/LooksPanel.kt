package com.fgcine.feature.video

import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fgcine.core.color.Look
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.LocalTurn
import com.fgcine.designsystem.SquircleShape
import com.fgcine.designsystem.fgControl
import kotlin.math.roundToInt

/**
 * As cores de "caixa de filme" de cada look embutido: lembram as embalagens de filme fotográfico, sem
 * nome nem marca de ninguém. [code] é o número impresso na borda do negativo.
 */
private class FilmBox(val box: Color, val stripe: Color, val code: String)

private val filmBoxes = mapOf(
    "" to FilmBox(Color(0xFF3A3A3C), Color(0xFFEDEDED), "FG 100"),
    "cromo_suave" to FilmBox(Color(0xFF6E8FB3), Color(0xFFE8E2D0), "CS 100"),
    "positivo_vivido" to FilmBox(Color(0xFFF5B800), Color(0xFFD62828), "PV 64"),
    "negativo_classico" to FilmBox(Color(0xFF2E7D4F), Color(0xFFF2F2F2), "NC 400"),
    "cinema_sereno" to FilmBox(Color(0xFF243B55), Color(0xFF9CC3D5), "50D"),
    "cinema_ambar" to FilmBox(Color(0xFFB5651D), Color(0xFF2B1B0E), "500T"),
    "retrato_pele" to FilmBox(Color(0xFFE8A598), Color(0xFF7A3E2E), "RP 160"),
    "documental" to FilmBox(Color(0xFF5E6B5A), Color(0xFFD9D4C5), "DC 200"),
    "alta_fidelidade" to FilmBox(Color(0xFF1F4E9C), Color(0xFFF2C14E), "AF 100"),
    "noite_neon" to FilmBox(Color(0xFF5B2A86), Color(0xFF33E1ED), "800T"),
    "verao" to FilmBox(Color(0xFFFF8C42), Color(0xFFFFE066), "VR 200"),
    "inverno" to FilmBox(Color(0xFF8FB8DE), Color(0xFF2C3E50), "IV 400"),
    "vintage_70" to FilmBox(Color(0xFFC97B2A), Color(0xFF6B3F1D), "V 70"),
    "pb_classico" to FilmBox(Color(0xFF1A1A1A), Color(0xFFF5F5F5), "PB 400"),
    "pb_suave" to FilmBox(Color(0xFF8A8A8A), Color(0xFF2A2A2A), "PB 125"),
    "sepia" to FilmBox(Color(0xFF9C6B3C), Color(0xFFF0E0C0), "SP 100"),
)
private val importedBox = FilmBox(Color(0xFF444446), FgColors.Amber, "LUT")

private val FILM_BASE = Color(0xFF16120F)
private val EDGE_PRINT = Color(0xFFFF9F1C)

/**
 * Os looks numa faixa de filme, sem escurecer nada: o visor mostra o look escolhido do jeito que vai sair,
 * para decidir vendo. Cada miniatura é a cena atual com aquele look.
 *
 * Em pé, a faixa fica embaixo. Deitado, vira uma tira estreita do lado dos controles (o disparador): a
 * imagem da câmera continua quase toda à vista, e as miniaturas ficam deitadas como a cena.
 */
@Composable
internal fun LooksPanel(state: VideoUiState, viewModel: VideoViewModel, landscape: Boolean, modifier: Modifier, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            viewModel.importLook(uri, name)
        }
    }
    val settings = state.settings
    val selected = state.looks.firstOrNull { it.id == settings.lookId }
    val import = {
        // Abrir os arquivos do celular tira a câmera da tela, e isso encerraria a gravação.
        if (state.recording) viewModel.showNotice("Pare a gravação para importar um look.") else importer.launch(arrayOf("*/*"))
    }
    val select = { id: String? -> viewModel.updatePrefs { it.copy(lookId = id) } }
    if (landscape) {
        SideStrip(state, selected, viewModel, modifier, import, select, onDismiss)
    } else {
        BottomStrip(state, selected, viewModel, modifier, import, select, onDismiss)
    }
}

/** Em pé: a faixa de baixo, por cima dos controles. */
@Composable
private fun BottomStrip(
    state: VideoUiState,
    selected: Look?,
    viewModel: VideoViewModel,
    modifier: Modifier,
    onImport: () -> Unit,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val settings = state.settings
    Column(
        modifier
            .fillMaxWidth()
            .clip(SquircleShape(28.dp))
            .background(FgColors.Surface.copy(alpha = 0.97f))
            .navigationBarsPadding()
            .padding(top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Looks", style = FgType.Section.copy(fontSize = 18.sp))
                Text(selected?.name ?: "Natural", style = FgType.Secondary.copy(color = FgColors.Amber), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selected?.imported == true) {
                FgIconButton(FgIcons.Trash, HelpIds.VIDEO_LOOK_IMPORT, "Remover este look", { viewModel.deleteLook(selected.id) }, size = 36.dp)
            }
            FgIconButton(FgIcons.Import, HelpIds.VIDEO_LOOK_IMPORT, "Importar LUT .cube", onImport, size = 36.dp)
            FgIconButton(FgIcons.Close, HelpIds.VIDEO_LOOKS, "Fechar os looks", onDismiss, size = 36.dp)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "natural") { FilmCard(null, state.lookThumbs[""], settings.lookId == null) { onSelect(null) } }
            items(state.looks, key = { it.id }) { look ->
                FilmCard(look, state.lookThumbs[look.id], settings.lookId == look.id) { onSelect(look.id) }
            }
        }
        AnimatedVisibility(selected != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Intensidade", style = FgType.Label)
                FgSlider(settings.lookStrength, 0f..1f, HelpIds.VIDEO_LOOK_STRENGTH, { v -> viewModel.updatePrefs { it.copy(lookStrength = v) } }, Modifier.weight(1f), steps = 19)
                Text("${(settings.lookStrength * 100).roundToInt()}%", style = FgType.Mono.copy(color = FgColors.Amber, fontWeight = FontWeight.SemiBold))
            }
        }
        // Só o que a pessoa precisa saber agora: o aviso do 4K60, ou o que o look escolhido faz.
        val hint = when {
            state.directPath && selected != null -> DIRECT_PATH_NOTE
            else -> selected?.description
        }
        if (hint != null) {
            Text(hint, style = FgType.Secondary.copy(color = if (state.directPath) FgColors.Amber else FgColors.TextSecondary), modifier = Modifier.padding(horizontal = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Deitado: uma tira de filme na vertical, encostada no lado dos controles. O lado é o de baixo da tela em
 * retrato, onde fica a barra de navegação do sistema: a tira deixa esse espaço livre.
 */
@Composable
private fun SideStrip(
    state: VideoUiState,
    selected: Look?,
    viewModel: VideoViewModel,
    modifier: Modifier,
    onImport: () -> Unit,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val settings = state.settings
    val systemBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val controlsOnRight = LocalTurn.current == 90
    Column(
        modifier
            .fillMaxHeight()
            .width(STRIP_WIDTH + systemBar)
            .clip(SquircleShape(24.dp))
            .background(FgColors.Surface.copy(alpha = 0.97f))
            .padding(start = if (controlsOnRight) 0.dp else systemBar, end = if (controlsOnRight) systemBar else 0.dp)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected?.imported == true) {
                FgIconButton(FgIcons.Trash, HelpIds.VIDEO_LOOK_IMPORT, "Remover este look", { viewModel.deleteLook(selected.id) }, size = 34.dp)
            }
            FgIconButton(FgIcons.Import, HelpIds.VIDEO_LOOK_IMPORT, "Importar LUT .cube", onImport, size = 34.dp)
            FgIconButton(FgIcons.Close, HelpIds.VIDEO_LOOKS, "Fechar os looks", onDismiss, size = 34.dp)
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "natural") { FilmFrame(null, state.lookThumbs[""], settings.lookId == null) { onSelect(null) } }
            items(state.looks, key = { it.id }) { look ->
                FilmFrame(look, state.lookThumbs[look.id], settings.lookId == look.id) { onSelect(look.id) }
            }
        }
        if (state.directPath && selected != null) {
            Text(
                "4K60: look só no visor",
                style = FgType.Caption.copy(color = FgColors.Amber, letterSpacing = 0.sp),
                modifier = Modifier.padding(horizontal = 8.dp).fgControl(HelpIds.VIDEO_LOOKS, pressScale = 1f) { viewModel.showNotice(DIRECT_PATH_NOTE) },
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
        AnimatedVisibility(selected != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            // Numa tira estreita, um controle deslizante fica impreciso: a intensidade anda de 5 em 5.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                StepButton("−", "Menos intensidade") { viewModel.updatePrefs { it.copy(lookStrength = stepStrength(it.lookStrength, -1)) } }
                Text(
                    "${(settings.lookStrength * 100).roundToInt()}%",
                    style = FgType.Mono.copy(color = FgColors.Amber, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.width(46.dp),
                    textAlign = TextAlign.Center,
                )
                StepButton("+", "Mais intensidade") { viewModel.updatePrefs { it.copy(lookStrength = stepStrength(it.lookStrength, 1)) } }
            }
        }
    }
}

private const val DIRECT_PATH_NOTE = "Neste formato o vídeo vai direto ao codificador: o look entra a partir da próxima gravação."
private val STRIP_WIDTH = 132.dp
private const val STRENGTH_STEPS = 20

private fun stepStrength(current: Float, direction: Int): Float =
    (((current * STRENGTH_STEPS).roundToInt() + direction).coerceIn(0, STRENGTH_STEPS)) / STRENGTH_STEPS.toFloat()

@Composable
private fun StepButton(symbol: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(FgColors.Glass)
            .semantics { contentDescription = description }
            .fgControl(HelpIds.VIDEO_LOOK_STRENGTH, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = FgColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Medium)
    }
}

/** A faixa da "caixa" do filme com o nome do look: duas cores, como as embalagens. */
@Composable
private fun BoxLabel(look: Look?, box: FilmBox) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(SquircleShape(6.dp))
            .background(Brush.horizontalGradient(0f to box.box, 0.78f to box.box, 0.78f to box.stripe, 1f to box.stripe))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        val dark = (box.box.red * 0.299f + box.box.green * 0.587f + box.box.blue * 0.114f) < 0.6f
        Text(
            look?.name ?: "Natural",
            style = FgType.Caption.copy(color = if (dark) Color.White else Color(0xFF1A1A1A), fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Uma miniatura em forma de negativo: perfurações, código na borda e a faixa com as cores da caixa. */
@Composable
private fun FilmCard(look: Look?, thumb: Bitmap?, selected: Boolean, onSelect: () -> Unit) {
    val box = remember(look?.id) { filmBoxes[look?.id ?: ""] ?: importedBox }
    val border by animateColorAsState(if (selected) FgColors.Amber else Color.Transparent, FgMotion.fade(), label = "borda do look")
    val lift by animateFloatAsState(if (selected) 1f else 0.94f, FgMotion.snappy(), label = "escala do look")
    val shown by animateFloatAsState(if (thumb != null) 1f else 0f, tween(280), label = "miniatura")
    val image = remember(thumb) { thumb?.asImageBitmap() }
    Column(
        Modifier
            .width(88.dp)
            .graphicsLayer {
                scaleX = lift
                scaleY = lift
            }
            .semantics { contentDescription = look?.name ?: "Natural" }
            .fgControl(HelpIds.VIDEO_LOOKS, pressScale = 0.95f, onClick = onSelect),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(SquircleShape(10.dp))
                .background(FILM_BASE)
                .border(2.dp, border, SquircleShape(10.dp)),
        ) {
            Sprockets()
            Box(
                Modifier
                    .padding(horizontal = 6.dp)
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(SquircleShape(4.dp))
                    .background(Color(0xFF2A2420)),
            ) {
                if (image != null) {
                    Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown })
                }
                if (look?.imported == true) {
                    Icon(FgIcons.Import, null, tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(12.dp))
                }
            }
            Text(
                "${box.code}  ▸",
                style = FgType.Mono.copy(color = EDGE_PRINT, fontSize = 8.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = 7.dp, top = 2.dp),
                maxLines = 1,
            )
            Sprockets()
        }
        Spacer(Modifier.height(6.dp))
        BoxLabel(look, box)
    }
}

/** O quadro deitado da tira lateral: o filme corre na vertical, com as perfurações dos dois lados. */
@Composable
private fun FilmFrame(look: Look?, thumb: Bitmap?, selected: Boolean, onSelect: () -> Unit) {
    val box = remember(look?.id) { filmBoxes[look?.id ?: ""] ?: importedBox }
    val border by animateColorAsState(if (selected) FgColors.Amber else Color.Transparent, FgMotion.fade(), label = "borda do look")
    val lift by animateFloatAsState(if (selected) 1f else 0.94f, FgMotion.snappy(), label = "escala do look")
    val shown by animateFloatAsState(if (thumb != null) 1f else 0f, tween(280), label = "miniatura")
    val image = remember(thumb) { thumb?.asImageBitmap() }
    Column(
        Modifier
            .width(FRAME_WIDTH)
            .graphicsLayer {
                scaleX = lift
                scaleY = lift
            }
            .semantics { contentDescription = look?.name ?: "Natural" }
            .fgControl(HelpIds.VIDEO_LOOKS, pressScale = 0.95f, onClick = onSelect),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier
                .clip(SquircleShape(8.dp))
                .background(FILM_BASE)
                .border(2.dp, border, SquircleShape(8.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SideSprockets()
            Box(
                Modifier
                    .padding(vertical = 4.dp)
                    .size(FRAME_WIDTH - SPROCKET_WIDTH * 2, FRAME_IMAGE_HEIGHT)
                    .clip(SquircleShape(3.dp))
                    .background(Color(0xFF2A2420)),
            ) {
                if (image != null) {
                    Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown })
                }
                if (look?.imported == true) {
                    Icon(FgIcons.Import, null, tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(11.dp))
                }
            }
            SideSprockets()
        }
        BoxLabel(look, box)
    }
}

private val FRAME_WIDTH = 116.dp
private val SPROCKET_WIDTH = 10.dp
private val FRAME_IMAGE_HEIGHT = 54.dp

/** A fileira de furos do filme. */
@Composable
private fun Sprockets() {
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val hole = Size(4.dp.toPx(), 3.2.dp.toPx())
        val step = 8.dp.toPx()
        var x = 4.dp.toPx()
        while (x + hole.width < size.width) {
            drawRoundRect(Color(0xCCEDE6DA), topLeft = Offset(x, (size.height - hole.height) / 2f), size = hole, cornerRadius = CornerRadius(1.dp.toPx()))
            x += step
        }
    }
}

/** Os furos na lateral, para o filme que corre na vertical. */
@Composable
private fun SideSprockets() {
    Canvas(Modifier.width(SPROCKET_WIDTH).height(FRAME_IMAGE_HEIGHT + 8.dp)) {
        val hole = Size(3.2.dp.toPx(), 4.dp.toPx())
        val step = 8.dp.toPx()
        var y = 4.dp.toPx()
        while (y + hole.height < size.height) {
            drawRoundRect(Color(0xCCEDE6DA), topLeft = Offset((size.width - hole.width) / 2f, y), size = hole, cornerRadius = CornerRadius(1.dp.toPx()))
            y += step
        }
    }
}
