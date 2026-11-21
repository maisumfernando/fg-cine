package com.fgcine.designsystem

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.fgcine.core.help.HelpEntry
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Quem desenha um controle chama isto no toque longo para abrir o cartão de ajuda. */
val LocalHelpRequest = compositionLocalOf<(String) -> Unit> { {} }

/** Modo ajuda (seção 22.1): com ele ligado, tocar em um controle explica em vez de executar. */
val LocalHelpMode = compositionLocalOf { false }

/**
 * Comportamento de todo controle visível: toque executa, toque longo explica, e o controle encolhe um
 * pouco sob o dedo e volta com mola.
 * @param ignoresHelpMode só para o botão que liga e desliga o próprio modo ajuda.
 */
fun Modifier.fgControl(helpId: String, ignoresHelpMode: Boolean = false, pressScale: Float = FgMotion.PRESSED_SCALE, onClick: () -> Unit): Modifier = composed {
    val requestHelp = LocalHelpRequest.current
    val helpMode = LocalHelpMode.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    this
        .pressScale(interaction, pressScale)
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = {
                if (helpMode && !ignoresHelpMode) {
                    requestHelp(helpId)
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            },
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                requestHelp(helpId)
            },
        )
}

enum class FgButtonStyle { PRIMARY, SECONDARY, DANGER, QUIET }

@Composable
fun FgButton(
    text: String,
    helpId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: FgButtonStyle = FgButtonStyle.SECONDARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val background by animateColorAsState(
        when {
            !enabled -> FgColors.Card
            style == FgButtonStyle.PRIMARY -> FgColors.Amber
            style == FgButtonStyle.DANGER -> Color(0x33FF3B30)
            style == FgButtonStyle.QUIET -> Color.Transparent
            else -> FgColors.CardHigh
        },
        label = "fundo do botão",
    )
    val foreground = when {
        !enabled -> FgColors.TextTertiary
        style == FgButtonStyle.PRIMARY -> FgColors.Black
        style == FgButtonStyle.DANGER -> FgColors.RecRed
        else -> FgColors.TextPrimary
    }
    Row(
        modifier = modifier
            .clip(FgShapes.Medium)
            .background(background)
            .fgControl(helpId) { if (enabled) onClick() }
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = foreground, modifier = Modifier.size(20.dp))
        // Uma linha só: palavra cortada no meio ("Compartilha / r") fica pior que reticências.
        Text(text, color = foreground, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Mantido para as telas antigas: agora é um botão de cantos contínuos, não uma pílula. */
@Composable
fun FgPillButton(text: String, helpId: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) =
    FgButton(text, helpId, onClick, modifier, if (primary) FgButtonStyle.PRIMARY else FgButtonStyle.SECONDARY, enabled = enabled)

/** Botão redondo de vidro com ícone, para a câmera. */
@Composable
fun FgIconButton(
    icon: ImageVector,
    helpId: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 42.dp,
    ignoresHelpMode: Boolean = false,
) {
    val background by animateColorAsState(if (active) FgColors.Amber else FgColors.Glass, FgMotion.fade(), label = "fundo")
    val tint by animateColorAsState(if (active) FgColors.Black else FgColors.TextPrimary, FgMotion.fade(), label = "ícone")
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = description }
            .clip(CircleShape)
            .background(background)
            .fgControl(helpId, ignoresHelpMode, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.52f))
    }
}

/**
 * Escolha entre poucas opções, num trilho com um indicador que desliza até a escolhida. Com muitas
 * opções, vira uma fileira de botões de cantos contínuos.
 */
