package com.fgcine.feature.video.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgDivider
import com.fgcine.designsystem.FgGroup
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgListRow
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgSheet
import com.fgcine.designsystem.FgToggleRow
import com.fgcine.designsystem.FgType
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.TvState
import com.fgcine.feature.video.TvStep
import kotlinx.coroutines.delay

/** A imagem da câmera na TV: achar, autorizar uma vez e, dali em diante, só usar. */
@Composable
internal fun TvPanel(tv: TvState, viewModel: CameraViewModel, nav: CameraNav, visible: Boolean) {
    LaunchedEffect(visible) { if (!visible) viewModel.tv.stopSearch() }
    FgSheet(visible, viewModel::closePanel, title = "Ver na TV") {
        AnimatedContent(tv.step, transitionSpec = { fadeIn(FgMotion.fade()) togetherWith fadeOut(FgMotion.fade()) }, label = "etapa da TV") { step ->
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (step) {
                    TvStep.READY -> Connected(tv, viewModel)
                    TvStep.PAIRING -> Pairing(tv, viewModel)
                    TvStep.CONNECTING -> Waiting("Falando com ${tv.tv?.name ?: "a TV"}…")
                    TvStep.IDLE -> Choose(tv, viewModel, nav)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Choose(tv: TvState, viewModel: CameraViewModel, nav: CameraNav) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(tv.searching) {
        late = false
        if (tv.searching) {
            delay(LATE_MS)
            late = true
        }
    }
    Text(
        "A imagem limpa da câmera aparece numa TV com o FG Launcher, já com o look e sem grade nem avisos. Ela vai direto pelo Wi-Fi da casa, protegida, e não passa pela internet.",
        style = FgType.Body.copy(color = FgColors.TextSecondary),
    )
    tv.problem?.let { Text(it, style = FgType.Body.copy(color = FgColors.Amber), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    if (tv.searching) {
        if (tv.found.isEmpty()) Waiting("Procurando TVs…") else {
            FgGroup("Escolha a TV") {
                tv.found.forEachIndexed { i, found ->
                    if (i > 0) FgDivider()
                    FgListRow(found.peer.name, HelpIds.TV_VIEW, { viewModel.tv.choose(found) }, icon = FgIcons.Tv, value = if (tv.known.any { it.id == found.peer.id }) "autorizada" else null)
                }
            }
        }
        if (late && tv.found.isEmpty()) {
            Text(
                "Nenhuma TV respondeu ainda. Abra o FG Launcher na TV (versão 1.1 ou mais nova) e confira se ela e o celular estão no mesmo Wi-Fi. Redes de visitantes costumam separar os aparelhos.",
                style = FgType.Secondary,
            )
        }
    } else {
        FgButton("Procurar a TV", HelpIds.TV_VIEW, { nav.useLocalNetwork(viewModel.tv::search) }, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY, FgIcons.Search)
    }
    Known(tv, viewModel)
}

/** O número grande, igual nas duas telas. É a única pergunta, e só na primeira vez. */
@Composable
private fun ColumnScope.Pairing(tv: TvState, viewModel: CameraViewModel) {
    val name = tv.tv?.name ?: "a TV"
    // Depois do sim, o número continua à vista: a outra tela ainda espera por quem vai conferir.
    val shown = remember { mutableStateOf(tv.code.orEmpty()) }
    if (tv.code != null) shown.value = tv.code
    val spaced = shown.value.chunked(3).joinToString(" ")
    Text(if (tv.code != null) "$name mostra este mesmo número?" else "Agora confirme na TV, com o controle remoto.", style = FgType.Body)
    Text(spaced, style = FgType.Display.copy(fontSize = 46.sp, lineHeight = 56.sp, letterSpacing = 3.sp, color = FgColors.Amber), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { contentDescription = shown.value.toList().joinToString(" ") })
    if (tv.code != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FgButton("Não é", HelpIds.TV_CONFIRM, { viewModel.tv.confirm(false) }, Modifier.weight(1f))
            FgButton("É o mesmo", HelpIds.TV_CONFIRM, { viewModel.tv.confirm(true) }, Modifier.weight(1f), FgButtonStyle.PRIMARY)
        }
        Text("Só na primeira vez. Se os números forem diferentes, outra pessoa pode estar tentando receber a sua imagem.", style = FgType.Secondary)
    } else {
        FgButton("Cancelar", HelpIds.TV_CONFIRM, viewModel.tv::disconnect, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ColumnScope.Connected(tv: TvState, viewModel: CameraViewModel) {
    val name = tv.tv?.name ?: "A TV"
    Text(
        when {
            tv.watching && tv.listening -> "$name está mostrando a câmera e tocando o som no fone."
            tv.watching -> "$name está mostrando a câmera."
            else -> "$name está conectada. A imagem só sai daqui quando alguém pede para ver."
        },
        style = FgType.Body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (!tv.watching) FgButton("Mostrar na TV agora", HelpIds.TV_SHOW, viewModel.tv::show, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY, FgIcons.Tv)
    FgGroup(null) {
        FgToggleRow("Avisar a TV ao abrir o app", HelpIds.TV_AUTOMATIC, tv.automatic, "Ela reconhece o celular e oferece a imagem.", onChange = viewModel.tv::setAutomatic)
        FgDivider()
        FgToggleRow("Imagem espelhada na TV", HelpIds.TV_MIRROR, tv.mirrored, "Como num espelho, para se enquadrar. O vídeo gravado não muda.", onChange = viewModel.tv::setMirrored)
    }
    FgButton("Desconectar", HelpIds.TV_VIEW, viewModel.tv::disconnect, Modifier.fillMaxWidth())
    Known(tv, viewModel)
}

@Composable
private fun Known(tv: TvState, viewModel: CameraViewModel) {
    if (tv.known.isEmpty()) return
    FgGroup("TVs autorizadas") {
        tv.known.forEachIndexed { i, peer ->
            if (i > 0) FgDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(peer.name, style = FgType.Label, modifier = Modifier.weight(1f))
                FgButton("Esquecer", HelpIds.TV_FORGET, { viewModel.tv.forget(peer.id) }, style = FgButtonStyle.QUIET, compact = true)
            }
        }
    }
}

@Composable
private fun Waiting(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(22.dp), color = FgColors.Amber, strokeWidth = 2.dp)
        Text(text, style = FgType.Body)
    }
}

/** Depois de quanto tempo sem resposta a tela explica o que conferir. */
private const val LATE_MS = 7_000L
