package com.fgcine.app

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.capabilities.model.FeatureLevel
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.probe.DisplaySnapshot
import com.fgcine.core.capabilities.probe.ProbeJournal
import com.fgcine.core.capabilities.probe.ProbeRunner
import com.fgcine.core.capabilities.report.ExportedReport
import com.fgcine.core.capabilities.report.ReportExporter
import com.fgcine.core.capabilities.report.ReportText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import android.os.Build

/** Estado da tela da sonda. A interface só lê daqui, e nunca bloqueia (seção 4.4). */
sealed interface ProbeUiState {
    data class Ready(val interruptedStep: String?, val hasPartial: Boolean, val skipped: Set<String>) : ProbeUiState
    data class Running(val title: String, val elapsedMs: Long, val log: List<String>) : ProbeUiState
    data class Finished(
        val summaryText: String,
        val verdicts: List<FeatureVerdict>,
        val export: ExportedReport,
        val durationMs: Long,
        val cameraWarning: String?,
    ) : ProbeUiState {
        val counts: Map<FeatureLevel, Int> = verdicts.groupingBy { it.level }.eachCount()
    }

    data class Failed(val message: String, val hasPartial: Boolean) : ProbeUiState
}

class ProbeViewModel(app: Application) : AndroidViewModel(app) {
    private val journal = ProbeJournal(app.filesDir)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = " " }

    private val _state = MutableStateFlow<ProbeUiState>(readyState())
    val state: StateFlow<ProbeUiState> = _state.asStateFlow()

    private val _partialMessage = MutableStateFlow<String?>(null)
    val partialMessage: StateFlow<String?> = _partialMessage.asStateFlow()

    private fun readyState(): ProbeUiState.Ready = ProbeUiState.Ready(
        interruptedStep = runCatching { journal.interruptedStep() }.getOrNull(),
        hasPartial = journal.partialFile.exists(),
        skipped = runCatching { journal.skipList() }.getOrDefault(emptySet()),
    )

    fun start(snapshot: DisplaySnapshot) {
        if (_state.value is ProbeUiState.Running) return
        val app = getApplication<Application>()
        _state.value = ProbeUiState.Running("Preparando", 0, emptyList())
        viewModelScope.launch(Dispatchers.Default) {
            val log = ArrayList<String>()
            try {
                val report = ProbeRunner(app, snapshot, journal).run { event ->
                    val time = "%3d s".format(event.elapsedMs / 1000)
                    log += "$time  ${event.title}"
                    _state.value = ProbeUiState.Running(event.title, event.elapsedMs, log.toList())
                }
                DeviceProfileStore(app).save(report.profile)
                val text = ReportText.build(report.profile, report.verdicts, report.skippedByPreviousCrash, report.interruptedPreviousRun)
                val json = prettyJson.encodeToString(JsonObject.serializer(), report.raw)
                val exported = withContext(Dispatchers.IO) {
                    ReportExporter.export(app, report.profile.system.model, json, text)
                }
                val drops = report.profile.cameraServiceDrops
                val warning = when {
                    drops.any { !it.recovered } -> "A câmera do sistema caiu durante um teste e ainda não voltou. Se o app Câmera não abrir, reinicie o celular."
                    drops.isNotEmpty() -> "A câmera do sistema caiu durante um teste e voltou sozinha. O relatório registra isso."
                    else -> null
                }
                _state.value = ProbeUiState.Finished(text, report.verdicts, exported, report.profile.durationMs, warning)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                runCatching { journal.crashFile.writeText(t.stackTraceToString()) }
                _state.value = ProbeUiState.Failed("${t.javaClass.simpleName}: ${t.message}", journal.partialFile.exists())
            }
        }
    }

    fun clearSkips() {
        journal.clearSkipList()
        _state.value = readyState()
    }

    /** Coloca em Downloads o que foi medido antes de a execução anterior parar. */
    fun exportPartial() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            _partialMessage.value = try {
                val partial = journal.partialFile.readText()
                val note = "Relatório parcial: a sonda parou durante \"${journal.interruptedStep()}\".\n" +
                    (journal.crashFile.takeIf { it.exists() }?.readText()?.let { "Erro registrado:\n$it\n" } ?: "")
                val exported = ReportExporter.export(app, Build.MODEL + "_parcial", partial, note)
                if (exported.downloadsUris.size == 2) "Salvo em Downloads: ${exported.baseName}" else "Não foi possível salvar: ${exported.downloadsError}"
            } catch (t: Throwable) {
                "Não foi possível salvar: ${t.message}"
            }
        }
    }

    fun shareUris(export: ExportedReport): ArrayList<Uri> {
        val app = getApplication<Application>()
        return ArrayList(export.shareFiles.map { FileProvider.getUriForFile(app, "${app.packageName}.relatorios", it) })
    }
}
