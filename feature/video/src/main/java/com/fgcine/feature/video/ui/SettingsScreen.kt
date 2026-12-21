package com.fgcine.feature.video.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgAsk
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgChip
import com.fgcine.designsystem.FgChoiceRow
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgGroup
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgInfoRow
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgPage
import com.fgcine.designsystem.FgTextField
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.VoiceCommand

/** As páginas dos ajustes. Cada uma cabe numa ideia só. */
private enum class SettingsPage(val title: String) {
    ROOT("Ajustes"), VIDEO("Vídeo"), PHOTO("Foto"), SOUND("Som"), VIEW("Visor"), BEHAVIOR("Comportamento"), FILES("Projeto e arquivos"), VOICE("Comandos de voz"), ABOUT("Sobre o app")
}

@Composable
internal fun SettingsScreen(state: CameraState, viewModel: CameraViewModel, nav: CameraNav) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.ROOT) }
    val back = { if (page == SettingsPage.ROOT) viewModel.closePanel() else page = SettingsPage.ROOT }
    BackHandler(onBack = back)
    AnimatedContent(
        page,
        transitionSpec = {
            val deeper = targetState != SettingsPage.ROOT
            (slideInHorizontally(FgMotion.sheetOffset) { if (deeper) it / 3 else -it / 5 } + fadeIn(FgMotion.fade())) togetherWith
                (slideOutHorizontally(FgMotion.sheetOffset) { if (deeper) -it / 5 else it / 3 } + fadeOut(FgMotion.fade(160)))
        },
        label = "página dos ajustes",
    ) { shown ->
        FgPage(shown.title, back) {
            when (shown) {
                SettingsPage.ROOT -> Root(state, viewModel, nav) { page = it }
                SettingsPage.VIDEO -> {
                    VideoFormat(state, viewModel, title = "Formato")
                    VideoFile(state, viewModel)
                }
                SettingsPage.PHOTO -> Photo(state, viewModel)
                SettingsPage.SOUND -> SoundControls(state, viewModel)
                SettingsPage.VIEW -> View(state, viewModel)
                SettingsPage.BEHAVIOR -> Behavior(state, viewModel)
                SettingsPage.FILES -> Files(state, viewModel)
                SettingsPage.VOICE -> Voice(state, viewModel)
                SettingsPage.ABOUT -> About(viewModel, nav)
            }
        }
    }
}

@Composable
private fun Root(state: CameraState, viewModel: CameraViewModel, nav: CameraNav, open: (SettingsPage) -> Unit) {
    val s = state.settings
    val tools = listOf(s.grid to "grade", s.level to "nível", s.peaking to "foco", s.zebra to "zebra", s.histogram to "histograma", s.technicalData to "dados").filter { it.first }.map { it.second }
    FgGroup("Captura") {
        FgListRow("Vídeo", HelpIds.VIDEO_SETTINGS, { open(SettingsPage.VIDEO) }, icon = FgIcons.Video, value = "${com.fgcine.core.capabilities.options.FormatRules.label(s.width, s.height)} a ${s.fps}")
        FgDivider()
        FgListRow("Foto", HelpIds.VIDEO_SETTINGS, { open(SettingsPage.PHOTO) }, icon = FgIcons.Camera, value = s.photoAspect)
        FgDivider()
        FgListRow("Som", HelpIds.VIDEO_MIC, { open(SettingsPage.SOUND) }, icon = FgIcons.Mic, value = state.mic?.kind?.shortLabel)
        FgDivider()
        FgListRow("Visor", HelpIds.VIDEO_SETTINGS, { open(SettingsPage.VIEW) }, icon = FgIcons.Eye, value = when (tools.size) { 0 -> "limpo"; 1 -> tools[0]; else -> "${tools.size} ligados" })
    }
    FgGroup("Uso") {
        FgListRow("Comportamento", HelpIds.VIDEO_SETTINGS, { open(SettingsPage.BEHAVIOR) }, icon = FgIcons.Settings)
        FgDivider()
        FgListRow("Projeto e arquivos", HelpIds.PROJECT_NAME, { open(SettingsPage.FILES) }, icon = FgIcons.Folder, value = s.projectName.ifBlank { if (s.privateCapture) "álbum privado" else null })
        FgDivider()
        FgListRow("Comandos de voz", HelpIds.VOICE_COMMANDS, { open(SettingsPage.VOICE) }, icon = FgIcons.Waveform, value = if (s.voiceCommands) "ligados" else "desligados")
    }
    FgGroup("Teleprompter") {
        FgListRow("Roteiros", HelpIds.OPEN_SCRIPTS, nav.openScripts, icon = FgIcons.Document)
        FgDivider()
        FgListRow("Ajustes do teleprompter", HelpIds.PROMPTER_SETTINGS, {
            viewModel.closePanel()
            nav.openPrompterSettings()
        }, icon = FgIcons.TextSize)
    }
    FgGroup(null) { FgListRow("Sobre o app", HelpIds.OPEN_DIAGNOSTICS, { open(SettingsPage.ABOUT) }, icon = FgIcons.Info) }
}

