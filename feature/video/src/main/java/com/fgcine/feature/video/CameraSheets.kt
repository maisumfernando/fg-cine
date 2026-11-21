package com.fgcine.feature.video

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.capabilities.options.MicChoice
import com.fgcine.core.capabilities.options.QualityPreset
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.color.Look
import com.fgcine.core.color.LookMath
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgChoiceRow
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgSectionTitle
import com.fgcine.designsystem.FgSegmented
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.SquircleShape
import com.fgcine.designsystem.fgControl
import java.util.Locale
import kotlin.math.roundToInt

/** Ajustes da câmera, agrupados em cartões como num menu de sistema. */
@Composable
internal fun CameraSettingsSheet(state: VideoUiState, viewModel: VideoViewModel, nav: CameraNav, visible: Boolean, onDismiss: () -> Unit) {
    val settings = state.settings
    // Gravando, o que muda o arquivo ou reabre a câmera fica travado (e apagado na tela); o resto vale na hora.
    val open = !state.recording
    var showVoiceTutorial by remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(visible) { if (!visible) showVoiceTutorial = false }
    androidx.activity.compose.BackHandler(enabled = showVoiceTutorial) { showVoiceTutorial = false }
    FgSheet(visible, onDismiss, fullHeight = true) {
        Text("Ajustes", style = FgType.Display)
        if (!open) {
            Text(
                "Gravando: resolução, taxa, proporção, codec e os outros ajustes do arquivo ficam travados até parar. Os demais valem na hora.",
                style = FgType.Secondary.copy(color = FgColors.Amber),
                modifier = Modifier.fillMaxWidth().clip(FgShapes.Medium).background(FgColors.AmberSoft).padding(12.dp),
            )
        }

        FgSectionTitle("Projeto")
        FgCard {
            ProjectCard(state, viewModel)
            FgChoiceRow("Onde salvar", HelpIds.CAPTURE_DESTINATION, listOf(false, true), { if (it) "Privado no app" else "Galeria do celular" }, { it == settings.privateCapture }) { choice ->
                viewModel.updatePrefs { it.copy(privateCapture = choice) }
            }
            if (settings.privateCapture) {
                Text(
                    "Fotos e vídeos novos ficam só no FG Cine, fora da galeria do celular. Desinstalar o app ou limpar os dados dele apaga os privados.",
                    style = FgType.Secondary.copy(color = FgColors.Amber),
                )
            }
        }

        FgSectionTitle("Vídeo")
        FgCard {
            FgChoiceRow("Resolução", HelpIds.VIDEO_RESOLUTION, state.resolutions, { it.label }, { it.width == settings.width && it.height == settings.height }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(width = choice.width, height = choice.height) }
            }
            FgChoiceRow("Quadros por segundo", HelpIds.VIDEO_FPS, state.frameRates, { "${it.fps}" }, { it.fps == settings.fps }, enabled = open) { choice ->
                viewModel.selectFrameRate(choice)
            }
            state.frameRates.firstOrNull { it.fps == settings.fps }?.warning?.let {
                Text(it, style = FgType.Secondary.copy(color = FgColors.Amber))
            }
            // Uma taxa que a proporção ou o log impedem continua na lista, com o motivo e o que o toque faz.
            state.frameRates.filter { it.blocked != null }.takeIf { it.isNotEmpty() }?.let { blocked ->
                Text(
                    "${blocked.joinToString(" e ") { "${it.fps}" }} quadros: ${blocked.first().blocked}. Escolher essa taxa muda a proporção para 16:9, desliga o log e tira o look.",
                    style = FgType.Secondary,
                )
            }
            FgChoiceRow("Proporção", HelpIds.CAMERA_ASPECT, Aspects.video, { it.label }, { it.id == settings.videoAspect }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(videoAspect = choice.id) }
            }
            FgToggleRow("Gravar em log (FG Flat)", HelpIds.VIDEO_LOG, settings.logVideo, "Arquivo plano e sem look, para tratar a cor na edição", enabled = open) { on ->
                viewModel.updateSettings { it.copy(logVideo = on) }
            }
            if (settings.logVideo) {
                FgToggleRow("Ver corrigido no visor", HelpIds.VIDEO_LOG_VIEW, settings.logViewCorrected, "O arquivo continua em log") { on ->
                    viewModel.updatePrefs { it.copy(logViewCorrected = on) }
                }
            }
            FgChoiceRow("Codec", HelpIds.VIDEO_CODEC, state.codecs, { it.label }, { it.mime == settings.mime }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(mime = choice.mime) }
            }
            FgChoiceRow("Qualidade", HelpIds.VIDEO_QUALITY, QualityPreset.entries, { it.label }, { it == settings.quality }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(quality = choice) }
            }
            Text("${state.bitrateBps / 1_000_000} Mbps, cerca de ${state.megabytesPerMinute} MB por minuto", style = FgType.Mono)
            if (state.bitrateCapMbps > 0) {
                Text(
                    "Neste formato o codificador do aparelho vai até ${state.bitrateCapMbps} Mbps: a Máxima usa esse limite e as outras ficam abaixo dele.",
                    style = FgType.Secondary,
                )
            }
            FgChoiceRow("Quadro-chave a cada", HelpIds.VIDEO_GOP, VideoOptions.gopOptions, { "${it.toString().replace('.', ',')} s" }, { it == settings.gopSeconds }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(gopSeconds = choice) }
            }
            FgToggleRow("Estabilização", HelpIds.VIDEO_STABILIZATION, settings.stabilization, enabled = open) { enabled ->
                viewModel.updateSettings { it.copy(stabilization = enabled) }
            }
            if (state.canKeepRate) {
                FgToggleRow("Manter a taxa com calor", HelpIds.VIDEO_KEEP_RATE, settings.keepRateWhenHot, "Evita que a câmera reduza os quadros quando esquenta", enabled = open) { enabled ->
                    viewModel.updateSettings { it.copy(keepRateWhenHot = enabled) }
                }
            }
        }

        FgSectionTitle("Foto")
        FgCard {
            FgChoiceRow("Proporção", HelpIds.CAMERA_ASPECT, Aspects.photo, { it.label }, { it.id == settings.photoAspect }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(photoAspect = choice.id) }
            }
            FgToggleRow("Foto natural", HelpIds.PHOTO_NATURAL, settings.naturalPhoto, "Uma foto só, com o mínimo de processamento que a câmera permite", enabled = open) { on ->
                viewModel.updateSettings { it.copy(naturalPhoto = on) }
            }
            FgChoiceRow("Temporizador", HelpIds.PHOTO_TIMER, listOf(0, 3, 10), { if (it == 0) "Desligado" else "$it s" }, { it == settings.photoTimer }) { choice ->
                viewModel.updatePrefs { it.copy(photoTimer = choice) }
            }
        }

        FgSectionTitle("Som")
        FgCard {
            FgChoiceRow("Microfone", HelpIds.VIDEO_MIC, MicChoice.entries, { it.label }, { it == settings.micChoice }) { choice ->
                viewModel.setMicChoice(choice)
            }
            Text("Em uso: ${MicSelector.describe(state.mic)}", style = FgType.Mono)
            if (settings.micChoice == MicChoice.BLUETOOTH) {
                Text(
                    if (state.bluetoothAvailable) {
                        "Bluetooth costuma ter qualidade de chamada e um pequeno atraso no som. Para voz em vídeo, prefira o USB."
                    } else {
                        "Nenhum microfone Bluetooth conectado. Enquanto isso, a gravação usa o microfone do celular."
                    },
                    style = FgType.Secondary.copy(color = FgColors.Amber),
                )
            }
            FgChoiceRow("Áudio AAC", HelpIds.VIDEO_AUDIO_QUALITY, VideoOptions.audioOptions, { "$it kbps" }, { it == settings.audioKbps }, enabled = open) { choice ->
                viewModel.updateSettings { it.copy(audioKbps = choice) }
            }
        }

        FgSectionTitle("Tela e ferramentas")
        FgCard {
            FgToggleRow("Grade", HelpIds.VIDEO_GRID, settings.grid, "Linhas dos terços para compor") { on -> viewModel.updatePrefs { it.copy(grid = on) } }
            if (state.macroLens != null) {
                FgToggleRow("Macro automático", HelpIds.MACRO_AUTO, settings.macroAuto, "Troca sozinho para a lente macro quando o objeto fica perto demais") { on -> viewModel.updatePrefs { it.copy(macroAuto = on) } }
            }
            FgToggleRow("Realce de foco", HelpIds.VIDEO_PEAKING, settings.peaking, "Bordas nítidas ficam vermelhas no visor") { on -> viewModel.updatePrefs { it.copy(peaking = on) } }
            FgToggleRow("Zebra", HelpIds.VIDEO_ZEBRA, settings.zebra, "Listras onde a imagem estoura") { on -> viewModel.updatePrefs { it.copy(zebra = on) } }
            FgToggleRow("Histograma", HelpIds.VIDEO_HISTOGRAM, settings.histogram, "Distribuição do brilho, no canto do visor") { on -> viewModel.updatePrefs { it.copy(histogram = on) } }
            FgToggleRow("Apagar a tela ao gravar", HelpIds.VIDEO_SCREEN_OFF, settings.darkScreenWhileRecording, "Menos calor nas tomadas longas") { enabled ->
                viewModel.updatePrefs { it.copy(darkScreenWhileRecording = enabled) }
            }
            FgToggleRow("Câmera em espera", HelpIds.VIDEO_STANDBY, settings.standbyEnabled, "Descansa depois de 3 minutos parada; um toque volta") { on ->
                viewModel.updatePrefs { it.copy(standbyEnabled = on) }
            }
        }

        FgSectionTitle("Comandos de voz")
        FgCard {
            FgToggleRow("Ouvir comandos", HelpIds.VOICE_COMMANDS, settings.voiceCommands, "Gravar, parar e fotografar falando, sem tocar no celular") { on ->
                viewModel.updatePrefs { it.copy(voiceCommands = on) }
            }
            if (settings.voiceCommands) {
                state.voiceStatus?.let { Text(it, style = FgType.Secondary.copy(color = if (it.startsWith("Ouvindo")) FgColors.Green else FgColors.Amber)) }
                Text(
                    state.voiceHeard?.let { "Última frase entendida: “${it.label}”" } ?: "Diga “modo vídeo” para testar: a frase entendida aparece aqui.",
                    style = FgType.Mono,
                )
            }
            FgListRow("Como usar", HelpIds.VOICE_COMMANDS_TUTORIAL, { showVoiceTutorial = true }, FgIcons.Mic, "As frases e o jeito de falar")
        }

        FgSectionTitle("Mais")
        FgCard {
            FgListRow("Roteiros do teleprompter", HelpIds.OPEN_SCRIPTS, { onDismiss(); nav.openScripts() }, FgIcons.Document, "Biblioteca, editor e importação")
            FgListRow("Galeria", HelpIds.VIDEO_GALLERY, { onDismiss(); nav.openGallery() }, FgIcons.Gallery, "Fotos e clipes do FG Cine")
            FgListRow("Autodiagnóstico", HelpIds.OPEN_DIAGNOSTICS, { onDismiss(); nav.openDiagnostics() }, FgIcons.Pulse, "O app testa a si mesmo e gera um relatório", tint = FgColors.Green)
            FgListRow("Sonda de capacidades", HelpIds.VIDEO_OPEN_PROBE, { onDismiss(); nav.openProbe() }, FgIcons.Layers, "O que o aparelho permite", tint = FgColors.Blue)
        }

        state.lastClipSummary?.let { summary ->
            FgSectionTitle("Último clipe")
            FgCard { Text(summary, style = FgType.Secondary.copy(color = FgColors.TextPrimary)) }
        }
        FgButton("Fechar", HelpIds.VIDEO_SETTINGS, onDismiss, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY)
    }
    VoiceTutorialSheet(state, viewModel, showVoiceTutorial) { showVoiceTutorial = false }
}

