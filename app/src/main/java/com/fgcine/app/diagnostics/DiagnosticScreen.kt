package com.fgcine.app.diagnostics

import android.app.Application
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgBadge
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgCard
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgPage
import com.fgcine.designsystem.FgSectionTitle
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.SquircleShape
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
    private val prefs = app.getSharedPreferences("diagnostico", Context.MODE_PRIVATE)

    val running: Boolean get() = _state.value is DiagnosticUiState.Running

    fun start() {
        if (job?.isActive == true) return
        markOffered()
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

    /** Uma versão nova pede o diagnóstico uma vez, na primeira abertura. */
    fun shouldOffer(versionCode: Long): Boolean = prefs.getLong(OFFERED_KEY, 0L) < versionCode

    fun markOffered() {
        val app = getApplication<Application>()
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode }.getOrDefault(0L)
        prefs.edit { putLong(OFFERED_KEY, version) }
    }

    private companion object {
        const val CAMERA_RELEASE_MS = 900L
        const val OFFERED_KEY = "versao_oferecida"
    }
}

/**
 * O autodiagnóstico (sonda do app): grava, fotografa, abre câmeras, testa microfones, looks e o
 * teleprompter, e conta em português o que achou. O relatório vai para Documents/FGCine/Diagnostico.
 */
@Composable
fun DiagnosticScreen(viewModel: DiagnosticViewModel, onBack: () -> Unit, onShare: (DiagnosticReport) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FgPage("Autodiagnóstico", onBack = { if (!viewModel.running) onBack() }) {
        AnimatedContent(state, contentKey = { it::class }, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "etapa") { current ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (current) {
                    DiagnosticUiState.Idle -> Intro(viewModel::start)
                    is DiagnosticUiState.Running -> Progress(current, viewModel::stop)
                    is DiagnosticUiState.Finished -> Results(current.report, { onShare(current.report) }, viewModel::start)
                    is DiagnosticUiState.Failed -> FgCard {
                        Text("O diagnóstico parou", style = FgType.Title)
                        Text(current.message, style = FgType.Body)
                        FgButton("Tentar de novo", HelpIds.DIAG_RUN, viewModel::start, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY)
                    }
                }
            }
        }
    }
}

@Composable
private fun Intro(onStart: () -> Unit) {
    FgCard {
        Text("Confere o app sozinho", style = FgType.Title)
        Text(
            "Grava alguns segundos em cada resolução e taxa, tira uma foto, abre cada câmera, testa os microfones, os looks de cor e o teleprompter. " +
                "Depois confere cada arquivo: se a imagem é a mesma que a câmera viu, se a taxa e o som estão certos. Os arquivos de teste são apagados no fim.",
            style = FgType.Body,
        )
        Text("Leva de 3 a 8 minutos. Apoie o celular apontado para algo iluminado e com detalhes, e não mexa até terminar.", style = FgType.Secondary)
        FgButton("Começar", HelpIds.DIAG_RUN, onStart, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY, icon = FgIcons.Pulse)
    }
}

@Composable
private fun Progress(state: DiagnosticUiState.Running, onStop: () -> Unit) {
    val fraction by animateFloatAsState(state.fraction, tween(500), label = "progresso")
    FgCard {
        Text("Conferindo…", style = FgType.Title)
        AnimatedContent(state.step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "passo") { step ->
            Text(step, style = FgType.Label.copy(color = FgColors.Amber))
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(SquircleShape(4.dp)).background(FgColors.CardHigh)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(SquircleShape(4.dp)).background(FgColors.Amber))
        }
        Text("${(state.fraction * 100).toInt()}% · não mexa no celular", style = FgType.Secondary)
        FgButton("Parar", HelpIds.DIAG_RUN, onStop, Modifier.fillMaxWidth(), style = FgButtonStyle.DANGER)
    }
}

@Composable
private fun Results(report: DiagnosticReport, onShare: () -> Unit, onRunAgain: () -> Unit) {
    var onlyProblems by rememberSaveable { mutableStateOf(report.failures + report.warnings > 0) }
    FgCard {
        val (title, color) = when {
            report.failures > 0 -> "${report.failures} problema(s) encontrado(s)" to FgColors.RecRed
            report.warnings > 0 -> "Tudo funciona, com ${report.warnings} aviso(s)" to FgColors.Amber
            else -> "Tudo certo" to FgColors.Green
        }
        Text(title, style = FgType.Title.copy(color = color))
        Text("${report.items.size} conferências em ${report.durationMs / 1000} s.", style = FgType.Secondary)
        Text(report.savedAs?.let { "Relatório salvo em $it" } ?: "O relatório não pôde ser salvo no armazenamento.", style = FgType.Secondary)
        FgButton("Compartilhar relatório", HelpIds.DIAG_SHARE, onShare, Modifier.fillMaxWidth(), style = FgButtonStyle.PRIMARY, icon = FgIcons.Share, enabled = report.savedUri != null)
        FgButton("Rodar de novo", HelpIds.DIAG_RUN, onRunAgain, Modifier.fillMaxWidth(), icon = FgIcons.Restart)
    }
    FgCard { FgToggleRow("Mostrar só problemas e avisos", HelpIds.DIAG_RUN, onlyProblems) { onlyProblems = it } }
    val shown = report.items.filter { !onlyProblems || it.status == CheckStatus.FALHA || it.status == CheckStatus.AVISO }
    if (shown.isEmpty()) Text("Nenhum problema nem aviso.", style = FgType.Secondary)
    shown.groupBy { it.area }.forEach { (area, items) ->
        FgSectionTitle(area)
        FgCard {
            items.forEach { item -> CheckRow(item) }
        }
    }
}

@Composable
private fun CheckRow(item: CheckItem) {
    var open by rememberSaveable(item.area, item.name) { mutableStateOf(item.status == CheckStatus.FALHA) }
    Column(Modifier.fillMaxWidth().fgControl(HelpIds.DIAG_RUN, pressScale = 0.98f) { open = !open }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.name, style = FgType.Label, modifier = Modifier.weight(1f))
            val color = when (item.status) {
                CheckStatus.OK -> FgColors.Green
                CheckStatus.AVISO -> FgColors.Amber
                CheckStatus.FALHA -> FgColors.RecRed
                CheckStatus.INFO -> FgColors.Blue
            }
            FgBadge(item.status.label, color)
        }
        AnimatedVisibility(open, enter = fadeIn() + expandVertically()) {
            Text(item.detail, style = FgType.Secondary)
        }
    }
}
