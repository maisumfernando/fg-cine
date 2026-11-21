package com.fgcine.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fgcine.core.capabilities.model.FeatureLevel
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.probe.ProbeJournal
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgPillButton
import com.fgcine.designsystem.FgType

private val BudgetSeconds = 180f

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
    Box(
        Modifier
            .fillMaxSize()
            .background(FgColors.Black)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp),
    ) {
        when (state) {
            is ProbeUiState.Ready -> ReadyContent(state, partialMessage, onStart, onExportPartial, onClearSkips, onBack)
            is ProbeUiState.Running -> RunningContent(state)
            is ProbeUiState.Finished -> FinishedContent(state, onStart, onShare, onBack)
            is ProbeUiState.Failed -> FailedContent(state, partialMessage, onStart, onExportPartial)
        }
    }
}

@Composable
private fun ReadyContent(
    state: ProbeUiState.Ready,
    partialMessage: String?,
    onStart: () -> Unit,
    onExportPartial: () -> Unit,
    onClearSkips: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("FG Cine", style = FgType.Title.copy(fontSize = 30.sp))
        Text("Sonda de capacidades", color = FgColors.Amber, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(
            "Este teste descobre o que o seu celular libera para o FG Cine: câmeras, taxas de quadros, " +
                "codificadores e microfones. O resultado decide o que o app vai poder fazer aqui.",
            style = FgType.Body,
        )
        Card {
            Text("Antes de começar", style = FgType.Section)
            Step("Apoie o celular em um lugar firme.")
            Step("Aponte a câmera traseira para uma cena bem iluminada e cheia de detalhes.")
            Step("Não cubra as lentes nem mexa no celular até terminar.")
            Step("Leva até 3 minutos. A tela fica ligada e o aparelho pode esquentar um pouco.")
            Step("O app vai pedir acesso à câmera e ao microfone. Nada é gravado em arquivo nem enviado: as imagens só são medidas.")
        }
        if (state.interruptedStep != null) {
            Card {
                Text("A última execução parou no meio", style = FgType.Section.copy(color = FgColors.Amber))
                if (state.interruptedStep == ProbeJournal.BETWEEN_STEPS) {
                    Text("Nenhum teste estava em andamento, então nada será pulado. Pode executar de novo.", style = FgType.Secondary)
                } else {
                    Text("Ela parou em: ${state.interruptedStep}. Esse teste será pulado para a sonda conseguir terminar.", style = FgType.Secondary)
                }
            }
        }
        FgPillButton("Executar sonda", HelpIds.PROBE_RUN, onStart, Modifier.fillMaxWidth(), primary = true)
        if (state.hasPartial) {
            FgPillButton("Salvar relatório parcial", HelpIds.PROBE_PARTIAL, onExportPartial, Modifier.fillMaxWidth())
        }
        if (state.skipped.isNotEmpty()) {
            Text("Testes pulados: ${state.skipped.joinToString()}", style = FgType.Secondary)
            FgPillButton("Refazer testes pulados", HelpIds.PROBE_CLEAR_SKIPS, onClearSkips, Modifier.fillMaxWidth())
        }
        partialMessage?.let { Text(it, style = FgType.Secondary) }
        FgPillButton("Voltar para a câmera", HelpIds.PROBE_BACK, onBack, Modifier.fillMaxWidth())
        Text("Toque longo em qualquer botão explica para que ele serve.", style = FgType.Secondary)
    }
}