/** O tutorial dos comandos de voz: o que dizer, como dizer e o que cada frase faz. */
@Composable
private fun VoiceTutorialSheet(state: VideoUiState, viewModel: VideoViewModel, visible: Boolean, onDismiss: () -> Unit) {
    FgSheet(visible, onDismiss, fullHeight = true) {
        Text("Comandos de voz", style = FgType.Display)
        FgCard {
            TutorialStep("1", "Ligue “Ouvir comandos” nos ajustes. Enquanto a câmera estiver aberta, o microfone fica ligado (o Android mostra o ponto verde). Tudo é reconhecido no próprio celular, sem internet.")
            TutorialStep("2", "Fale a frase inteira, sozinha, com uma pausa curta antes e depois. Voz normal, de até uns 2 metros. No meio de outra fala, o app não obedece: é de propósito, para não disparar sem querer.")
            TutorialStep("3", "Quando entende, o celular vibra e a frase aparece no alto do visor. Se não puder cumprir (por exemplo, tirar foto gravando), ele explica.")
            TutorialStep("4", "Gravando, o que você fala vai também para o som do vídeo, inclusive “parar gravação”: corte na edição.")
        }
        FgSectionTitle("As frases")
        FgCard {
            TutorialPhrase("gravar vídeo", "Começa a gravar. Se estiver no modo foto, troca para vídeo antes.")
            TutorialPhrase("parar gravação", "Para e salva. Também: “parar de gravar”.")
            TutorialPhrase("tirar foto", "Fotografa. Se estiver no vídeo, troca para foto antes.")
            TutorialPhrase("modo foto · modo vídeo", "Troca o modo da câmera.")
            TutorialPhrase("virar câmera", "Troca entre a câmera de trás e a da frente.")
            TutorialPhrase("apagar a tela", "Durante a gravação: a tela fica preta e o celular esquenta menos. A gravação continua. Também: “desliga a tela”.")
            TutorialPhrase("acender a tela", "A imagem volta. Um toque na tela também acende.")
        }
        FgSectionTitle("Testar")
        FgCard {
            if (!state.settings.voiceCommands) {
                Text("Os comandos estão desligados.", style = FgType.Secondary)
                FgButton("Ligar os comandos de voz", HelpIds.VOICE_COMMANDS, { viewModel.updatePrefs { it.copy(voiceCommands = true) } }, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY, FgIcons.Mic)
            } else {
                state.voiceStatus?.let { Text(it, style = FgType.Secondary) }
                Text(
                    state.voiceHeard?.let { "Última frase entendida: “${it.label}”" } ?: "Diga “modo vídeo”: a frase entendida aparece aqui.",
                    style = FgType.Mono.copy(color = FgColors.TextPrimary),
                )
            }
        }
        FgButton("Entendi", HelpIds.VOICE_COMMANDS_TUTORIAL, onDismiss, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY)
    }
}