@Composable
fun <T> FgSegmented(
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    helpId: String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return
    val index = options.indexOfFirst(selected).coerceAtLeast(0)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(FgShapes.Medium)
            .background(FgColors.Card)
            .padding(4.dp),
    ) {
        val segment = maxWidth / options.size
        val offset by animateDpAsState(segment * index, FgMotion.slide(), label = "indicador")
        Box(
            Modifier
                .offset(x = offset)
                .width(segment)
                .height(40.dp)
                .clip(FgShapes.Small)
                .background(FgColors.Amber),
        )
        Row(Modifier.fillMaxWidth().height(40.dp)) {
            options.forEachIndexed { i, option ->
                val active = i == index
                val color by animateColorAsState(if (active) FgColors.Black else FgColors.TextPrimary, FgMotion.fade(), label = "texto")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics { contentDescription = label(option) }
                        .fgControl(helpId, pressScale = if (enabled) 0.95f else 1f) { if (enabled) onSelect(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label(option), color = color, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Uma escolha com título, como nos ajustes. O que o aparelho não faz nem aparece na lista. */
@Composable
fun <T> FgChoiceRow(
    title: String,
    helpId: String,
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    if (options.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = FgType.Secondary, modifier = Modifier.fgControl(helpId, pressScale = 1f) { })
        FgSegmented(options, label, selected, helpId, onSelect, enabled = enabled)
    }
}

/** Quanto some um controle que não pode ser usado agora (por exemplo, durante a gravação). */
private const val DISABLED_ALPHA = 0.38f

/** Chave liga e desliga, com cantos contínuos e um botão que corre com mola. */
@Composable
fun FgSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val track by animateColorAsState(if (checked) FgColors.Amber else FgColors.CardHigh, FgMotion.fade(), label = "trilho")
    val thumbOffset by animateDpAsState(if (checked) 22.dp else 2.dp, FgMotion.snappy(), label = "botão")
    Box(
        modifier
            .width(50.dp)
            .height(30.dp)
            .clip(SquircleShape(11.dp))
            .background(track),
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset, y = 2.dp)
                .size(26.dp)
                .clip(SquircleShape(9.dp))
                .background(Color.White),
        )
    }
}

@Composable
fun FgToggleRow(title: String, helpId: String, checked: Boolean, subtitle: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .semantics { contentDescription = title }
            .fgControl(helpId, pressScale = if (enabled) 0.98f else 1f) { if (enabled) onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = FgType.Label)
            if (subtitle != null) Text(subtitle, style = FgType.Secondary)
        }
        FgSwitch(checked)
    }
}

/** Cartão de cantos contínuos, a superfície dos ajustes. */
@Composable
fun FgCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(FgShapes.Large)
            .background(FgColors.Card)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
fun FgSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = FgType.Caption, modifier = modifier.padding(start = 6.dp, top = 8.dp))
}

