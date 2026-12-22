package com.fgcine.feature.video.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.TvState
import com.fgcine.feature.video.TvStep

/**
 * Um atalho do painel.
 * @param value o que está valendo, quando não é só ligado ou desligado.
 */
private class Tile(val icon: ImageVector, val label: String, val helpId: String, val on: Boolean, val value: String? = null, val enabled: Boolean = true, val onClick: () -> Unit)

/** O que mais se liga e desliga com a câmera na mão. Só aparece o que serve no modo de agora. */
@Composable
internal fun QuickPanel(state: CameraState, tv: TvState, viewModel: CameraViewModel, nav: CameraNav, helpMode: Boolean, visible: Boolean) {
    FgSheet(visible, viewModel::closePanel, title = "Painel rápido") {
        val tiles = tiles(state, tv, viewModel, nav, helpMode)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth > 480.dp) 6 else 4
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                tiles.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { TileButton(it, Modifier.weight(1f)) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        FgButton("Todos os ajustes", HelpIds.VIDEO_SETTINGS, { viewModel.open(CameraPanel.SETTINGS) }, Modifier.fillMaxWidth().padding(top = 6.dp), icon = FgIcons.Settings, enabled = !state.busy)
    }
}

private fun tiles(state: CameraState, tv: TvState, viewModel: CameraViewModel, nav: CameraNav, helpMode: Boolean): List<Tile> = buildList {
    val s = state.settings
    val photo = state.photoCapture
    val free = !state.busy
    if (photo) {
        val timers = listOf(0, 3, 5, 10)
        add(Tile(FgIcons.Timer, "Temporizador", HelpIds.PHOTO_TIMER, s.photoTimer > 0, if (s.photoTimer > 0) "${s.photoTimer} s" else null, free) {
            viewModel.updatePrefs { it.copy(photoTimer = timers[(timers.indexOf(it.photoTimer) + 1) % timers.size]) }
        })
        add(Tile(FgIcons.Aspect, "Proporção", HelpIds.CAMERA_ASPECT, s.photoAspect != Aspects.photo.first().id, s.photoAspect, free) {
            val next = Aspects.photo[(Aspects.photo.indexOfFirst { it.id == s.photoAspect } + 1) % Aspects.photo.size].id
            viewModel.updateSettings { it.copy(photoAspect = next) }
        })
        if (state.mode.takesHighRes && state.offer.highResMegapixels != null) {
            add(Tile(FgIcons.HighRes, "Alta resolução", HelpIds.PHOTO_HIGH_RES, s.photoHighRes, "${state.offer.highResMegapixels} MP".takeIf { s.photoHighRes }, free) { viewModel.updateSettings { it.copy(photoHighRes = !it.photoHighRes) } })
        }
        if (state.mode == CameraMode.FOTO || state.mode == CameraMode.RETRATO) {
            add(Tile(FgIcons.Smile, "Foto no sorriso", HelpIds.PHOTO_SMILE, s.smileShutter, enabled = free) { viewModel.updatePrefs { it.copy(smileShutter = !it.smileShutter) } })
        }
        if (state.mode.takesHighRes) add(Tile(FgIcons.Natural, "Foto natural", HelpIds.PHOTO_NATURAL, s.naturalPhoto, enabled = free) { viewModel.updateSettings { it.copy(naturalPhoto = !it.naturalPhoto) } })
    } else {
        if (!state.slow) {
            add(Tile(FgIcons.Aspect, "Proporção", HelpIds.CAMERA_ASPECT, s.videoAspect != Aspects.video.first().id, s.videoAspect, free) {
                val next = Aspects.video[(Aspects.video.indexOfFirst { it.id == s.videoAspect } + 1) % Aspects.video.size].id
                viewModel.updateSettings { it.copy(videoAspect = next) }
            })
            add(Tile(FgIcons.Stabilization, "Estabilização", HelpIds.VIDEO_STABILIZATION, s.stabilization && state.offer.canSteady, enabled = free && state.offer.canSteady) { viewModel.updateSettings { it.copy(stabilization = !it.stabilization) } })
        }
        if (state.recording) add(Tile(FgIcons.Moon, "Apagar a tela", HelpIds.VIDEO_SCREEN_OFF, false) {
            viewModel.closePanel()
            viewModel.setScreenDark(true)
        })
        if (!state.lapse && !state.slow) add(Tile(FgIcons.Mic, "Som", HelpIds.VIDEO_MIC, false, state.mic?.kind?.shortLabel) { viewModel.open(CameraPanel.SOUND) })
    }
    add(Tile(FgIcons.Tv, "Ver na TV", HelpIds.TV_VIEW, tv.step == TvStep.READY, if (tv.watching) "mostrando" else if (tv.step == TvStep.READY) "conectada" else null) { viewModel.open(CameraPanel.TV) })
    add(Tile(FgIcons.Grid, "Grade", HelpIds.VIDEO_GRID, s.grid) { viewModel.updatePrefs { it.copy(grid = !it.grid) } })
    add(Tile(FgIcons.Level, "Nível", HelpIds.CAMERA_LEVEL, s.level) { viewModel.updatePrefs { it.copy(level = !it.level) } })
    add(Tile(FgIcons.Peaking, "Realce de foco", HelpIds.VIDEO_PEAKING, s.peaking) { viewModel.updatePrefs { it.copy(peaking = !it.peaking) } })
    add(Tile(FgIcons.Zebra, "Zebra", HelpIds.VIDEO_ZEBRA, s.zebra) { viewModel.updatePrefs { it.copy(zebra = !it.zebra) } })
    add(Tile(FgIcons.Histogram, "Histograma", HelpIds.VIDEO_HISTOGRAM, s.histogram) { viewModel.updatePrefs { it.copy(histogram = !it.histogram) } })
    add(Tile(FgIcons.Pulse, "Dados técnicos", HelpIds.CAMERA_DATA, s.technicalData) { viewModel.updatePrefs { it.copy(technicalData = !it.technicalData) } })
    if (state.mode == CameraMode.PROMPTER) add(Tile(FgIcons.TextSize, "Texto do teleprompter", HelpIds.PROMPTER_SETTINGS, false) {
        viewModel.closePanel()
        nav.openPrompterSettings()
    })
    add(Tile(FgIcons.Waveform, "Comandos de voz", HelpIds.VOICE_COMMANDS, s.voiceCommands) { viewModel.updatePrefs { it.copy(voiceCommands = !it.voiceCommands) } })
    add(Tile(FgIcons.Help, "Modo ajuda", HelpIds.VIDEO_HELP_MODE, helpMode) {
        viewModel.closePanel()
        nav.toggleHelp()
    })
}

@Composable
private fun TileButton(tile: Tile, modifier: Modifier) {
    val color by animateColorAsState(if (tile.on) FgColors.Amber else FgColors.TextPrimary, FgMotion.fade(), label = "ícone")
    val back by animateColorAsState(if (tile.on) FgColors.AmberSoft else FgColors.CardHigh, FgMotion.fade(), label = "fundo")
    Column(
        modifier
            .alpha(if (tile.enabled) 1f else 0.4f)
            .semantics(mergeDescendants = true) {
                contentDescription = tile.label
                stateDescription = tile.value ?: if (tile.on) "Ligado" else "Desligado"
            }
            .fgControl(tile.helpId, enabled = tile.enabled, onClick = tile.onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(54.dp).clip(CircleShape).background(back), contentAlignment = Alignment.Center) { Icon(tile.icon, null, tint = color, modifier = Modifier.size(24.dp)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tile.label, style = FgType.Tiny.copy(color = FgColors.TextPrimary), textAlign = TextAlign.Center, maxLines = 2)
            if (tile.value != null) Text(tile.value, style = FgType.Tiny.copy(color = if (tile.on) FgColors.Amber else FgColors.TextTertiary), maxLines = 1)
        }
    }
}
