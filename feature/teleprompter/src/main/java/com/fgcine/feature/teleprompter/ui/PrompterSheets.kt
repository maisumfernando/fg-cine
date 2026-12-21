package com.fgcine.feature.teleprompter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgChip
import com.fgcine.designsystem.FgChoiceRow
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgGroup
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgInfoRow
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.teleprompter.PrompterPlace
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.engine.ReadingStats
import com.fgcine.feature.teleprompter.engine.ScrollMode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * As folhas do teleprompter (ajustes e resumo da leitura). Ficam por cima da tela toda: quem monta o app as desenha
 * depois da câmera.
 * @param recording gravando, o resumo da leitura espera: aparece quando a gravação para.
 */
@Composable
fun PrompterSheets(viewModel: TeleprompterViewModel, recording: Boolean, onOpenScripts: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FgSheet(state.settingsOpen, { viewModel.setSettingsOpen(false) }, title = "Teleprompter") { PrompterSettings(viewModel, onOpenScripts) }
    val stats = remember { arrayOfNulls<ReadingStats>(1) }
    state.stats?.let { stats[0] = it }
    FgSheet(state.stats != null && !state.settingsOpen && !recording, viewModel::dismissStats, title = "Resumo da leitura") { stats[0]?.let { Stats(it, viewModel::dismissStats) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.PrompterSettings(viewModel: TeleprompterViewModel, onOpenScripts: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs = state.prefs
    FgGroup("Roteiro") {
        FgListRow(
            state.current?.title ?: "Escolher um roteiro", HelpIds.OPEN_SCRIPTS,
            {
                viewModel.setSettingsOpen(false)
                onOpenScripts()
            },
            icon = FgIcons.Document, subtitle = state.current?.let { "${it.wordCount} palavras, cerca de ${minutes(viewModel.estimateMinutes(it))}" },
        )
        val sections = state.script?.sections.orEmpty().filter { it.title.isNotBlank() }
        if (sections.size > 1) {
            FgDivider()
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Ir para", style = FgType.Secondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.script?.sections.orEmpty().forEachIndexed { index, section ->
                        if (section.title.isNotBlank()) {
                            FgChip(section.title, HelpIds.PROMPTER_SECTION, selected = false, onClick = {
                                viewModel.goToSection(index)
                                viewModel.setSettingsOpen(false)
                            })
                        }
                    }
                }
            }
        }
        if (state.current != null) {
            FgDivider()
            FgListRow("Encerrar e ver o resumo", HelpIds.SCRIPT_REHEARSAL, {
                viewModel.setSettingsOpen(false)
                viewModel.showStats()
            }, icon = FgIcons.Histogram, chevron = false)
        }
    }
    FgGroup("Como o texto anda", note = modeHint(prefs.mode)) {
        FgChoiceRow("Acompanhar", HelpIds.PROMPTER_MODE, ScrollMode.entries, { it.label }, { it == prefs.mode }) { mode -> viewModel.updatePrefs { it.copy(mode = mode) } }
        if (prefs.mode == ScrollMode.VELOCIDADE || prefs.mode == ScrollMode.VOZ_RITMO) {
            FgDivider()
            Level("Velocidade", "${prefs.wordsPerMinute} palavras por minuto", HelpIds.PROMPTER_SPEED, prefs.wordsPerMinute.toFloat(), 60f..220f) { v -> viewModel.updatePrefs { it.copy(wordsPerMinute = (v / 5).roundToInt() * 5) } }
            if (prefs.learnedWpm > 0 && prefs.learnedWpm != prefs.wordsPerMinute) {
                FgButton("Usar o meu ritmo: ${prefs.learnedWpm} por minuto", HelpIds.PROMPTER_SPEED, { viewModel.updatePrefs { it.copy(wordsPerMinute = prefs.learnedWpm) } }, Modifier.fillMaxWidth().padding(bottom = 8.dp), compact = true)
            }
        }
        if (prefs.mode.listens) {
            FgDivider()
            FgChoiceRow("Sensibilidade da voz", HelpIds.PROMPTER_SENSITIVITY, listOf(0, 1, 2), { listOf("Baixa", "Média", "Alta")[it] }, { it == prefs.sensitivity }) { level -> viewModel.updatePrefs { it.copy(sensitivity = level) } }
            FgDivider()
            FgToggleRow("Ouvir só as palavras do roteiro", HelpIds.PROMPTER_VOCABULARY, prefs.restrictVocabulary, "Erra menos. Desligue se o texto mistura outra língua.") { on -> viewModel.updatePrefs { it.copy(restrictVocabulary = on) } }
        }
    }
    state.voiceError?.let { error -> if (prefs.mode.listens) Text(error, style = FgType.Secondary.copy(color = FgColors.RecRed), modifier = Modifier.padding(horizontal = 4.dp)) }
    FgGroup("Ao gravar") {
        FgToggleRow("Rolar junto com a gravação", HelpIds.PROMPTER_TOGETHER, prefs.withRecording, "O texto começa quando a gravação começa e para com ela.") { on -> viewModel.updatePrefs { it.copy(withRecording = on) } }
        FgDivider()
        FgToggleRow("Contar 3, 2, 1", HelpIds.PROMPTER_COUNTDOWN, prefs.countdown, "Antes de o texto começar a andar.") { on -> viewModel.updatePrefs { it.copy(countdown = on) } }
    }
    FgGroup("Onde o texto fica", note = "“Na lente” deixa a linha que você lê logo ao lado da câmera frontal: o olhar parece ir para quem assiste.") {
        FgChoiceRow("Posição", HelpIds.PROMPTER_POSITION, PrompterPlace.entries, { it.label }, { it == prefs.place }) { place -> viewModel.updatePrefs { it.copy(place = place) } }
        FgDivider()
        Level("Largura", "${(prefs.widthFraction * 100).roundToInt()}%", HelpIds.PROMPTER_WIDTH, prefs.widthFraction, 0.5f..1f) { v -> viewModel.updatePrefs { it.copy(widthFraction = v) } }
        FgDivider()
        Level("Altura da linha de leitura", "${(prefs.readingLine * 100).roundToInt()}%", HelpIds.PROMPTER_READING_LINE, prefs.readingLine, 0.05f..0.5f) { v -> viewModel.updatePrefs { it.copy(readingLine = v) } }
    }
    FgGroup("Aparência") {
        Level("Tamanho da letra", "${prefs.textSize.roundToInt()}", HelpIds.PROMPTER_TEXT_SIZE, prefs.textSize, 18f..60f) { v -> viewModel.updatePrefs { it.copy(textSize = v) } }
        FgDivider()
        Level("Espaço entre as linhas", "%.1f".format(Locale.ROOT, prefs.lineSpacing).replace('.', ','), HelpIds.PROMPTER_APPEARANCE, prefs.lineSpacing, 1.1f..2.0f) { v -> viewModel.updatePrefs { it.copy(lineSpacing = v) } }
        FgDivider()
        Level("Fundo atrás do texto", "${(prefs.bandOpacity * 100).roundToInt()}%", HelpIds.PROMPTER_APPEARANCE, prefs.bandOpacity, 0.15f..0.95f) { v -> viewModel.updatePrefs { it.copy(bandOpacity = v) } }
        FgDivider()
        FgToggleRow("Texto amarelo", HelpIds.PROMPTER_APPEARANCE, prefs.yellowText, "Cansa menos a vista no escuro.") { on -> viewModel.updatePrefs { it.copy(yellowText = on) } }
    }
    FgGroup("Vidro de teleprompter", note = "Só para quem lê o texto refletido num vidro na frente da câmera.") {
        FgToggleRow("Espelhar para os lados", HelpIds.PROMPTER_MIRROR, prefs.mirrorHorizontal) { on -> viewModel.updatePrefs { it.copy(mirrorHorizontal = on) } }
        FgDivider()
        FgToggleRow("Virar de cabeça para baixo", HelpIds.PROMPTER_MIRROR, prefs.mirrorVertical) { on -> viewModel.updatePrefs { it.copy(mirrorVertical = on) } }
    }
}

