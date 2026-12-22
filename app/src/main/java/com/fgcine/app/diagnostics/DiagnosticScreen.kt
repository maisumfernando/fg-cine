package com.fgcine.app.diagnostics

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgBadge
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgGroup
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgPage
import com.fgcine.designsystem.FgSegmented
import com.fgcine.designsystem.FgSpace
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface DiagnosticUiState {
    data object Idle : DiagnosticUiState
    data class Running(val step: String, val fraction: Float) : DiagnosticUiState
    data class Finished(val report: DiagnosticReport) : DiagnosticUiState
    data class Failed(val message: String) : DiagnosticUiState
}

class DiagnosticViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow<DiagnosticUiState>(DiagnosticUiState.Idle)
    val state: StateFlow<DiagnosticUiState> = _state.asStateFlow()
    private var job: Job? = null

    val running: Boolean get() = _state.value is DiagnosticUiState.Running

    fun start() {
        if (job?.isActive == true) return
        _state.value = DiagnosticUiState.Running("Preparando", 0f)
        job = viewModelScope.launch(Dispatchers.Default) {
            // A câmera do visor precisa terminar de fechar antes de o diagnóstico abrir a dele.
            delay(CAMERA_RELEASE_MS)
            try {
                val report = DiagnosticRunner(getApplication(), CrashLog(getApplication<Application>().filesDir)).run { step, fraction ->
                    _state.value = DiagnosticUiState.Running(step, fraction)
                }
                _state.value = DiagnosticUiState.Finished(report)
            } catch (e: CancellationException) {
                _state.value = DiagnosticUiState.Idle
                throw e
            } catch (t: Throwable) {
                _state.value = DiagnosticUiState.Failed(t.message ?: t.javaClass.simpleName)
            }
        }
    }

    fun stop() {
        job?.cancel()
        _state.value = DiagnosticUiState.Idle
    }

    private companion object {
        const val CAMERA_RELEASE_MS = 900L
    }
}