@Composable
private fun TutorialStep(number: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(number, style = FgType.Section.copy(color = FgColors.Amber), modifier = Modifier.width(16.dp))
        Text(text, style = FgType.Body, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TutorialPhrase(phrase: String, effect: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("“$phrase”", style = FgType.Label.copy(color = FgColors.Amber))
        Text(effect, style = FgType.Secondary)
    }
}

/** Catálogo de looks: cartões com uma amostra das cores de cada um, força e importação de .cube. */
@Composable
private fun ProjectCard(state: VideoUiState, viewModel: VideoViewModel) {
    val settings = state.settings
    var draft by androidx.compose.runtime.saveable.rememberSaveable(settings.projectName) { androidx.compose.runtime.mutableStateOf(settings.projectName) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Text(
        if (settings.projectName.isBlank()) "Nomes padrão (sem projeto)" else "Ativo: ${settings.projectName}",
        style = FgType.Label.copy(color = if (settings.projectName.isBlank()) FgColors.TextSecondary else FgColors.Amber),
        modifier = Modifier.fgControl(HelpIds.PROJECT_NAME, pressScale = 1f) { },
    )
    androidx.compose.foundation.text.BasicTextField(
        draft,
        { draft = it.take(40) },
        singleLine = true,
        textStyle = FgType.Body,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(FgColors.Amber),
        // A tecla Concluir do teclado aplica o nome, como o botão Aplicar, e recolhe o teclado.
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
            imeAction = androidx.compose.ui.text.input.ImeAction.Done,
        ),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
            if (draft.isNotBlank() && draft.trim() != settings.projectName) viewModel.setProject(draft)
            focus.clearFocus()
        }),
        modifier = Modifier.fillMaxWidth().clip(FgShapes.Medium).background(FgColors.CardHigh).padding(horizontal = 14.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (draft.isEmpty()) Text("Ex.: Review da TV, Viagem de férias", style = FgType.Body.copy(color = FgColors.TextTertiary))
                inner()
            }
        },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FgButton("Aplicar", HelpIds.PROJECT_NAME, { viewModel.setProject(draft); focus.clearFocus() }, Modifier.weight(1f), FgButtonStyle.PRIMARY, enabled = draft.trim() != settings.projectName && draft.isNotBlank())
        FgButton("Usar padrão", HelpIds.PROJECT_NAME, { draft = ""; viewModel.setProject(""); focus.clearFocus() }, Modifier.weight(1f), enabled = settings.projectName.isNotBlank())
    }
    val recent = settings.recentProjects.filter { it != settings.projectName }
    if (recent.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recent.forEach { name ->
                Text(
                    name,
                    style = FgType.Label.copy(fontSize = 14.sp),
                    modifier = Modifier.clip(FgShapes.Small).background(FgColors.CardHigh).fgControl(HelpIds.PROJECT_NAME) { viewModel.setProject(name) }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
    Text("O nome vai na frente do nome padrão (data e contador continuam) e os arquivos ficam num álbum do projeto. Nada do que já foi gravado muda de nome.", style = FgType.Secondary)
}

private enum class ProParam(val label: String, val helpId: String) {
    ISO("ISO", HelpIds.PRO_ISO),
    SHUTTER("Obturador", HelpIds.PRO_SHUTTER),
    EV("EV", HelpIds.PRO_EV),
    WB("Branco", HelpIds.PRO_WB),
    FOCUS("Foco", HelpIds.PRO_FOCUS),
}

/** Quase opaco: o que está atrás (imagem ou preto) não muda a cara dos controles do Pro. */
private val PRO_PANEL_BACKGROUND = Color(0xEB0B0B0D)

/** Controles do modo Pro: escolhe o parâmetro e o valor. "A" devolve ao automático. */
@Composable
internal fun ProPanel(state: VideoUiState, viewModel: VideoViewModel) {
    val selected = remember { androidx.compose.runtime.mutableStateOf(ProParam.ISO) }
    val manual = state.manual
    // Fundo próprio e igual em todos os casos: na foto (imagem mais baixa) o painel fica metade sobre a imagem e
    // metade sobre o preto, e sem este cartão os controles pareciam cortados por uma barra preta no meio.
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(FgShapes.Medium)
            .background(PRO_PANEL_BACKGROUND)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Os mesmos controles manuais servem para fotos e para vídeos.
        FgSegmented(
            listOf(true, false),
            { if (it) "Pro foto" else "Pro vídeo" },
            { it == state.settings.proPhoto },
            HelpIds.PRO_TARGET,
            { photo -> viewModel.updateSettings { it.copy(proPhoto = photo) } },
            Modifier.padding(horizontal = 40.dp),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProParam.entries.forEach { param ->
                val active = selected.value == param
                val value = when (param) {
                    ProParam.ISO -> manual.iso?.toString() ?: "A"
                    ProParam.SHUTTER -> manual.exposureNs?.let { shutterLabel(it) } ?: "A"
                    ProParam.EV -> if (manual.evSteps == 0) "0" else "%+.1f".format(Locale.ROOT, manual.evSteps * state.evStep)
                    ProParam.WB -> WB_LABELS[manual.awbMode] ?: "A"
                    ProParam.FOCUS -> manual.focusDiopters?.let { if (it == 0f) "∞" else "%.1f".format(Locale.ROOT, it) } ?: "A"
                }
                val background by animateColorAsState(if (active) FgColors.Amber else FgColors.Glass, label = "parâmetro")
                Column(
                    Modifier
                        .clip(FgShapes.Small)
                        .background(background)
                        .fgControl(param.helpId) { selected.value = param }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(param.label, color = if (active) FgColors.Black else FgColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Text(value, color = if (active) FgColors.Black else FgColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val param = selected.value
        val options: List<Pair<String, (ManualControls) -> ManualControls>> = when (param) {
            ProParam.ISO -> listOf<Pair<String, (ManualControls) -> ManualControls>>("A" to { m -> m.copy(iso = null) }) +
                ISO_STOPS.filter { iso -> state.isoRange?.let { iso in it } ?: true }.map { iso -> "$iso" to { m: ManualControls -> m.copy(iso = iso) } }
            ProParam.SHUTTER -> listOf<Pair<String, (ManualControls) -> ManualControls>>("A" to { m -> m.copy(exposureNs = null) }) +
                (if (state.photoCapture) SHUTTER_STOPS + LONG_SHUTTER_STOPS else SHUTTER_STOPS)
                    .filter { ns -> state.exposureRangeNs?.let { ns in it } ?: true }
                    .map { ns -> shutterLabel(ns) to { m: ManualControls -> m.copy(exposureNs = ns) } }
            ProParam.EV -> state.evRange.toList().filter { step -> wholeThird(step * state.evStep) || step == manual.evSteps }.map { step ->
                (if (step == 0) "0" else "%+.1f".format(Locale.ROOT, step * state.evStep)) to { m: ManualControls -> m.copy(evSteps = step) }
            }
            ProParam.WB -> listOf<Pair<String, (ManualControls) -> ManualControls>>("A" to { m -> m.copy(awbMode = null) }) +
                state.awbModes.filter { it in WB_LABELS }.map { mode -> checkNotNull(WB_LABELS[mode]) to { m: ManualControls -> m.copy(awbMode = mode) } }
            ProParam.FOCUS -> if (state.minFocusDiopters <= 0f) {
                listOf<Pair<String, (ManualControls) -> ManualControls>>("A" to { m -> m.copy(focusDiopters = null) })
            } else {
                listOf<Pair<String, (ManualControls) -> ManualControls>>("A" to { m -> m.copy(focusDiopters = null) }, "∞" to { m -> m.copy(focusDiopters = 0f) }) +
                    (1..8).map { i -> val d = state.minFocusDiopters * i / 8f; "%.1f".format(Locale.ROOT, d) to { m: ManualControls -> m.copy(focusDiopters = d) } }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (label, apply) ->
                val applied = apply(manual)
                val active = applied == manual && label != "A" || (label == "A" && apply(manual) == manual && isAuto(param, manual))
                Box(
                    Modifier
                        .clip(SquircleShape(10.dp))
                        .background(if (active) Color(0x33FFB547) else FgColors.Glass)
                        .border(1.dp, if (active) FgColors.Amber else Color.Transparent, SquircleShape(10.dp))
                        .fgControl(param.helpId, pressScale = 0.9f) { viewModel.updateManual(apply) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(label, color = if (active) FgColors.Amber else FgColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** O valor de EV cai num terço de ponto (0, ±0.3, ±0.7, ±1...): são os passos que as câmeras mostram. */
private fun wholeThird(ev: Float): Boolean = kotlin.math.abs(ev * 3f - (ev * 3f).roundToInt()) < 0.02f

private fun isAuto(param: ProParam, m: ManualControls): Boolean = when (param) {
    ProParam.ISO -> m.iso == null
    ProParam.SHUTTER -> m.exposureNs == null
    ProParam.EV -> m.evSteps == 0
    ProParam.WB -> m.awbMode == null
    ProParam.FOCUS -> m.focusDiopters == null
}

/** Só na foto: obturadores mais longos que um quadro de vídeo, para cenas escuras com o celular apoiado. */
private val LONG_SHUTTER_STOPS = listOf(66_666_667L, 125_000_000L, 250_000_000L, 500_000_000L, 1_000_000_000L, 2_000_000_000L, 4_000_000_000L)

private val ISO_STOPS = listOf(50, 64, 100, 125, 200, 250, 400, 500, 800, 1000, 1600, 3200, 6400)
private val SHUTTER_STOPS = listOf(125_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L, 8_000_000L, 10_000_000L, 16_666_667L, 20_000_000L, 20_833_333L, 33_333_333L, 40_000_000L)
private val WB_LABELS = mapOf(
    android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT to "Lâmpada",
    android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT to "Fluor.",
    android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT to "Sol",
    android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to "Nublado",
)

private fun shutterLabel(ns: Long): String =
    if (ns >= 950_000_000L) "${(ns / 1_000_000_000.0).roundToInt()} s" else "1/${(1_000_000_000.0 / ns).roundToInt()}"