@Composable
private fun RunningContent(state: ProbeUiState.Running) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.log.size) {
        if (state.log.isNotEmpty()) listState.animateScrollToItem(state.log.lastIndex)
    }
    Column(Modifier.fillMaxSize().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Sonda em andamento", style = FgType.Title)
        Text("Deixe o celular parado, sem cobrir as lentes.", style = FgType.Secondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(color = FgColors.Amber, strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
            Text(state.title, style = FgType.Body.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
        }
        LinearProgressIndicator(
            progress = { (state.elapsedMs / 1000f / BudgetSeconds).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = FgColors.Amber,
            trackColor = FgColors.Hairline,
        )
        Text("${state.elapsedMs / 1000} s de no máximo 3 min", style = FgType.Mono)
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(state.log) { line -> Text(line, style = FgType.Mono, modifier = Modifier.padding(vertical = 2.dp)) }
        }
    }
}

@Composable
private fun FinishedContent(
    state: ProbeUiState.Finished,
    onStart: () -> Unit,
    onShare: (ProbeUiState.Finished) -> Unit,
    onBack: () -> Unit,
) {
    var showSummary by remember { mutableStateOf(false) }
    if (showSummary) {
        Column(Modifier.fillMaxSize().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(state.summaryText, style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp, lineHeight = 17.sp))
            }
            FgPillButton("Voltar", HelpIds.PROBE_SUMMARY, { showSummary = false }, Modifier.fillMaxWidth())
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Sonda concluída", style = FgType.Title)
                Text("Levou ${state.durationMs / 1000} s.", style = FgType.Secondary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Count(FeatureLevel.DISPONIVEL, state.counts[FeatureLevel.DISPONIVEL] ?: 0, Modifier.weight(1f))
                    Count(FeatureLevel.LIMITADO, state.counts[FeatureLevel.LIMITADO] ?: 0, Modifier.weight(1f))
                    Count(FeatureLevel.INDISPONIVEL, state.counts[FeatureLevel.INDISPONIVEL] ?: 0, Modifier.weight(1f))
                }
                state.cameraWarning?.let { warning ->
                    Card {
                        Text("Atenção", style = FgType.Section.copy(color = FgColors.Amber))
                        Text(warning, style = FgType.Secondary)
                    }
                }
                val saved = state.export.downloadsUris.size == 2
                Card {
                    Text(if (saved) "Salvo na pasta Downloads" else "Não consegui salvar em Downloads", style = FgType.Section)
                    Text("${state.export.baseName}.json e .txt", style = FgType.Mono)
                    state.export.downloadsError?.let { Text(it, style = FgType.Secondary) }
                    if (!saved) Text("Use o botão Compartilhar relatório: ele funciona mesmo assim.", style = FgType.Secondary)
                }
                FgPillButton("Compartilhar relatório", HelpIds.PROBE_SHARE, { onShare(state) }, Modifier.fillMaxWidth(), primary = true)
                FgPillButton("Ver resumo", HelpIds.PROBE_SUMMARY, { showSummary = true }, Modifier.fillMaxWidth())
                FgPillButton("Executar sonda de novo", HelpIds.PROBE_RUN, onStart, Modifier.fillMaxWidth())
                FgPillButton("Voltar para a câmera", HelpIds.PROBE_BACK, onBack, Modifier.fillMaxWidth())
                Text("Recursos neste aparelho", style = FgType.Section, modifier = Modifier.padding(top = 8.dp))
            }
        }
        items(state.verdicts.sortedBy { it.level.ordinal }.reversed(), key = { it.id }) { VerdictRow(it) }
        item { Box(Modifier.height(24.dp)) }
    }
}

@Composable
private fun FailedContent(
    state: ProbeUiState.Failed,
    partialMessage: String?,
    onStart: () -> Unit,
    onExportPartial: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("A sonda não terminou", style = FgType.Title)
        Text(state.message, style = FgType.Mono)
        if (state.hasPartial) {
            FgPillButton("Salvar relatório parcial", HelpIds.PROBE_PARTIAL, onExportPartial, Modifier.fillMaxWidth(), primary = true)
        }
        partialMessage?.let { Text(it, style = FgType.Secondary) }
        FgPillButton("Executar sonda de novo", HelpIds.PROBE_RUN, onStart, Modifier.fillMaxWidth(), primary = !state.hasPartial)
    }
}

@Composable
private fun Count(level: FeatureLevel, count: Int, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(FgColors.Glass)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(level.icon, fontSize = 20.sp)
        Text("$count", style = FgType.Title)
        Text(level.label, style = FgType.Secondary.copy(fontSize = 11.sp))
    }
}

@Composable
private fun VerdictRow(verdict: FeatureVerdict) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(verdict.level.icon, fontSize = 16.sp)
        Column(Modifier.weight(1f)) {
            Text(verdict.name, style = FgType.Body)
            if (verdict.reason.isNotBlank()) Text(verdict.reason, style = FgType.Secondary)
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(FgColors.Glass)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun Step(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•", color = FgColors.Amber, fontWeight = FontWeight.Bold)
        Text(text, style = FgType.Secondary.copy(color = FgColors.TextPrimary))
    }
}