@Composable
private fun ColumnScope.Photo(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    PhotoFormat(state, viewModel, title = "Formato")
    FgGroup("Disparo") {
        FgChoiceRow("Temporizador", HelpIds.PHOTO_TIMER, listOf(0, 3, 5, 10), { if (it == 0) "Não" else "$it s" }, { it == s.photoTimer }) { choice -> viewModel.updatePrefs { it.copy(photoTimer = choice) } }
        FgDivider()
        FgToggleRow("Foto no sorriso", HelpIds.PHOTO_SMILE, s.smileShutter, "Nos modos Foto e Retrato, dispara quando alguém sorri.") { on -> viewModel.updatePrefs { it.copy(smileShutter = on) } }
        FgDivider()
        FgToggleRow("Som do disparo", HelpIds.PHOTO_SOUND, s.shutterSound) { on -> viewModel.updatePrefs { it.copy(shutterSound = on) } }
    }
    FgGroup("Acabamento") {
        FgToggleRow("Selfie espelhada", HelpIds.PHOTO_MIRROR, s.mirrorSelfie, "A foto sai como você se vê na tela.") { on -> viewModel.updatePrefs { it.copy(mirrorSelfie = on) } }
        FgDivider()
        FgChoiceRow("Carimbo", HelpIds.PHOTO_STAMP, listOf("", "DATA", "TEXTO"), { when (it) { "DATA" -> "Data"; "TEXTO" -> "Texto"; else -> "Não" } }, { it == s.stamp }) { choice -> viewModel.updatePrefs { it.copy(stamp = choice) } }
        if (s.stamp == "TEXTO") {
            var text by remember { mutableStateOf(s.stampText) }
            FgTextField(text, { text = it.take(48) }, "O que escrever na foto", HelpIds.PHOTO_STAMP, Modifier.padding(bottom = 10.dp), onDone = { viewModel.updatePrefs { it.copy(stampText = text.trim()) } })
        }
    }
}

@Composable
private fun View(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    FgGroup("Enquadrar") {
        FgToggleRow("Grade", HelpIds.VIDEO_GRID, s.grid, "Divide a imagem em terços.") { on -> viewModel.updatePrefs { it.copy(grid = on) } }
        FgDivider()
        FgToggleRow("Nível", HelpIds.CAMERA_LEVEL, s.level, "Uma linha que fica verde quando o celular está reto.") { on -> viewModel.updatePrefs { it.copy(level = on) } }
    }
    FgGroup("Medir", note = "Nada disto aparece na foto nem no vídeo.") {
        FgToggleRow("Realce de foco", HelpIds.VIDEO_PEAKING, s.peaking, "Pinta os contornos que estão nítidos.") { on -> viewModel.updatePrefs { it.copy(peaking = on) } }
        FgDivider()
        FgToggleRow("Zebra", HelpIds.VIDEO_ZEBRA, s.zebra, "Listras onde a luz está estourando.") { on -> viewModel.updatePrefs { it.copy(zebra = on) } }
        FgDivider()
        FgToggleRow("Histograma", HelpIds.VIDEO_HISTOGRAM, s.histogram, "O gráfico da luz, do preto ao branco.") { on -> viewModel.updatePrefs { it.copy(histogram = on) } }
        FgDivider()
        FgToggleRow("Dados técnicos", HelpIds.CAMERA_DATA, s.technicalData, "Quadros por segundo medidos, ISO, obturador, bateria, calor e espaço.") { on -> viewModel.updatePrefs { it.copy(technicalData = on) } }
    }
}

