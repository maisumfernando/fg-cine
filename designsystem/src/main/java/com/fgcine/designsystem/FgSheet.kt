package com.fgcine.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.fgcine.core.help.HelpEntry
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Folha que sobe da borda de baixo com mola, sobre um fundo que escurece. Tocar fora, puxar para baixo ou o X fecham.
 * Ela encosta na borda da tela: só os cantos de cima são redondos.
 * @param fullHeight ocupa quase a tela toda, como uma página de ajustes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FgSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String? = null,
    fullHeight: Boolean = false,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    AnimatedVisibility(visible, enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade())) {
        Box(Modifier.fillMaxSize().background(FgColors.Scrim).pointerInput(Unit) { detectTapGestures { onDismiss() } })
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(FgMotion.sheetOffset) { it },
        exit = slideOutVertically(FgMotion.sheetOffset) { it } + fadeOut(FgMotion.fade()),
    ) {
        // Girada com o celular deitado, as barras do sistema ficam em outros lados: a folha usa margens próprias. Em pé, ela
        // para abaixo do furo da câmera mesmo com a barra de status escondida, como na tela da câmera.
        val turned = LocalTurn.current != 0
        val scope = rememberCoroutineScope()
        val dismiss by rememberUpdatedState(onDismiss)
        var dragPx by remember { mutableFloatStateOf(0f) }
        var sheetHeight by remember { mutableIntStateOf(0) }
        fun settle(velocity: Float) {
            if (dragPx > sheetHeight * DISMISS_FRACTION || velocity > DISMISS_VELOCITY) {
                dismiss()
            } else {
                scope.launch { animate(dragPx, 0f, animationSpec = FgMotion.snappy()) { value, _ -> dragPx = value } }
            }
        }
        val pullDown = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    // Subindo o dedo com a folha já puxada: primeiro ela volta ao lugar, depois o conteúdo rola.
                    if (source != NestedScrollSource.UserInput || available.y >= 0f || dragPx <= 0f) return Offset.Zero
                    val used = maxOf(available.y, -dragPx)
                    dragPx += used
                    return Offset(0f, used)
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                    dragPx += available.y
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (dragPx <= 0f) return Velocity.Zero
                    settle(available.y)
                    return available
                }
            }
        }
        val drag = Modifier.draggable(
            rememberDraggableState { delta -> dragPx = (dragPx + delta).coerceAtLeast(0f) },
            Orientation.Vertical,
            onDragStopped = { velocity -> settle(velocity) },
        )
        Box(Modifier.fillMaxSize().then(if (turned) Modifier.padding(top = 12.dp) else Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).padding(top = 8.dp)), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .then(if (fullHeight) Modifier.fillMaxHeight() else Modifier)
                    .offset { IntOffset(0, dragPx.roundToInt()) }
                    .onSizeChanged { sheetHeight = it.height }
                    .clip(FgShapes.Sheet)
                    .background(FgColors.Surface)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .then(if (turned) Modifier else Modifier.imePadding()),
            ) {
                Column(Modifier.fillMaxWidth().then(drag)) {
                    Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(FgColors.Raised))
                    }
                    if (title != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = FgSpace.Page, end = FgSpace.Page - 12.dp).height(52.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(title, style = FgType.Title, modifier = Modifier.weight(1f).semantics { heading() })
                            FgIconButton(FgIcons.Close, HELP_BACK, "Fechar", onDismiss, size = 34.dp, back = FgIconBack.SOLID, ignoresHelpMode = true)
                        }
                    }
                }
                if (scroll) {
                    Column(
                        Modifier
                            .weight(1f, fill = fullHeight)
                            .fillMaxWidth()
                            .fadingEdges(top = 8.dp)
                            .nestedScroll(pullDown)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = FgSpace.Page)
                            .padding(top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        content()
                        if (!turned) Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                } else {
                    content()
                    if (!turned) Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
                }
            }
        }
    }
}

private const val DISMISS_FRACTION = 0.22f
private const val DISMISS_VELOCITY = 1_600f

/** O cartão de ajuda: para que serve, quando usar e quando evitar. Sobe como qualquer folha e gira com a câmera. */
@Composable
fun HelpSheet(entry: HelpEntry?, onDismiss: () -> Unit) {
    // Guarda o último texto para a folha descer com ele, em vez de esvaziar no meio do caminho.
    val shown = remember { arrayOfNulls<HelpEntry>(1) }
    if (entry != null) shown[0] = entry
    FgSheet(entry != null, onDismiss, title = shown[0]?.nome) {
        val help = shown[0] ?: return@FgSheet
        Text(help.resumo, style = FgType.Body)
        HelpBlock("Para que serve", help.paraQueServe)
        HelpBlock("Quando usar", help.quandoUsar)
        HelpBlock("Quando evitar", help.quandoEvitar)
        FgButton("Entendi", HELP_BACK, onDismiss, Modifier.fillMaxWidth().padding(top = 4.dp), FgButtonStyle.PRIMARY)
    }
}

@Composable
private fun HelpBlock(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = FgType.Section.copy(color = FgColors.TextSecondary))
        Text(body, style = FgType.Body)
    }
}

/** Uma pergunta que precisa de resposta: o que vai acontecer, e as saídas. */
@Composable
fun FgAsk(
    visible: Boolean,
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    helpId: String,
    danger: Boolean = false,
    dismiss: String = "Cancelar",
) {
    // A pergunta respondida desce com o texto que tinha: o nome do que foi apagado já não existe, mas ainda está sendo lido.
    val asked = remember { arrayOf(title, body) }
    if (visible) {
        asked[0] = title
        asked[1] = body
    }
    FgSheet(visible, onDismiss, title = asked[0]) {
        Text(asked[1], style = FgType.Body.copy(color = FgColors.TextSecondary))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FgButton(dismiss, HELP_BACK, onDismiss, Modifier.weight(1f))
            FgButton(confirm, helpId, onConfirm, Modifier.weight(1f), if (danger) FgButtonStyle.DANGER else FgButtonStyle.PRIMARY)
        }
    }
}

/** Um ícone sobre um fundo claro, para abrir um cartão de aviso. */
@Composable
fun FgNoticeIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, warns: Boolean) {
    Icon(icon, null, tint = if (warns) FgColors.RecRed else FgColors.Amber, modifier = Modifier.size(20.dp))
}
