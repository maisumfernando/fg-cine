package com.fgcine.feature.video.ui

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Size
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as DrawSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.rememberFgHaptics
import com.fgcine.designsystem.turned
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * O disparador e os dois botões dos lados. Parado: a última captura e a troca de câmera. Gravando: pausar e fotografar.
 */
@Composable
internal fun ShutterRow(state: CameraState, viewModel: CameraViewModel, nav: CameraNav, turn: Float, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Side(state.recording) { recording ->
            if (recording) {
                SideButton(if (state.paused) FgIcons.Play else FgIcons.Pause, if (state.paused) "Continuar a gravação" else "Pausar a gravação", HelpIds.VIDEO_PAUSE, turn, highlight = state.paused, onClick = viewModel::togglePause)
            } else {
                GalleryThumb(state, turn) { if (state.latestCapture != null) nav.openLatest() else nav.openGallery() }
            }
        }
        Shutter(state, viewModel)
        Side(state.recording) { recording ->
            if (recording) {
                SideButton(FgIcons.Camera, "Tirar uma foto sem parar o vídeo", HelpIds.VIDEO_SNAPSHOT, turn, onClick = viewModel::snapshotWhileRecording)
            } else if (state.canFlip) {
                FlipButton(state.isFront, turn, viewModel::flip)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Side(recording: Boolean, content: @Composable (Boolean) -> Unit) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        AnimatedContent(
            recording,
            transitionSpec = { (fadeIn(FgMotion.fade()) + scaleIn(FgMotion.snappy(), 0.7f)) togetherWith (fadeOut(FgMotion.fade(120)) + scaleOut(FgMotion.fade(120), 0.7f)) },
            contentAlignment = Alignment.Center,
            label = "botão do lado",
        ) { content(it) }
    }
}

@Composable
private fun SideButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, helpId: String, turn: Float, highlight: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(SIDE).semantics { contentDescription = description }.fgControl(helpId, onClick = onClick).clip(CircleShape).background(FgColors.CardHigh),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (highlight) FgColors.Amber else FgColors.TextPrimary, modifier = Modifier.size(24.dp).turned(turn)) }
}

@Composable
private fun FlipButton(isFront: Boolean, turn: Float, onFlip: () -> Unit) {
    // Cada troca dá meia volta no ícone, sempre para o mesmo lado.
    var turns by remember { mutableIntStateOf(0) }
    var before by remember { mutableStateOf(isFront) }
    LaunchedEffect(isFront) {
        if (before != isFront) turns++
        before = isFront
    }
    val spin by animateFloatAsState(turns * 180f, FgMotion.snappy(), label = "virar")
    Box(
        Modifier.size(SIDE).semantics { contentDescription = if (isFront) "Usar a câmera traseira" else "Usar a câmera frontal" }.fgControl(HelpIds.VIDEO_FLIP, onClick = onFlip).clip(CircleShape).background(FgColors.CardHigh),
        contentAlignment = Alignment.Center,
    ) { Icon(FgIcons.Flip, null, tint = FgColors.TextPrimary, modifier = Modifier.size(24.dp).turned(turn + spin)) }
}

