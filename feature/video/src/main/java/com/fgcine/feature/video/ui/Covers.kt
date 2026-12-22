package com.fgcine.feature.video.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.Clocks
import com.fgcine.feature.video.SearchProgress

/** Uma tela cheia com um recado no meio. */
@Composable
private fun Cover(icon: ImageVector, title: String, body: String, back: Color, action: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(back), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = FgColors.TextSecondary, modifier = Modifier.size(36.dp))
            Text(title, style = FgType.Title, textAlign = TextAlign.Center)
            Text(body, style = FgType.Body.copy(color = FgColors.TextSecondary), textAlign = TextAlign.Center)
            if (action != null) Box(Modifier.padding(top = 12.dp)) { action() }
        }
    }
}

/** A câmera em descanso: um toque em qualquer lugar volta. */
@Composable
internal fun StandbyScreen(viewModel: CameraViewModel) {
    Cover(
        FgIcons.Moon, "A câmera está descansando", "Ficou três minutos parada e foi desligada para poupar bateria. Toque para voltar.", Color(0xF2000000),
        modifier = Modifier.fgControl(HelpIds.VIDEO_STANDBY, ignoresHelpMode = true, pressScale = 1f) { viewModel.touch() },
    )
}

@Composable
internal fun PermissionScreen(onRequest: () -> Unit) {
    Cover(
        FgIcons.Camera, "Falta permitir a câmera", "O FG Cine mostra e grava o que a câmera vê. Nada sai do seu celular.", FgColors.Black,
        action = { FgButton("Permitir", HelpIds.CAMERA_PERMISSION, onRequest, style = FgButtonStyle.PRIMARY) },
        modifier = Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
    )
}

/**
 * Tela apagada durante a gravação: preto puro, brilho mínimo e nenhum desenho do visor. O tempo fica pequeno e anda
 * para não marcar a tela.
 */
@Composable
internal fun DarkScreen(viewModel: CameraViewModel) {
    val live by viewModel.telemetry.collectAsStateWithLifecycle()
    WindowBrightness(0.01f)
    val minute = (live.elapsedMs / 60_000).toInt()
    val drift by animateFloatAsState(((minute * 37) % 100) / 100f - 0.5f, FgMotion.fade(1_200), label = "deriva")
    Box(
        Modifier.fillMaxSize().background(Color.Black).fgControl(HelpIds.VIDEO_SCREEN_OFF, ignoresHelpMode = true, pressScale = 1f) { viewModel.setScreenDark(false) },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.offset(x = (drift * 120).dp, y = (drift * 200).dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Clocks.counter(live.elapsedMs), style = FgType.Mono.copy(color = Color(0xFF8A2A24), fontSize = 22.sp, lineHeight = 26.sp))
            Text("Gravando. Toque para acender.", style = FgType.Secondary.copy(color = Color(0xFF55555C)))
        }
    }
}

/** A tela inteira branca e no brilho máximo: é o flash das selfies. */
@Composable
internal fun SelfieLight() {
    WindowBrightness(1f)
    Box(Modifier.fillMaxSize().background(Color(0xFFFFF6EC)))
}

/** O brilho da janela enquanto isto está na tela; ao sair, volta o do sistema. */
@Composable
private fun WindowBrightness(value: Float) {
    val window = LocalActivity.current?.window
    DisposableEffect(window, value) {
        window?.attributes = window?.attributes?.apply { screenBrightness = value }
        onDispose { window?.attributes = window?.attributes?.apply { screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
    }
}

/** A procura de um formato: o que está acontecendo, quanto falta e como desistir. */
@Composable
internal fun SearchScreen(search: SearchProgress, onCancel: () -> Unit) {
    val progress by animateFloatAsState(if (search.total > 0) search.step.toFloat() / search.total else 0f, FgMotion.fade(400), label = "busca")
    Box(Modifier.fillMaxSize().background(Color(0xEB000000)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Canvas(Modifier.size(64.dp)) {
                val line = 5.dp.toPx()
                val area = Size(size.width - line, size.height - line)
                drawArc(FgColors.CardHigh, 0f, 360f, false, Offset(line / 2, line / 2), area, style = Stroke(line))
                drawArc(FgColors.Amber, -90f, 360f * progress.coerceAtLeast(0.02f), false, Offset(line / 2, line / 2), area, style = Stroke(line, cap = StrokeCap.Round))
            }
            Text("Procurando ${search.label}", style = FgType.Title, textAlign = TextAlign.Center)
            Text(
                if (search.step == 0) "Preparando a câmera…" else "Pedido ${search.step} de ${search.total}. O app pede o formato à câmera, grava um trecho curto e confere a imagem. Deixe o celular parado, com a cena iluminada.",
                style = FgType.Body.copy(color = FgColors.TextSecondary), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            FgButton("Parar", HelpIds.VIDEO_SEARCH, onCancel, Modifier.padding(top = 8.dp))
        }
    }
}