/** O autodiagnóstico: explica o que vai fazer, mostra o andamento e conta em português o que achou. */
@Composable
fun DiagnosticScreen(viewModel: DiagnosticViewModel, onBack: () -> Unit, onShare: (DiagnosticReport) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FgPage("Autodiagnóstico", onBack.takeIf { state !is DiagnosticUiState.Running }) {
        AnimatedContent(state, contentKey = { it::class }, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "etapa") { current ->
            Column(verticalArrangement = Arrangement.spacedBy(FgSpace.Group)) {
                when (current) {
                    DiagnosticUiState.Idle -> Intro(viewModel::start)
                    is DiagnosticUiState.Running -> Progress(current, viewModel::stop)
                    is DiagnosticUiState.Finished -> Results(current.report, { onShare(current.report) }, viewModel::start)
                    is DiagnosticUiState.Failed -> {
                        Heading("O diagnóstico parou", current.message)
                        FgButton("Tentar de novo", HelpIds.DIAG_RUN, viewModel::start, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(title: String, body: String, color: androidx.compose.ui.graphics.Color = FgColors.TextPrimary) {
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = FgType.Display.copy(color = color))
        Text(body, style = FgType.Body.copy(color = FgColors.TextSecondary))
    }
}

@Composable
private fun Intro(onStart: () -> Unit) {
    Heading("O app confere a si mesmo", "Grava alguns segundos em cada formato, fotografa em cada modo e testa os microfones, os looks e o teleprompter. Depois abre cada arquivo e compara com o que a câmera viu.")
    FgGroup("Antes de começar", note = "Os arquivos de teste são apagados no fim. Só o relatório fica, em Documentos/FGCine.") {
        listOf(
            "Apoie o celular apontado para uma cena iluminada e com detalhes.",
            "Não mexa nele até terminar. Leva de 5 a 10 minutos.",
            "O app também procura formatos que a câmera não anuncia, como 4K a 60 na frontal.",
        ).forEachIndexed { index, text ->
            if (index > 0) FgDivider()
            Text(text, style = FgType.Body, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
    FgButton("Começar", HelpIds.DIAG_RUN, onStart, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
}

@Composable
private fun Progress(state: DiagnosticUiState.Running, onStop: () -> Unit) {
    val fraction by animateFloatAsState(state.fraction, tween(500), label = "progresso")
    Heading("Conferindo", "Não mexa no celular.")
    FgCard {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AnimatedContent(state.step, Modifier.weight(1f), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "passo") { step -> Text(step, style = FgType.Label) }
                Text("${(state.fraction * 100).toInt()}%", style = FgType.Mono.copy(color = FgColors.TextSecondary))
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(FgColors.CardHigh)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0.01f, 1f)).clip(CircleShape).background(FgColors.Amber))
            }
        }
    }
    FgButton("Parar", HelpIds.DIAG_RUN, onStop, Modifier.fillMaxWidth())
}

@Composable
private fun Results(report: DiagnosticReport, onShare: () -> Unit, onRunAgain: () -> Unit) {
    val problems = report.failures + report.warnings
    var onlyProblems by rememberSaveable { mutableStateOf(problems > 0) }
    val (title, color) = when {
        report.failures == 1 -> "Um problema encontrado" to FgColors.RecRed
        report.failures > 1 -> "${report.failures} problemas encontrados" to FgColors.RecRed
        report.warnings == 1 -> "Funciona, com um aviso" to FgColors.Amber
        report.warnings > 1 -> "Funciona, com ${report.warnings} avisos" to FgColors.Amber
        else -> "Tudo certo" to FgColors.Green
    }
    Heading(title, "${report.items.size} conferências em ${com.fgcine.feature.video.Clocks.spoken(report.durationMs)}. " + (report.savedAs?.let { "O relatório está em $it." } ?: "O relatório não pôde ser salvo."), color)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FgButton("Compartilhar o relatório", HelpIds.DIAG_SHARE, onShare, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY, icon = FgIcons.Share, enabled = report.savedUri != null)
        FgButton("Conferir de novo", HelpIds.DIAG_RUN, onRunAgain, Modifier.fillMaxWidth(), icon = FgIcons.Restart)
    }
    FgSegmented(listOf(true, false), { if (it) "Problemas ($problems)" else "Tudo (${report.items.size})" }, { it == onlyProblems }, HelpIds.DIAG_RUN, { onlyProblems = it })
    val shown = report.items.filter { !onlyProblems || it.status == CheckStatus.FALHA || it.status == CheckStatus.AVISO }
    if (shown.isEmpty()) Text("Nenhum problema nem aviso.", style = FgType.Body.copy(color = FgColors.TextSecondary), modifier = Modifier.padding(horizontal = 4.dp))
    shown.groupBy { it.area }.forEach { (area, items) ->
        FgGroup(area) {
            items.forEachIndexed { index, item ->
                if (index > 0) FgDivider()
                CheckRow(item)
            }
        }
    }
}

@Composable
private fun CheckRow(item: CheckItem) {
    var open by rememberSaveable(item.area, item.name) { mutableStateOf(item.status == CheckStatus.FALHA || item.status == CheckStatus.AVISO) }
    Column(Modifier.fillMaxWidth().fgControl(HelpIds.DIAG_RUN, pressScale = 0.99f, label = if (open) "Recolher" else "Ver detalhes") { open = !open }.padding(vertical = 6.dp)) {
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(item.name, style = FgType.Label, modifier = Modifier.weight(1f))
            FgBadge(
                item.status.label,
                when (item.status) {
                    CheckStatus.OK -> FgColors.Green
                    CheckStatus.AVISO -> FgColors.Amber
                    CheckStatus.FALHA -> FgColors.RecRed
                    CheckStatus.INFO -> FgColors.TextSecondary
                },
            )
        }
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { Text(item.detail, style = FgType.Secondary, modifier = Modifier.padding(bottom = 6.dp)) }
    }
}