/** A última captura. Enquanto uma foto está sendo finalizada, um arco gira em volta. */
@Composable
private fun GalleryThumb(state: CameraState, turn: Float, onOpen: () -> Unit) {
    val context = LocalContext.current
    var thumb by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(state.latestCapture) {
        val uri = state.latestCapture
        thumb = if (uri == null) null else withContext(Dispatchers.IO) { runCatching { loadThumb(context, uri) }.getOrNull() } ?: thumb
    }
    Box(Modifier.size(SIDE + 10.dp), contentAlignment = Alignment.Center) {
        if (state.developing > 0) {
            val spin by rememberInfiniteTransition(label = "acabamento").animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart), label = "arco")
            Canvas(Modifier.fillMaxSize()) {
                drawArc(FgColors.Amber, spin, 90f, false, Offset(1.dp.toPx(), 1.dp.toPx()), DrawSize(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        AnimatedContent(
            thumb,
            Modifier
                .size(SIDE)
                .semantics { contentDescription = "Galeria" }
                .fgControl(HelpIds.VIDEO_GALLERY, onClick = onOpen)
                .clip(if (thumb == null) CircleShape else FgShapes.Medium)
                .background(FgColors.CardHigh),
            transitionSpec = { (fadeIn(FgMotion.fade()) + scaleIn(FgMotion.snappy(), 1.25f)) togetherWith fadeOut(FgMotion.fade()) },
            contentAlignment = Alignment.Center,
            label = "miniatura",
        ) { image ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (image == null) {
                    Icon(FgIcons.Gallery, null, tint = FgColors.TextPrimary, modifier = Modifier.size(24.dp).turned(turn))
                } else {
                    Image(image.asImageBitmap(), null, Modifier.fillMaxSize().turned(turn), contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

private fun loadThumb(context: android.content.Context, uri: Uri): Bitmap? {
    if (uri.scheme != "file") {
        // A miniatura do MediaStore já sai pronta e em pé; um id inválido cai fora aqui.
        runCatching { ContentUris.parseId(uri) }.getOrNull() ?: return null
        return context.contentResolver.loadThumbnail(uri, Size(THUMB_PX, THUMB_PX), null)
    }
    val path = uri.path ?: return null
    if (path.endsWith(".mp4")) {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(path)
            reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB_PX, THUMB_PX)
        } finally {
            reader.release()
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val scale = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / THUMB_PX)
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(scale) })
}

/**
 * O disparador. Branco fotografa, vermelho grava; gravando, o miolo vira um quadrado. Em volta dele correm o tempo do
 * temporizador e o andamento da foto noturna. Segurar, no modo Foto, faz fotos em sequência.
 */
@Composable
private fun Shutter(state: CameraState, viewModel: CameraViewModel) {
    val helpMode by rememberUpdatedState(LocalHelpMode.current)
    val requestHelp by rememberUpdatedState(LocalHelpRequest.current)
    val latest by rememberUpdatedState(state)
    val haptics = rememberFgHaptics()
    var pressed by remember { mutableStateOf(false) }
    val running = state.recording || state.lightRunning
    val counting = state.countdown > 0

    val inner by animateDpAsState(
        when {
            running -> 30.dp
            state.burstCount > 0 -> 46.dp
            pressed -> 56.dp
            else -> 62.dp
        },
        FgMotion.snappy(), label = "miolo",
    )
    val corner by animateDpAsState(if (running) 8.dp else 31.dp, FgMotion.snappy(), label = "canto")
    val color by animateColorAsState(if (state.photoCapture) Color.White else FgColors.RecRed, FgMotion.fade(), label = "cor")
    val ring by animateColorAsState(if (counting || state.nightProgress != null) Color.White.copy(alpha = 0.35f) else Color.White, FgMotion.fade(), label = "anel")
    val progress by animateFloatAsState(
        when {
            state.nightProgress != null -> state.nightProgress
            counting && state.settings.photoTimer > 0 -> 1f - (state.countdown - 1f) / state.settings.photoTimer
            else -> 0f
        },
        if (counting) tween(950, easing = LinearEasing) else FgMotion.fade(120), label = "andamento",
    )
    val description = when {
        counting -> "Cancelar o temporizador"
        state.recording -> "Parar a gravação"
        state.lightRunning -> "Terminar a foto"
        state.photoCapture -> "Tirar foto"
        else -> "Gravar vídeo"
    }

    fun press() {
        val now = latest
        // A vibração de começar toca antes de o som ser gravado; a de parar, só depois de o arquivo fechar.
        if (!now.photoCapture && !now.recording) haptics.recordStart()
        viewModel.shutter()
    }
    Box(
        Modifier
            .size(84.dp)
            .semantics {
                contentDescription = description
                role = Role.Button
                onClick(description) {
                    press()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val id = if (latest.photoCapture) HelpIds.PHOTO_SHUTTER else HelpIds.VIDEO_RECORD
                    pressed = true
                    val held = awaitLongPressOrCancellation(down.id)
                    if (held != null) {
                        if (helpMode || latest.mode != CameraMode.FOTO) {
                            requestHelp(id)
                        } else {
                            viewModel.startBurst()
                        }
                        // Até o dedo sair, mesmo que escorregue: a sequência só para ao soltar.
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        viewModel.endBurst()
                    } else if (currentEvent.changes.none { it.pressed } && currentEvent.changes.any { it.id == down.id && it.position.x in 0f..size.width.toFloat() && it.position.y in 0f..size.height.toFloat() }) {
                        if (helpMode) requestHelp(id) else press()
                    }
                    pressed = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(80.dp)) {
            val line = 3.5.dp.toPx()
            drawCircle(ring, size.minDimension / 2 - line / 2, style = Stroke(line))
            if (progress > 0.001f) drawArc(FgColors.Amber, -90f, 360f * progress, false, Offset(line / 2, line / 2), DrawSize(size.width - line, size.height - line), style = Stroke(line, cap = StrokeCap.Round))
        }
        Box(Modifier.size(inner).graphicsLayer { alpha = if (counting) 0f else 1f }.clip(RoundedCornerShape(corner)).background(color))
        if (counting) Icon(FgIcons.Close, null, tint = Color.White, modifier = Modifier.size(28.dp))
    }
}

private val SIDE = 54.dp
private const val THUMB_PX = 192
