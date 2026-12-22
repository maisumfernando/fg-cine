package com.fgcine.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fgcine.core.capabilities.model.FeatureLevel
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.probe.ProbeJournal
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgBadge
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgGroup
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgPage
import com.fgcine.designsystem.FgType

private const val BUDGET_SECONDS = 180f

/** A sonda: descobre tudo o que as câmeras, os codificadores e os microfones deste celular liberam para o app. */
@Composable
fun ProbeScreen(
    state: ProbeUiState,
    partialMessage: String?,
    onStart: () -> Unit,
    onShare: (ProbeUiState.Finished) -> Unit,
    onExportPartial: () -> Unit,
    onClearSkips: () -> Unit,
    onBack: () -> Unit,
) {
    var summary by remember { mutableStateOf(false) }
    val reading = summary && state is ProbeUiState.Finished
    BackHandler(enabled = reading) { summary = false }
    val back = { if (reading) summary = false else onBack() }
    FgPage(if (reading) "Resumo da sonda" else "Sonda do aparelho", back.takeIf { state !is ProbeUiState.Running }) {
        when (state) {
            is ProbeUiState.Ready -> Ready(state, partialMessage, onStart, onExportPartial, onClearSkips)
            is ProbeUiState.Running -> Running(state)
            is ProbeUiState.Finished -> if (reading) Text(state.summaryText, style = FgType.Mono.copy(fontSize = 12.sp, lineHeight = 17.sp)) else Finished(state, onStart, onShare) { summary = true }
            is ProbeUiState.Failed -> Failed(state, partialMessage, onStart, onExportPartial)
        }
    }
}

@Composable
private fun Heading(title: String, body: String) {
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = FgType.Display)
        Text(body, style = FgType.Body.copy(color = FgColors.TextSecondary))
    }
}

@Composable
private fun ColumnScope.Ready(state: ProbeUiState.Ready, partialMessage: String?, onStart: () -> Unit, onExportPartial: () -> Unit, onClearSkips: () -> Unit) {
    Heading("O que este celular libera", "A sonda pergunta às câmeras, aos codificadores e aos microfones o que cada um faz, e mede. É com esse resultado que o app decide o que oferecer aqui.")
    if (state.interruptedStep != null) {
        val between = state.interruptedStep == ProbeJournal.BETWEEN_STEPS
        FgCard {
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("A última parou no meio", style = FgType.Label.copy(color = FgColors.Amber))
                Text(if (between) "Nenhum teste estava em andamento, então nada será pulado." else "Parou em “${state.interruptedStep}”. Esse teste será pulado, para a sonda conseguir terminar.", style = FgType.Secondary)
            }
        }
    }
    FgGroup("Antes de começar", note = "Nada é gravado em arquivo nem enviado: as imagens só são medidas.") {
        listOf(
            "Apoie o celular e aponte a câmera traseira para uma cena bem iluminada e cheia de detalhes.",
            "Não cubra as lentes nem mexa no celular até terminar.",
            "Leva até 3 minutos, e o aparelho pode esquentar um pouco.",
        ).forEachIndexed { index, text ->
            if (index > 0) FgDivider()
            Text(text, style = FgType.Body, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FgButton("Começar", HelpIds.PROBE_RUN, onStart, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
        if (state.hasPartial) FgButton("Salvar o relatório parcial", HelpIds.PROBE_PARTIAL, onExportPartial, Modifier.fillMaxWidth())
        if (state.skipped.isNotEmpty()) FgButton("Refazer os testes pulados (${state.skipped.size})", HelpIds.PROBE_CLEAR_SKIPS, onClearSkips, Modifier.fillMaxWidth())
        partialMessage?.let { Text(it, style = FgType.Secondary, modifier = Modifier.padding(horizontal = 4.dp)) }
    }
}

@Composable
private fun ColumnScope.Running(state: ProbeUiState.Running) {
    Heading("Medindo", "Deixe o celular parado, sem cobrir as lentes.")
    FgCard {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = FgColors.Amber, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                Text(state.title, style = FgType.Label, modifier = Modifier.weight(1f))
                Text("${state.elapsedMs / 1000} s", style = FgType.Mono.copy(color = FgColors.TextSecondary))
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(FgColors.CardHigh)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((state.elapsedMs / 1000f / BUDGET_SECONDS).coerceIn(0.01f, 1f)).clip(CircleShape).background(FgColors.Amber))
            }
        }
    }
    // Só o fim do registro: o começo já passou e ninguém rola uma lista que não para de crescer.
    Text(state.log.takeLast(12).joinToString("\n"), style = FgType.Mono.copy(color = FgColors.TextTertiary, fontSize = 12.sp, lineHeight = 17.sp), modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun ColumnScope.Finished(state: ProbeUiState.Finished, onStart: () -> Unit, onShare: (ProbeUiState.Finished) -> Unit, onSummary: () -> Unit) {
    val saved = state.export.downloadsUris.size == 2
    Heading("Sonda concluída", "Levou ${com.fgcine.feature.video.Clocks.spoken(state.durationMs)}. " + if (saved) "O relatório está na pasta Downloads, em ${state.export.baseName}." else "O relatório não pôde ser salvo em Downloads, mas pode ser compartilhado.")
    state.cameraWarning?.let { warning -> FgCard { Text(warning, style = FgType.Body, modifier = Modifier.padding(vertical = 10.dp)) } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FgButton("Compartilhar o relatório", HelpIds.PROBE_SHARE, { onShare(state) }, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY, icon = FgIcons.Share)
        FgButton("Medir de novo", HelpIds.PROBE_RUN, onStart, Modifier.fillMaxWidth(), icon = FgIcons.Restart)
    }
    FgGroup("Em números") {
        FeatureLevel.entries.forEachIndexed { index, level ->
            if (index > 0) FgDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(level.label, style = FgType.Label.copy(color = level.color), modifier = Modifier.weight(1f))
                Text("${state.counts[level] ?: 0}", style = FgType.Label)
            }
        }
        FgDivider()
        FgListRow("Ler o resumo completo", HelpIds.PROBE_SUMMARY, onSummary)
    }
    FgGroup("Recursos neste aparelho") {
        state.verdicts.sortedByDescending { it.level.ordinal }.forEachIndexed { index, verdict ->
            if (index > 0) FgDivider()
            Verdict(verdict)
        }
    }
}

@Composable
private fun ColumnScope.Failed(state: ProbeUiState.Failed, partialMessage: String?, onStart: () -> Unit, onExportPartial: () -> Unit) {
    Heading("A sonda não terminou", state.message)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FgButton("Tentar de novo", HelpIds.PROBE_RUN, onStart, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
        if (state.hasPartial) FgButton("Salvar o relatório parcial", HelpIds.PROBE_PARTIAL, onExportPartial, Modifier.fillMaxWidth())
        partialMessage?.let { Text(it, style = FgType.Secondary, modifier = Modifier.padding(horizontal = 4.dp)) }
    }
}

private val FeatureLevel.color: Color
    get() = when (this) {
        FeatureLevel.DISPONIVEL -> FgColors.Green
        FeatureLevel.LIMITADO -> FgColors.Amber
        FeatureLevel.INDISPONIVEL -> FgColors.TextSecondary
    }

@Composable
private fun Verdict(verdict: FeatureVerdict) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(verdict.name, style = FgType.Label)
            if (verdict.reason.isNotBlank()) Text(verdict.reason, style = FgType.Secondary)
        }
        FgBadge(verdict.level.label, verdict.level.color)
    }
}