/** Um ajuste contínuo: o nome, o valor de agora e o controle embaixo. */
@Composable
private fun Level(title: String, value: String, helpId: String, now: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().fgControl(helpId, pressScale = 1f, enabled = false) { }, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = FgType.Label, modifier = Modifier.weight(1f))
            Text(value, style = FgType.Label.copy(color = FgColors.TextSecondary))
        }
        FgSlider(now, range, helpId, onChange, description = title)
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
    return if (total < 60) "$total s" else "${total / 60} min" + if (total % 60 > 0) " ${total % 60} s" else ""
}

@Composable
private fun ColumnScope.Stats(stats: ReadingStats, onClose: () -> Unit) {
    FgCard {
        FgInfoRow("Duração", minutes(stats.durationMs / 60_000.0), HelpIds.SCRIPT_REHEARSAL)
        FgDivider()
        FgInfoRow("Palavras lidas", "${stats.wordsRead}", HelpIds.SCRIPT_REHEARSAL)
        FgDivider()
        FgInfoRow("Ritmo", if (stats.wordsPerMinute > 0) "${stats.wordsPerMinute} por minuto" else "não medido", HelpIds.SCRIPT_REHEARSAL)
        FgDivider()
        FgInfoRow("Pausas longas", "${stats.longPauses}", HelpIds.SCRIPT_REHEARSAL)
        FgDivider()
        FgInfoRow("Retomadas", "${stats.retakes}", HelpIds.SCRIPT_REHEARSAL)
        FgDivider()
        FgInfoRow("Saídas do roteiro", "${stats.offScript}", HelpIds.SCRIPT_REHEARSAL)
    }
    Text(paceAdvice(stats.wordsPerMinute), style = FgType.Secondary, modifier = Modifier.padding(horizontal = 4.dp))
    if (stats.stuckSentences.isNotEmpty()) {
        FgGroup("Onde você travou") {
            stats.stuckSentences.forEachIndexed { index, sentence ->
                if (index > 0) FgDivider()
                Text(sentence, style = FgType.Body, modifier = Modifier.padding(vertical = 10.dp))
            }
        }
    }
    FgButton("Fechar", HelpIds.SCRIPT_REHEARSAL, onClose, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
}

private fun paceAdvice(wpm: Int) = when {
    wpm == 0 -> "Leia um trecho maior para ver o seu ritmo."
    wpm < 110 -> "Ritmo calmo. Bom para explicar com cuidado. Para vídeos curtos, pode acelerar um pouco."
    wpm <= 160 -> "Ritmo natural de conversa, o mais confortável para quem assiste."
    else -> "Ritmo rápido. Se a ideia for clareza, respire mais entre as frases."
}