@Composable
private fun Behavior(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    FgGroup(null) {
        if (state.macroLens != null) {
            FgToggleRow("Macro automática", HelpIds.MACRO_AUTO, s.macroAuto, "Troca de lente sozinho quando o objeto está perto demais.") { on -> viewModel.updatePrefs { it.copy(macroAuto = on) } }
            FgDivider()
        }
        FgToggleRow("Apagar a tela ao gravar", HelpIds.VIDEO_SCREEN_OFF, s.darkScreenWhileRecording, "Cinco segundos depois de começar. Esquenta menos e gasta menos bateria.") { on -> viewModel.updatePrefs { it.copy(darkScreenWhileRecording = on) } }
        FgDivider()
        FgToggleRow("Descansar a câmera parada", HelpIds.VIDEO_STANDBY, s.standbyEnabled, "Desliga depois de três minutos sem uso. Um toque volta.") { on -> viewModel.updatePrefs { it.copy(standbyEnabled = on) } }
    }
    var asking by remember { mutableStateOf(false) }
    FgButton("Voltar aos ajustes originais", HelpIds.SETTINGS_RESET, { asking = true }, Modifier.fillMaxWidth(), icon = FgIcons.Restart)
    if (asking) {
        FgCard {
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Todos os ajustes da câmera voltam ao que eram na primeira vez. As fotos, os vídeos, os roteiros e os formatos já testados ficam.", style = FgType.Body)
                FgButton("Voltar ao original", HelpIds.SETTINGS_RESET, {
                    asking = false
                    viewModel.resetSettings()
                }, Modifier.fillMaxWidth(), style = com.fgcine.designsystem.FgButtonStyle.DANGER)
                FgButton("Cancelar", HelpIds.GENERAL_BACK, { asking = false }, Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Files(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    var name by remember(s.projectName) { mutableStateOf(s.projectName) }
    FgGroup("Projeto", note = "O nome vai no começo de cada arquivo e separa as capturas num álbum da galeria. Vazio, os arquivos usam o nome padrão.") {
        Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FgTextField(name, { name = it.take(40) }, "Nome do projeto", HelpIds.PROJECT_NAME, clearable = true, onDone = { if (name.trim() != s.projectName) viewModel.setProject(name) })
            val recent = s.recentProjects.filter { it != s.projectName }
            if (recent.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    recent.forEach { project -> FgChip(project, HelpIds.PROJECT_NAME, selected = false, onClick = { viewModel.setProject(project) }) }
                }
            }
        }
    }
    FgGroup("Onde salvar", note = if (s.privateCapture) "Só o FG Cine mostra o álbum privado. Se o app for desinstalado, o que está nele se perde." else "As fotos ficam em DCIM/FGCine e aparecem na galeria do celular.") {
        FgChoiceRow("Fotos e vídeos novos", HelpIds.CAPTURE_DESTINATION, listOf(false, true), { if (it) "Álbum privado" else "Galeria" }, { it == s.privateCapture }) { choice -> viewModel.updatePrefs { it.copy(privateCapture = choice) } }
    }
}

@Composable
private fun Voice(state: CameraState, viewModel: CameraViewModel) {
    val s = state.settings
    FgGroup(null, note = state.voiceStatus ?: "O reconhecimento é feito no celular, sem internet. O microfone só escuta com a câmera aberta.") {
        FgToggleRow("Ouvir comandos de voz", HelpIds.VOICE_COMMANDS, s.voiceCommands, "Diga a frase inteira, sozinha, com uma pausa antes e depois.") { on -> viewModel.updatePrefs { it.copy(voiceCommands = on) } }
    }
    FgGroup("O que dizer") {
        VoiceCommand.entries.forEachIndexed { index, command ->
            if (index > 0) FgDivider()
            FgInfoRow("“${command.phrases.first().replaceFirstChar { it.uppercase() }}”", command.effect, HelpIds.VOICE_COMMANDS_TUTORIAL)
        }
    }
}

private val VoiceCommand.effect: String
    get() = when (this) {
        VoiceCommand.GRAVAR -> "começa o vídeo"
        VoiceCommand.PARAR -> "termina o vídeo"
        VoiceCommand.FOTO -> "tira uma foto"
        VoiceCommand.MODO_FOTO -> "vai para Foto"
        VoiceCommand.MODO_VIDEO -> "vai para Vídeo"
        VoiceCommand.VIRAR -> "troca a câmera"
        VoiceCommand.APAGAR_TELA -> "gravando"
        VoiceCommand.ACENDER_TELA -> "gravando"
    }

@Composable
private fun About(viewModel: CameraViewModel, nav: CameraNav) {
    val context = LocalContext.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    FgGroup(null) {
        FgInfoRow("Versão", version, HelpIds.OPEN_DIAGNOSTICS)
        FgDivider()
        FgListRow("Autodiagnóstico", HelpIds.OPEN_DIAGNOSTICS, nav.openDiagnostics, icon = FgIcons.Pulse, subtitle = "Grava e confere cada formato, e diz o que não está certo.")
        FgDivider()
        FgListRow("Sonda do aparelho", HelpIds.VIDEO_OPEN_PROBE, nav.openProbe, icon = FgIcons.Search, subtitle = "Lista tudo o que as câmeras deste celular declaram.")
    }
    Text("O FG Cine é gratuito e de código aberto. Não usa internet, não mostra anúncios e não envia nada para fora do celular.", style = FgType.Secondary.copy(color = FgColors.TextTertiary), modifier = Modifier.padding(horizontal = 4.dp))
}
