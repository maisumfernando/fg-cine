package com.fgcine.feature.video.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.turned
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.LightScene
import com.fgcine.feature.video.ProParam
import com.fgcine.feature.video.ProScales
import kotlin.math.roundToInt

/** A faixa do modo: o que é próprio dele e se mexe o tempo todo. O resto está no painel rápido e nos ajustes. */
@Composable
internal fun ModeStrip(state: CameraState, viewModel: CameraViewModel, turn: Float, param: ProParam?, onParam: (ProParam) -> Unit, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        when (state.mode) {
            CameraMode.PRO -> ProCells(state, viewModel, turn, param, onParam)
            CameraMode.LUZ -> LightScene.entries.forEach { scene ->
                StripCell(null, scene.label, active = scene == state.lightScene, turn, HelpIds.LIGHT_SCENE, icon = scene.icon, enabled = !state.busy) {
                    viewModel.updatePrefs { it.copy(lightScene = scene.name) }
                }
            }
            CameraMode.LENTA -> state.offer.slow.forEach { option ->
                val chosen = (state.offer.slow.firstOrNull { it.fps == state.settings.slowFps } ?: state.offer.slow.first()).fps
                StripCell("${option.fps} fps", option.label, active = option.fps == chosen, turn, HelpIds.SLOW_SPEED, enabled = !state.busy) {
                    viewModel.updateSettings { it.copy(slowFps = option.fps) }
                }
            }
            CameraMode.LAPSO -> FormatRules.lapseSpeeds.forEach { speed ->
                StripCell(null, "$speed×", active = speed == state.settings.lapseSpeed, turn, HelpIds.LAPSE_SPEED, enabled = !state.busy) {
                    viewModel.updatePrefs { it.copy(lapseSpeed = speed) }
                }
            }
            CameraMode.RETRATO -> BlurControl(state, viewModel, turn)
            else -> Unit
        }
    }
}

private val LightScene.icon: ImageVector
    get() = when (this) {
        LightScene.CARROS -> FgIcons.LightTrail
        LightScene.PINTURA -> FgIcons.Torch
        LightScene.AGUA -> FgIcons.Drop
        LightScene.ESTRELAS -> FgIcons.Star
    }

/** Os controles do modo Pro com o valor de agora. O primeiro diz se o disparador grava ou fotografa. */
@Composable
private fun RowScope.ProCells(state: CameraState, viewModel: CameraViewModel, turn: Float, open: ProParam?, onParam: (ProParam) -> Unit) {
    val photo = state.settings.proPhoto
    StripCell(null, if (photo) "Foto" else "Vídeo", active = false, turn, HelpIds.PRO_TARGET, icon = if (photo) FgIcons.Camera else FgIcons.Video, enabled = !state.busy) {
        viewModel.updateSettings { it.copy(proPhoto = !it.proPhoto) }
    }
    val live by viewModel.telemetry.collectAsStateWithLifecycle()
    val manual = state.manual
    ProParam.entries.forEach { param ->
        val offer = state.offer
        val available = when (param) {
            ProParam.ISO -> offer.isoRange != null
            ProParam.OBTURADOR -> offer.exposureRangeNs != null
            ProParam.EV -> offer.evRange.first != offer.evRange.last && !(manual.iso != null && manual.exposureNs != null)
            ProParam.BRANCO -> offer.whiteBalance
            ProParam.FOCO -> offer.nearestFocus > 0f
        }
        val automatic = ProScales.isAutomatic(param, manual)
        val value = when (param) {
            ProParam.ISO -> (manual.iso ?: live.iso)?.toString()
            ProParam.OBTURADOR -> (manual.exposureNs ?: live.exposureNs)?.let(ProScales::shutterLabel)
            ProParam.EV -> ProScales.evLabel(manual.evSteps, offer.evStep)
            ProParam.BRANCO -> manual.kelvin?.let { "${it}K" }
            ProParam.FOCO -> manual.focusDiopters?.let(ProScales::focusLabel)
        } ?: "Auto"
        StripCell(param.label, value, active = open == param, turn, param.helpId, enabled = available, set = !automatic) { onParam(param) }
    }
}

/**
 * Uma célula da faixa: nome pequeno em cima e valor embaixo, ou um ícone com o nome. O conteúdo gira no lugar.
 * @param set o valor foi escolhido à mão (e não é o automático).
 */
@Composable
private fun RowScope.StripCell(
    title: String?,
    value: String,
    active: Boolean,
    turn: Float,
    helpId: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    set: Boolean = false,
    onClick: () -> Unit,
) {
    val color by animateColorAsState(if (active || set) FgColors.Amber else FgColors.TextPrimary, FgMotion.fade(), label = "valor")
    val back by animateColorAsState(if (active) Color.White.copy(alpha = 0.12f) else Color.Transparent, FgMotion.fade(), label = "fundo")
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .alpha(if (enabled) 1f else 0.4f)
            .semantics(mergeDescendants = true) {
                contentDescription = if (title != null) "$title: $value" else value
                selected = active
            }
            .fgControl(helpId, enabled = enabled, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 1.dp, vertical = 2.dp)
            .clip(FgShapes.Medium)
            .background(back),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.turned(turn), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (icon != null) 3.dp else 2.dp)) {
            if (icon != null) Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
            if (title != null) Text(title, style = FgType.Tiny.copy(color = FgColors.TextSecondary, fontSize = 10.5.sp, lineHeight = 13.sp), maxLines = 1, softWrap = false)
            Text(
                value,
                style = if (icon != null) FgType.Tiny.copy(color = color) else FgType.Label.copy(color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Quanto o fundo do retrato desfoca. O visor mostra na hora. */
@Composable
private fun RowScope.BlurControl(state: CameraState, viewModel: CameraViewModel, turn: Float) {
    Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(FgIcons.Portrait, null, tint = FgColors.TextSecondary, modifier = Modifier.size(22.dp).turned(turn))
        FgSlider(state.settings.portraitBlur, 0f..1f, HelpIds.PORTRAIT_BLUR, { v -> viewModel.updatePrefs { it.copy(portraitBlur = v) } }, Modifier.weight(1f), description = "Desfoque do fundo")
        Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
            Text("${(state.settings.portraitBlur * 100).roundToInt()}%", style = FgType.Tiny.copy(color = FgColors.TextPrimary), maxLines = 1, softWrap = false, modifier = Modifier.turned(turn))
        }
    }
}
