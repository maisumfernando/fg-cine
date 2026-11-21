package com.fgcine.feature.teleprompter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgChoiceRow
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgSectionTitle
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.engine.ReadingStats
import com.fgcine.feature.teleprompter.engine.ScrollMode
import java.util.Locale

/**
 * As folhas do teleprompter (ajustes e resumo da leitura). Ficam fora do visor, por cima da tela toda:
 * quem monta o app as desenha depois da câmera.
 * @param recording gravando, o resumo da leitura espera: aparece quando a gravação para.
 */
@Composable
fun PrompterSheets(viewModel: TeleprompterViewModel, recording: Boolean, onOpenScripts: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FgSheet(visible = state.settingsOpen, onDismiss = { viewModel.setSettingsOpen(false) }) {
        PrompterSettings(viewModel, onOpenScripts)
    }
    FgSheet(visible = state.stats != null && !state.settingsOpen && !recording, onDismiss = viewModel::dismissStats) {
        state.stats?.let { StatsContent(it, viewModel::dismissStats) }
    }
}

@Composable
private fun PrompterSettings(viewModel: TeleprompterViewModel, onOpenScripts: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs = state.prefs
    Text("Teleprompter", style = FgType.Title)

    FgSectionTitle("Roteiro")
    FgCard {
        Text(state.current?.title ?: "Nenhum roteiro", style = FgType.Label)
        state.current?.let { Text("${it.wordCount} palavras · cerca de ${minutes(viewModel.estimateMinutes(it))}", style = FgType.Secondary) }
        val sections = state.script?.sections.orEmpty()
        if (sections.isNotEmpty()) {
            Text("Ir para a seção", style = FgType.Secondary, modifier = Modifier.fgControl(HelpIds.PROMPTER_SECTION, pressScale = 1f) { })
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sections.forEachIndexed { index, section ->
                    Text(
                        section.title.ifBlank { "Seção ${index + 1}" },
                        style = FgType.Label.copy(fontSize = 14.sp),
                        modifier = Modifier
                            .clip(FgShapes.Small)
                            .background(FgColors.CardHigh)
                            .fgControl(HelpIds.PROMPTER_SECTION) {
                                viewModel.goToSection(index)
                                viewModel.setSettingsOpen(false)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        FgButton("Trocar de roteiro", HelpIds.OPEN_SCRIPTS, {
            viewModel.setSettingsOpen(false)
            onOpenScripts()
        }, Modifier.fillMaxWidth(), icon = FgIcons.Document)
        FgButton("Encerrar e ver resumo", HelpIds.SCRIPT_REHEARSAL, {
            viewModel.setSettingsOpen(false)
            viewModel.showStats()
        }, Modifier.fillMaxWidth(), style = FgButtonStyle.QUIET)
    }

    FgSectionTitle("Rolagem")
    FgCard {
        FgChoiceRow("Como o texto anda", HelpIds.PROMPTER_MODE, ScrollMode.entries, { it.label }, { it == prefs.mode }) { mode ->
            viewModel.updatePrefs { it.copy(mode = mode) }
        }
        Text(modeHint(prefs.mode), style = FgType.Secondary)
        if (prefs.mode == ScrollMode.VELOCIDADE || prefs.mode == ScrollMode.VOZ_RITMO) {
            ValueLabel("Velocidade", "${prefs.wordsPerMinute} palavras por minuto", HelpIds.PROMPTER_SPEED)
            FgSlider(prefs.wordsPerMinute.toFloat(), 60f..220f, HelpIds.PROMPTER_SPEED, { v -> viewModel.updatePrefs { it.copy(wordsPerMinute = (v / 5).toInt() * 5) } })
            if (prefs.learnedWpm > 0) {
                FgButton("Usar o meu ritmo (${prefs.learnedWpm} ppm)", HelpIds.PROMPTER_SPEED, { viewModel.updatePrefs { it.copy(wordsPerMinute = prefs.learnedWpm) } }, style = FgButtonStyle.QUIET)
            }
        }
        if (prefs.mode.listens) {
            FgChoiceRow("Sensibilidade da voz", HelpIds.PROMPTER_SENSITIVITY, listOf(0, 1, 2), { listOf("Baixa", "Média", "Alta")[it] }, { it == prefs.sensitivity }) { level ->
                viewModel.updatePrefs { it.copy(sensitivity = level) }
            }
            FgToggleRow("Ouvir só as palavras do roteiro", HelpIds.PROMPTER_VOCABULARY, prefs.restrictVocabulary, "Mais preciso. Desligue se o texto mistura outra língua.") { on ->
                viewModel.updatePrefs { it.copy(restrictVocabulary = on) }
            }
        }
        FgToggleRow("Contagem regressiva", HelpIds.PROMPTER_COUNTDOWN, prefs.countdown, "3, 2, 1 antes de começar") { on ->
            viewModel.updatePrefs { it.copy(countdown = on) }
        }
    }

    FgSectionTitle("Texto")
    FgCard {
        ValueLabel("Tamanho", "${prefs.textSize.toInt()}", HelpIds.PROMPTER_TEXT_SIZE)
        FgSlider(prefs.textSize, 18f..60f, HelpIds.PROMPTER_TEXT_SIZE, { v -> viewModel.updatePrefs { it.copy(textSize = v) } })
        ValueLabel("Espaço entre linhas", "%.1f".format(Locale.ROOT, prefs.lineSpacing), HelpIds.PROMPTER_APPEARANCE)
        FgSlider(prefs.lineSpacing, 1.1f..2.0f, HelpIds.PROMPTER_APPEARANCE, { v -> viewModel.updatePrefs { it.copy(lineSpacing = v) } })
        ValueLabel("Largura", "${(prefs.widthFraction * 100).toInt()}%", HelpIds.PROMPTER_WIDTH)
        FgSlider(prefs.widthFraction, 0.5f..1f, HelpIds.PROMPTER_WIDTH, { v -> viewModel.updatePrefs { it.copy(widthFraction = v) } })
        ValueLabel("Linha de leitura", "${(prefs.readingLine * 100).toInt()}% do topo", HelpIds.PROMPTER_READING_LINE)
        FgSlider(prefs.readingLine, 0.05f..0.5f, HelpIds.PROMPTER_READING_LINE, { v -> viewModel.updatePrefs { it.copy(readingLine = v) } })
        ValueLabel("Fundo do texto", "${(prefs.bandOpacity * 100).toInt()}%", HelpIds.PROMPTER_APPEARANCE)
        FgSlider(prefs.bandOpacity, 0.15f..0.95f, HelpIds.PROMPTER_APPEARANCE, { v -> viewModel.updatePrefs { it.copy(bandOpacity = v) } })
        FgToggleRow("Texto amarelo", HelpIds.PROMPTER_APPEARANCE, prefs.yellowText, "Cansa menos a vista em ambiente escuro") { on ->
            viewModel.updatePrefs { it.copy(yellowText = on) }
        }
    }

    FgSectionTitle("Posição")
    FgCard {
        FgToggleRow("Perto da câmera", HelpIds.PROMPTER_POSITION, prefs.nearCamera, "O texto fica no alto, junto da lente frontal") { on ->
            viewModel.updatePrefs { it.copy(nearCamera = on) }
        }
        FgToggleRow("Espelhar na horizontal", HelpIds.PROMPTER_MIRROR, prefs.mirrorHorizontal, "Para usar com vidro de teleprompter") { on ->
            viewModel.updatePrefs { it.copy(mirrorHorizontal = on) }
        }
        FgToggleRow("Espelhar na vertical", HelpIds.PROMPTER_MIRROR, prefs.mirrorVertical) { on ->
            viewModel.updatePrefs { it.copy(mirrorVertical = on) }
        }
    }
    state.voiceError?.let { error ->
        FgCard {
            Text("Voz indisponível", style = FgType.Label.copy(color = FgColors.RecRed))
            Text(error, style = FgType.Secondary)
        }
    }
}

@Composable
private fun ValueLabel(title: String, value: String, helpId: String) {
    Row(Modifier.fillMaxWidth().fgControl(helpId, pressScale = 1f) { }, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = FgType.Label, modifier = Modifier.weight(1f))
        Text(value, style = FgType.Mono.copy(color = FgColors.Amber, fontWeight = FontWeight.SemiBold))
    }
}

private fun modeHint(mode: ScrollMode) = when (mode) {
    ScrollMode.VOZ -> "O texto acompanha a sua voz e para quando você para."
    ScrollMode.VOZ_RITMO -> "Acompanha a voz e não para de todo nas respirações curtas."
    ScrollMode.VELOCIDADE -> "Rola sozinho, na velocidade escolhida. Não usa o microfone."
    ScrollMode.MANUAL -> "Só anda quando você toca, arrasta ou usa os botões de volume."
}

internal fun minutes(value: Double): String {
    val total = (value * 60).toInt().coerceAtLeast(0)
    return if (total < 60) "$total s" else "${total / 60} min ${"%02d".format(Locale.ROOT, total % 60)} s"
}

@Composable
private fun StatsContent(stats: ReadingStats, onClose: () -> Unit) {
    Text("Resumo da leitura", style = FgType.Title)
    FgCard {
        StatLine("Duração", minutes(stats.durationMs / 60_000.0))
        StatLine("Palavras lidas", "${stats.wordsRead}")
        StatLine("Ritmo", if (stats.wordsPerMinute > 0) "${stats.wordsPerMinute} palavras por minuto" else "—")
        StatLine("Pausas longas", "${stats.longPauses}")
        StatLine("Retomadas", "${stats.retakes}")
        StatLine("Saídas do roteiro", "${stats.offScript}")
    }
    if (stats.stuckSentences.isNotEmpty()) {
        FgSectionTitle("Onde você travou")
        FgCard {
            stats.stuckSentences.forEach { Text(it, style = FgType.Body) }
        }
    }
    Text(paceAdvice(stats.wordsPerMinute), style = FgType.Secondary)
    FgButton("Fechar", HelpIds.SCRIPT_REHEARSAL, onClose, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
}

@Composable
private fun StatLine(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = FgType.Secondary, modifier = Modifier.weight(1f))
        Text(value, style = FgType.Label)
    }
}

private fun paceAdvice(wpm: Int) = when {
    wpm == 0 -> "Leia um trecho maior para ver o seu ritmo."
    wpm < 110 -> "Ritmo calmo. Bom para explicar com cuidado; para vídeos curtos, pode acelerar um pouco."
    wpm <= 160 -> "Ritmo natural de conversa, o mais confortável para quem assiste."
    else -> "Ritmo rápido. Se a ideia for clareza, respire mais entre as frases."
}
