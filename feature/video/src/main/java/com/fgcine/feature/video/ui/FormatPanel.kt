package com.fgcine.feature.video.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.MicChoice
import com.fgcine.core.capabilities.options.QualityPreset
import com.fgcine.core.capabilities.options.RateState
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgChoiceRow
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgGroup
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgInfoRow
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.Clocks
import com.fgcine.feature.video.MicSelector
import java.util.Locale

/** O formato do que vai ser gravado ou fotografado, aberto pelo selo do alto da câmera. */
@Composable
internal fun FormatPanel(state: CameraState, viewModel: CameraViewModel, visible: Boolean) {
    FgSheet(visible, viewModel::closePanel, title = if (state.photoCapture) "Formato da foto" else "Formato do vídeo") {
        when {
            state.photoCapture -> PhotoFormat(state, viewModel, title = null)
            state.slow -> SlowFormat(state, viewModel)
            else -> VideoFormat(state, viewModel, title = null)
        }
        FgButton("Todos os ajustes", HelpIds.VIDEO_SETTINGS, { viewModel.open(CameraPanel.SETTINGS) }, Modifier.fillMaxWidth(), icon = FgIcons.Settings)
    }
}

/** Resolução, taxa e proporção do vídeo. O que a câmera não anuncia aparece marcado e é testado quando se toca. */
@Composable
internal fun VideoFormat(state: CameraState, viewModel: CameraViewModel, title: String?) {
    val s = state.settings
    val offer = state.offer
    val live by viewModel.telemetry.collectAsStateWithLifecycle()
    val room = if (live.remainingSeconds > 0) " Cabem mais ${Clocks.remaining(live.remainingSeconds)} no celular." else ""
    FgGroup(title, note = "Um minuto ocupa cerca de ${offer.megabytesPerMinute} MB.$room") {
        FgChoiceRow("Resolução", HelpIds.VIDEO_RESOLUTION, offer.sizes, { it.label }, { it.width == s.width && it.height == s.height }, onSelect = viewModel::chooseSize)
        FgDivider()
        if (state.lapse) {
            FgInfoRow("Quadros por segundo", "${FormatRules.PLAYBACK_RATE}", HelpIds.VIDEO_FPS)
        } else {
            val untested = offer.rates.any { it.state == RateState.TESTAR }
            val refused = offer.rates.any { it.state == RateState.RECUSADA }
            FgChoiceRow(
                "Quadros por segundo", HelpIds.VIDEO_FPS, offer.rates, { "${it.fps}" }, { it.fps == s.fps },
                mark = {
                    when (it.state) {
                        RateState.TESTAR -> "testar"
                        RateState.RECUSADA -> "não deu"
                        RateState.IMPEDIDA -> "sem look"
                        RateState.PRONTA -> null
                    }
                },
                dimmed = { it.state != RateState.PRONTA },
                note = when {
                    untested -> "A câmera não anuncia as taxas marcadas com “testar”. Toque numa delas e o app descobre se ela consegue."
                    refused -> "A taxa marcada com “não deu” já foi testada aqui e a câmera não entregou. Toque para tentar de novo."
                    else -> null
                },
                onSelect = viewModel::chooseRate,
            )
        }
        FgDivider()
        FgChoiceRow("Proporção", HelpIds.CAMERA_ASPECT, Aspects.video, { it.label }, { it.id == s.videoAspect }) { choice -> viewModel.updateSettings { it.copy(videoAspect = choice.id) } }
        if (offer.route == RouteKind.DIRETO && !state.lapse) {
            FgDivider()
            Text("Nesta taxa a imagem vai direto da câmera para o arquivo, sem look e só em 16:9.", style = FgType.Secondary, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
}

@Composable
internal fun SlowFormat(state: CameraState, viewModel: CameraViewModel) {
    val options = state.offer.slow
    FgGroup(null, note = "A câmera lenta grava sem som.") {
        if (options.isEmpty()) {
            Text("Esta câmera não tem câmera lenta.", style = FgType.Body, modifier = Modifier.padding(vertical = 12.dp))
        } else {
            val chosen = options.firstOrNull { it.fps == state.settings.slowFps } ?: options.first()
            FgChoiceRow("Quanto mais devagar", HelpIds.SLOW_SPEED, options, { it.label }, { it.fps == chosen.fps }) { choice -> viewModel.updateSettings { it.copy(slowFps = choice.fps) } }
            FgDivider()
            FgInfoRow("Resolução", FormatRules.label(chosen.width, chosen.height), HelpIds.VIDEO_RESOLUTION)
            FgDivider()
            FgInfoRow("A câmera grava", "${chosen.fps} quadros por segundo", HelpIds.VIDEO_FPS)
        }
    }
}

@Composable
internal fun PhotoFormat(state: CameraState, viewModel: CameraViewModel, title: String?) {
    val s = state.settings
    FgGroup(title) {
        FgChoiceRow("Proporção", HelpIds.CAMERA_ASPECT, Aspects.photo, { it.label }, { it.id == s.photoAspect }) { choice -> viewModel.updateSettings { it.copy(photoAspect = choice.id) } }
        state.offer.highResMegapixels?.let { megapixels ->
            FgDivider()
            FgToggleRow("Alta resolução", HelpIds.PHOTO_HIGH_RES, s.photoHighRes, "$megapixels megapixels, nos modos Foto e Pro. Melhor com bastante luz.") { on -> viewModel.updateSettings { it.copy(photoHighRes = on) } }
        }
        FgDivider()
        FgToggleRow("Foto natural", HelpIds.PHOTO_NATURAL, s.naturalPhoto, "Pede à câmera o mínimo de tratamento na imagem.") { on -> viewModel.updateSettings { it.copy(naturalPhoto = on) } }
    }
}

/** Codec, qualidade e o que muda no arquivo do vídeo. */
@Composable
internal fun VideoFile(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    val offer = state.offer
    val cap = if (offer.bitrateCapMbps > 0) " O codificador deste celular vai até ${offer.bitrateCapMbps} Mbps." else ""
    FgGroup("Arquivo", note = "Agora: ${"%.0f".format(Locale.ROOT, offer.bitrateBps / 1e6)} Mbps.$cap") {
        FgChoiceRow("Qualidade", HelpIds.VIDEO_QUALITY, QualityPreset.entries, { it.label }, { it == s.quality }) { choice -> viewModel.updateSettings { it.copy(quality = choice) } }
        FgDivider()
        FgChoiceRow("Codec", HelpIds.VIDEO_CODEC, offer.codecs, { it.label }, { it.mime == s.mime }) { choice -> viewModel.updateSettings { it.copy(mime = choice.mime) } }
        FgDivider()
        FgChoiceRow("Quadro inteiro a cada", HelpIds.VIDEO_GOP, listOf(0.5, 1.0, 2.0), { if (it == 0.5) "½ s" else "${it.toInt()} s" }, { it == s.gopSeconds }) { choice -> viewModel.updatePrefs { it.copy(gopSeconds = choice) } }
    }
    FgGroup("Imagem") {
        FgToggleRow(
            "Estabilização", HelpIds.VIDEO_STABILIZATION, s.stabilization && offer.canSteady,
            if (offer.canSteady) "Tira o tremor da mão. Fecha um pouco o quadro." else "Nesta resolução e nesta taxa, a câmera só grava sem ela.",
            enabled = offer.canSteady,
        ) { on -> viewModel.updateSettings { it.copy(stabilization = on) } }
        FgDivider()
        FgToggleRow("Log (FG Flat)", HelpIds.VIDEO_LOG, s.logVideo, "Imagem de baixo contraste, para tratar a cor na edição. Grava sem look.") { on -> viewModel.updateSettings { it.copy(logVideo = on) } }
        if (s.logVideo) {
            FgDivider()
            FgToggleRow("Ver a cor corrigida", HelpIds.VIDEO_LOG_VIEW, s.logViewCorrected, "Só na tela. O arquivo continua em log.") { on -> viewModel.updatePrefs { it.copy(logViewCorrected = on) } }
        }
        if (offer.canKeepRate) {
            FgDivider()
            FgToggleRow("Segurar a taxa no calor", HelpIds.VIDEO_KEEP_RATE, s.keepRateWhenHot, "Pede à câmera para não reduzir os quadros quando o celular esquenta.") { on -> viewModel.updateSettings { it.copy(keepRateWhenHot = on) } }
        }
    }
}

/** De onde vem o som, o quanto dele e o que tirar. O medidor mostra o efeito na hora. */
@Composable
internal fun SoundPanel(state: CameraState, viewModel: CameraViewModel, visible: Boolean) {
    FgSheet(visible, viewModel::closePanel, title = "Som") { SoundControls(state, viewModel) }
}

@Composable
internal fun SoundControls(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    FgGroup(null, note = if (state.hasAudioPermission) null else "Falta a permissão do microfone: os vídeos saem sem som.") {
        val choices = MicChoice.entries.filter { it != MicChoice.BLUETOOTH || state.bluetoothAvailable || s.micChoice == MicChoice.BLUETOOTH }
        FgChoiceRow(
            "Microfone", HelpIds.VIDEO_MIC, choices, { it.label }, { it == s.micChoice },
            note = "Em uso: ${MicSelector.describe(state.mic)}." + if (s.micChoice == MicChoice.AUTOMATICO) " Um microfone plugado entra sozinho." else "",
            onSelect = viewModel::setMicChoice,
        )
        FgDivider()
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fgControl(HelpIds.SOUND_GAIN, pressScale = 1f, enabled = false) { }, verticalAlignment = Alignment.CenterVertically) {
                Text("Volume da captação", style = FgType.Label, modifier = Modifier.weight(1f))
                Text(gainLabel(s.micGainDb), style = FgType.Label.copy(color = if (s.micGainDb == 0) FgColors.TextSecondary else FgColors.Amber), textAlign = TextAlign.End, modifier = Modifier.width(72.dp))
            }
            FgSlider(s.micGainDb.toFloat(), -12f..24f, HelpIds.SOUND_GAIN, { v -> viewModel.updatePrefs { it.copy(micGainDb = Math.round(v)) } }, steps = 35, origin = 0f, description = "Volume da captação")
        }
        FgDivider()
        FgToggleRow("Tirar o vento", HelpIds.SOUND_WIND, s.windCut, "Corta o ronco grave do vento e do manuseio.") { on -> viewModel.updatePrefs { it.copy(windCut = on) } }
    }
    FgGroup(null) {
        FgChoiceRow("Qualidade do som", HelpIds.VIDEO_AUDIO_QUALITY, listOf(256, 320), { "$it kbps" }, { it == s.audioKbps }) { choice -> viewModel.updatePrefs { it.copy(audioKbps = choice) } }
        FgDivider()
        FgToggleRow("Nível do som antes de gravar", HelpIds.SOUND_METER, s.soundMeter, "Mantém o microfone ligado com a câmera aberta, para mostrar o medidor.") { on -> viewModel.updatePrefs { it.copy(soundMeter = on) } }
    }
}

private fun gainLabel(db: Int): String = when {
    db == 0 -> "normal"
    db > 0 -> "+$db dB"
    else -> "−${-db} dB"
}
