package com.fgcine.feature.video.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.turned
import com.fgcine.feature.video.CameraFrames
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.PhotoFlash
import com.fgcine.feature.video.TvState
import com.fgcine.feature.video.TvStep

/**
 * A faixa de cima, dos dois lados do furo da câmera: à esquerda, a luz e o formato; à direita, os looks e o painel
 * rápido. Nada no meio, onde está a lente.
 */
@Composable
internal fun TopBand(state: CameraState, tv: TvState, turn: Float, frames: CameraFrames, viewModel: CameraViewModel, modifier: Modifier) {
    val (left, right) = cutoutMargins()
    Row(modifier.padding(start = left, end = right), verticalAlignment = Alignment.CenterVertically) {
        FlashButton(state, turn, viewModel::cycleFlash)
        // Sem o botão de luz, o selo seria o primeiro e ficaria no canto redondo da tela, que o corta: ele entra até a
        // margem dos ícones.
        val inset by animateDpAsState(if (state.hasLightButton) 0.dp else 12.dp, FgMotion.snappy(), label = "margem do selo")
        Spacer(Modifier.width(inset.coerceAtLeast(0.dp)))
        FormatChip(state, turn, onImage = frames.image.top < 1f) {
            if (state.busy) viewModel.showNotice(state.busyText("mudar o formato")) else viewModel.open(CameraPanel.FORMATS)
        }
        Spacer(Modifier.weight(1f))
        // Enquanto a imagem está indo para a TV, isto fica à vista: a pessoa sempre sabe que a câmera aparece em outro lugar.
        AnimatedVisibility(tv.step == TvStep.READY, enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade())) {
            FgIconButton(FgIcons.Tv, HelpIds.TV_VIEW, if (tv.watching) "A TV está mostrando a câmera" else "TV conectada", { viewModel.open(CameraPanel.TV) }, active = tv.watching, rotation = turn)
        }
        AnimatedVisibility(state.mode.acceptsLook, enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade())) {
            FgIconButton(
                FgIcons.Looks, HelpIds.VIDEO_LOOKS, "Looks",
                { if (state.panel == CameraPanel.LOOKS) viewModel.closePanel() else viewModel.open(CameraPanel.LOOKS) },
                active = state.settings.lookId != null, rotation = turn,
            )
        }
        FgIconButton(FgIcons.Panel, HelpIds.CAMERA_PANEL, "Painel rápido", { viewModel.open(CameraPanel.QUICK) }, rotation = turn)
    }
}

/** Um furo num dos cantos empurra os botões daquele lado; no meio, não atrapalha ninguém. */
@Composable
private fun cutoutMargins(): Pair<androidx.compose.ui.unit.Dp, androidx.compose.ui.unit.Dp> {
    val view = LocalView.current
    val density = LocalDensity.current
    val width = LocalConfiguration.current.screenWidthDp
    val hole = view.rootWindowInsets?.displayCutout?.boundingRects?.firstOrNull { it.top == 0 }
    return remember(hole, density, width) {
        val edge = 4.dp
        if (hole == null || hole.isEmpty) return@remember edge to edge
        val from = with(density) { hole.left.toDp() }
        val to = with(density) { hole.right.toDp() }
        val full = width.dp
        when {
            to < 100.dp -> to + edge to edge
            from > full - 100.dp -> edge to full - from + edge
            else -> edge to edge
        }
    }
}

/** A câmera da frente não tem flash, mas a tela serve de luz para a foto. */
private val CameraState.hasLightButton: Boolean get() = usesFlash && (offer.hasFlash || photoCapture && isFront)

/** A luz: no vídeo, acende e apaga; na foto, passa por desligado, automático e ligado. */
@Composable
private fun FlashButton(state: CameraState, turn: Float, onClick: () -> Unit) {
    AnimatedVisibility(state.hasLightButton, enter = fadeIn(FgMotion.fade()) + expandHorizontally(FgMotion.snappy()), exit = fadeOut(FgMotion.fade()) + shrinkHorizontally(FgMotion.snappy())) {
        val (icon, on, name) = when {
            !state.photoCapture -> Triple(FgIcons.Torch, state.torch, if (state.torch) "Apagar a luz" else "Acender a luz")
            state.flash == PhotoFlash.AUTO -> Triple(FgIcons.FlashAuto, true, "Flash automático")
            state.flash == PhotoFlash.ON -> Triple(FgIcons.Flash, true, "Flash ligado")
            state.flash == PhotoFlash.TORCH -> Triple(FgIcons.Torch, true, "Luz contínua")
            else -> Triple(FgIcons.FlashOff, false, "Flash desligado")
        }
        FgIconButton(icon, HelpIds.VIDEO_FLASH, name, onClick, active = on, rotation = turn)
    }
}

/** O formato em uso, em duas linhas dentro de um quadrado: assim ele gira no lugar com o celular. Toque abre os formatos. */
@Composable
private fun FormatChip(state: CameraState, turn: Float, onImage: Boolean, onClick: () -> Unit) {
    val (top, bottom) = formatLines(state)
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = "Formato: $top, $bottom" }
            .fgControl(HelpIds.VIDEO_HUD_FORMAT, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            // Sobre a imagem, o selo tem fundo próprio: as letras pequenas somem num céu claro.
            Modifier.size(42.dp).turned(turn).clip(FgShapes.Small).background(if (onImage) FgColors.Glass else Color.Transparent).border(1.dp, Color.White.copy(alpha = 0.28f), FgShapes.Small),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // "1080p" é o mais comprido: um ponto menor, ele não encosta na borda do selo.
            Text(top, style = FgType.Tiny.copy(color = FgColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = if (top.length > 4) 11.sp else 12.sp, lineHeight = 14.sp, letterSpacing = if (top.length > 4) (-0.2).sp else 0.sp), maxLines = 1, softWrap = false)
            Text(bottom, style = FgType.Tiny.copy(fontSize = 11.sp, lineHeight = 13.sp), maxLines = 1, softWrap = false)
        }
    }
}

internal fun formatLines(state: CameraState): Pair<String, String> {
    val s = state.settings
    return when {
        state.photoCapture -> {
            val high = state.offer.highResMegapixels?.takeIf { s.photoHighRes && state.mode.takesHighRes }
            s.photoAspect to if (high != null) "$high MP" else "foto"
        }
        state.slow -> {
            val chosen = state.offer.slow.firstOrNull { it.fps == s.slowFps } ?: state.offer.slow.firstOrNull()
            if (chosen == null) "lenta" to "não há" else FormatRules.label(chosen.width, chosen.height) to "${chosen.fps}"
        }
        state.lapse -> FormatRules.label(s.width, s.height) to "${s.lapseSpeed}×"
        else -> FormatRules.label(s.width, s.height) to "${s.fps}"
    }
}

/** Os modos em que a foto pode usar todos os pontos do sensor. */
internal val com.fgcine.feature.video.CameraMode.takesHighRes: Boolean
    get() = this == com.fgcine.feature.video.CameraMode.FOTO || this == com.fgcine.feature.video.CameraMode.PRO