/** Linha de lista com ícone, título, valor e seta, como num menu de sistema. */
@Composable
fun FgListRow(
    title: String,
    helpId: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    subtitle: String? = null,
    value: String? = null,
    tint: Color = FgColors.Amber,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .semantics { contentDescription = title }
            .fgControl(helpId, pressScale = 0.98f, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Box(Modifier.size(34.dp).clip(FgShapes.Small).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = FgType.Label)
            if (subtitle != null) Text(subtitle, style = FgType.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (value != null) Text(value, style = FgType.Secondary)
        Icon(FgIcons.Chevron, null, tint = FgColors.TextTertiary, modifier = Modifier.size(18.dp))
    }
}

/**
 * Controle deslizante com trilho preenchido e botão de cantos contínuos.
 * @param steps quantos valores intermediários; zero é contínuo.
 */
@Composable
fun FgSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    helpId: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
) {
    val requestHelp = LocalHelpRequest.current
    val helpMode = LocalHelpMode.current
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(range, steps, helpMode) {
                fun valueAt(x: Float): Float {
                    val fraction = (x / size.width).coerceIn(0f, 1f)
                    val raw = range.start + fraction * (range.endInclusive - range.start)
                    if (steps <= 0) return raw
                    val step = (range.endInclusive - range.start) / (steps + 1)
                    return (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range)
                }
                detectTapGestures(onLongPress = { requestHelp(helpId) }) { if (helpMode) requestHelp(helpId) else onChange(valueAt(it.x)) }
            }
            .pointerInput(range, steps, helpMode) {
                if (!helpMode) {
                    detectHorizontalDragGestures { change, _ ->
                        val fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        val raw = range.start + fraction * (range.endInclusive - range.start)
                        val stepped = if (steps <= 0) raw else {
                            val step = (range.endInclusive - range.start) / (steps + 1)
                            (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range)
                        }
                        onChange(stepped)
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
        val animated by animateFloatAsState(fraction, FgMotion.snappy(), label = "posição")
        Box(Modifier.fillMaxWidth().height(6.dp).clip(SquircleShape(3.dp)).background(FgColors.CardHigh))
        Box(Modifier.fillMaxWidth(animated).height(6.dp).clip(SquircleShape(3.dp)).background(FgColors.Amber))
        Box(
            Modifier
                .offset(x = (maxWidth - 24.dp) * animated)
                .size(24.dp)
                .clip(SquircleShape(8.dp))
                .background(Color.White),
        )
    }
}

/**
 * Folha que sobe de baixo com mola, sobre um fundo que escurece. Tocar fora fecha.
 * @param fullHeight ocupa a tela toda, como uma página de ajustes.
 */
@Composable
fun FgSheet(visible: Boolean, onDismiss: () -> Unit, fullHeight: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(FgMotion.fade()), exit = fadeOut(FgMotion.fade())) {
        Box(Modifier.fillMaxSize().background(FgColors.Scrim).pointerInput(Unit) { detectTapGestures { onDismiss() } })
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically(FgMotion.sheetOffset) { it } + fadeIn(FgMotion.fade()),
        exit = slideOutVertically(FgMotion.sheetOffset) { it } + fadeOut(FgMotion.fade()),
    ) {
        // A folha nunca passa da barra de status; dentro dela, só a barra de navegação de baixo ocupa espaço.
        // Girada com o celular deitado, as barras do sistema ficam em outros lados: usa margens próprias.
        val turned = LocalTurn.current != 0
        // Arrastar para baixo fecha, como toda folha: pela alça ou pelo conteúdo quando ele já está no topo.
        val scope = rememberCoroutineScope()
        val dismiss by rememberUpdatedState(onDismiss)
        var dragPx by remember { mutableFloatStateOf(0f) }
        var sheetHeight by remember { mutableIntStateOf(0) }
        fun settle(velocity: Float) {
            if (dragPx > sheetHeight * SHEET_DISMISS_FRACTION || velocity > SHEET_DISMISS_VELOCITY) {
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
        Box(Modifier.fillMaxSize().then(if (turned) Modifier.padding(top = 20.dp) else Modifier.statusBarsPadding()), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .then(if (fullHeight) Modifier.fillMaxHeight(0.96f) else Modifier.heightIn(max = 760.dp))
                    .offset { IntOffset(0, dragPx.roundToInt()) }
                    .onSizeChanged { sheetHeight = it.height }
                    .clip(SquircleShape(32.dp))
                    .background(FgColors.Surface)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .nestedScroll(pullDown)
                    .then(
                        if (turned) Modifier.padding(bottom = 12.dp, start = 8.dp, end = 8.dp)
                        else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
                    ),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .draggable(
                            rememberDraggableState { delta -> dragPx = (dragPx + delta).coerceAtLeast(0f) },
                            Orientation.Vertical,
                            onDragStopped = { velocity -> settle(velocity) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.width(38.dp).height(5.dp).clip(SquircleShape(3.dp)).background(FgColors.CardHigh))
                }
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
        }
    }
}

private const val SHEET_DISMISS_FRACTION = 0.22f
private const val SHEET_DISMISS_VELOCITY = 1_600f

/**
 * Margens das barras do sistema e do recorte da tela, sem o teclado: a câmera não pode encolher nem
 * mudar de lugar quando o teclado abre numa folha por cima dela.
 */
fun Modifier.systemBarsAndCutoutPadding(): Modifier = composed { windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)) }

/** Página inteira com barra de título e botão de voltar. */
@Composable
fun FgPage(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().background(FgColors.Surface).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FgIconButton(FgIcons.Back, HELP_BACK, "Voltar", onBack, active = false, size = 40.dp)
            Text(title, style = FgType.Title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            action?.invoke()
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** Selo de estado: ok, aviso, falha. */
@Composable
fun FgBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        color = color,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        modifier = modifier.clip(FgShapes.Small).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Cartão de ajuda da seção 22: para que serve, quando usar e quando evitar. */
@Composable
/** @param turn giro da interface (a câmera fica em retrato com o celular deitado: a ajuda gira junto). */
fun HelpCard(entry: HelpEntry, turn: Int = 0, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        AnimatedVisibility(visible = true, modifier = Modifier.quarterTurn(turn), enter = scaleIn(initialScale = 0.9f, animationSpec = FgMotion.snappy()) + fadeIn(FgMotion.fade())) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(FgShapes.Sheet)
                    .background(FgColors.Card)
                    .border(1.dp, FgColors.Hairline, FgShapes.Sheet)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(32.dp).clip(FgShapes.Small).background(FgColors.AmberSoft), contentAlignment = Alignment.Center) {
                        Icon(FgIcons.Help, null, tint = FgColors.Amber, modifier = Modifier.size(20.dp))
                    }
                    Text(entry.nome, style = FgType.Title)
                }
                Text(entry.resumo, style = FgType.Body)
                HelpBlock("Para que serve", entry.paraQueServe)
                HelpBlock("Quando usar", entry.quandoUsar)
                HelpBlock("Quando evitar", entry.quandoEvitar)
                FgButton("Entendi", HELP_BACK, onDismiss, Modifier.fillMaxWidth(), FgButtonStyle.PRIMARY)
            }
        }
    }
}

@Composable
private fun HelpBlock(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = FgColors.Amber, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(body, style = FgType.Body)
    }
}

/** Vibrações distintas de início e fim de gravação (seção 7.2): dá para saber sem olhar a tela. */
class FgHaptics(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    fun recordStart() = play(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))

    fun recordStop() = play(VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 40), -1))

    fun tick() = play(VibrationEffect.createOneShot(12, 80))

    private fun play(effect: VibrationEffect) {
        runCatching { vibrator?.vibrate(effect) }
    }
}

@Composable
fun rememberFgHaptics(): FgHaptics {
    val context = LocalContext.current
    return remember { FgHaptics(context) }
}

/** Ajuda dos botões genéricos (voltar, entendi). */
const val HELP_BACK = com.fgcine.core.help.HelpIds.GENERAL_BACK
