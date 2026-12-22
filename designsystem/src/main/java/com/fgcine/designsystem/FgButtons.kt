package com.fgcine.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Quanto some um controle que não pode ser usado agora. */
internal const val DISABLED_ALPHA = 0.4f

enum class FgButtonStyle {
    /** A ação principal da tela: uma só por vez. */
    PRIMARY,
    SECONDARY,
    DANGER,

    /** Uma saída discreta: só o texto. */
    QUIET,
}

@Composable
fun FgButton(
    text: String,
    helpId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: FgButtonStyle = FgButtonStyle.SECONDARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val background = when (style) {
        FgButtonStyle.PRIMARY -> FgColors.Amber
        FgButtonStyle.SECONDARY, FgButtonStyle.DANGER -> FgColors.CardHigh
        FgButtonStyle.QUIET -> Color.Transparent
    }
    val foreground = when (style) {
        FgButtonStyle.PRIMARY -> FgColors.Black
        FgButtonStyle.SECONDARY -> FgColors.TextPrimary
        FgButtonStyle.DANGER -> FgColors.RecRed
        FgButtonStyle.QUIET -> FgColors.Amber
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .fgControl(helpId, enabled = enabled, onClick = onClick)
            .clip(FgShapes.Medium)
            .background(background)
            .heightIn(min = if (compact) 40.dp else FgSpace.Touch)
            .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = foreground, modifier = Modifier.size(20.dp))
        Text(text, style = FgType.Label.copy(color = foreground, fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** O fundo de um botão de ícone. */
enum class FgIconBack { NONE, GLASS, SOLID }

/**
 * Botão redondo só com o ícone. O alvo do toque tem sempre 48 dp, mesmo quando o desenho é menor. Ligado, o ícone fica
 * âmbar; o fundo não muda.
 */
@Composable
fun FgIconButton(
    icon: ImageVector,
    helpId: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 40.dp,
    back: FgIconBack = FgIconBack.NONE,
    rotation: Float = 0f,
    tint: Color = FgColors.TextPrimary,
    enabled: Boolean = true,
    ignoresHelpMode: Boolean = false,
) {
    val color by animateColorAsState(if (active) FgColors.Amber else tint, FgMotion.fade(), label = "ícone")
    Box(
        modifier
            .size(maxOf(size, FgSpace.Touch))
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .semantics {
                contentDescription = description
                if (active) stateDescription = "Ligado"
            }
            .fgControl(helpId, ignoresHelpMode, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (back != FgIconBack.NONE) {
            Box(Modifier.size(size).clip(CircleShape).background(if (back == FgIconBack.GLASS) FgColors.Glass else FgColors.CardHigh))
        }
        Icon(icon, null, tint = color, modifier = Modifier.size(24.dp).turned(rotation))
    }
}

/**
 * Escolha entre poucas opções curtas, num trilho com um indicador que desliza até a escolhida. As partes são iguais; se
 * um nome não cabe assim, cada parte ganha a largura do seu nome.
 * @param mark um sinal pequeno depois do nome (por exemplo, "testar"); nulo não tem.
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
    onImage: Boolean = false,
    mark: (T) -> String? = { null },
    dimmed: (T) -> Boolean = { false },
) {
    if (options.isEmpty()) return
    val index = options.indexOfFirst(selected)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val names = options.map(label)
    val marks = options.map(mark)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(FgShapes.Medium)
            .background(if (onImage) FgColors.Glass else FgColors.Black.copy(alpha = 0.55f))
            .padding(3.dp),
    ) {
        val room = maxWidth.value
        val parts = remember(names, marks, room, density) {
            val bold = FgType.Label.copy(fontWeight = FontWeight.SemiBold)
            fun width(text: String, style: TextStyle) = with(density) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp().value }
            Segments.split(names.indices.map { i -> maxOf(width(names[i], bold), marks[i]?.let { width(it, FgType.Tiny) } ?: 0f) + SEGMENT_PADDING.value * 2 }, room)
        }
        val offset by animateDpAsState(parts.widths.take(index.coerceAtLeast(0)).sum().dp, FgMotion.slide(), label = "indicador")
        val width by animateDpAsState(parts.widths[index.coerceAtLeast(0)].dp, FgMotion.slide(), label = "largura do indicador")
        if (index >= 0) Box(Modifier.offset(x = offset).width(width).height(SEGMENT_HEIGHT).clip(FgShapes.Small).background(FgColors.Raised))
        Row(Modifier.fillMaxWidth().height(SEGMENT_HEIGHT)) {
            options.forEachIndexed { i, option ->
                val active = i == index
                val color by animateColorAsState(if (active) FgColors.Amber else if (dimmed(option)) FgColors.TextTertiary else FgColors.TextPrimary, FgMotion.fade(), label = "texto")
                Column(
                    Modifier
                        .width(parts.widths[i].dp)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) { this.selected = active }
                        .fgControl(helpId, pressScale = 0.97f, enabled = enabled, role = Role.RadioButton) { onSelect(option) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val size = FgType.Label.fontSize * parts.textScale
                    Text(names[i], style = FgType.Label.copy(color = color, fontSize = size, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    marks[i]?.let { Text(it, style = FgType.Tiny.copy(color = if (active) FgColors.Amber else FgColors.TextTertiary), maxLines = 1) }
                }
            }
        }
    }
}

private val SEGMENT_HEIGHT = 42.dp

/** A folga de cada lado do nome, dentro da parte dele. */
private val SEGMENT_PADDING = 7.dp

/** Como dividir o trilho de uma escolha entre as partes. */
object Segments {
    /** @param textScale quanto encolher a letra quando nem assim tudo cabe. */
    class Parts(val widths: List<Float>, val textScale: Float)

    /**
     * @param wanted a largura que cada parte precisa para mostrar o nome inteiro.
     * @param room a largura do trilho.
     */
    fun split(wanted: List<Float>, room: Float): Parts {
        val equal = room / wanted.size.coerceAtLeast(1)
        if (wanted.all { it <= equal }) return Parts(wanted.map { equal }, 1f)
        val total = wanted.sum()
        // Cabe se cada um ficar com o que precisa: a sobra se divide por igual.
        if (total <= room) return Parts(wanted.map { it + (room - total) / wanted.size }, 1f)
        return Parts(wanted.map { it * room / total }, (room / total).coerceAtLeast(MIN_TEXT_SCALE))
    }

    private const val MIN_TEXT_SCALE = 0.8f
}

/** Chave liga e desliga. Desligada, o trilho continua visível sobre o cartão. */
@Composable
fun FgSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val track by animateColorAsState(if (checked) FgColors.Amber else FgColors.Raised, FgMotion.fade(), label = "trilho")
    val thumb by animateColorAsState(if (checked) Color.White else FgColors.TextSecondary, FgMotion.fade(), label = "botão")
    val position by animateDpAsState(if (checked) 21.dp else 3.dp, FgMotion.snappy(), label = "posição")
    Box(modifier.width(46.dp).height(28.dp).clip(CircleShape).background(track)) {
        Box(Modifier.offset(x = position, y = 3.dp).size(22.dp).clip(CircleShape).background(thumb))
    }
}

/**
 * Controle deslizante. O trilho se enche a partir do [origin]: do começo, num volume; do zero, num ajuste que vai para
 * os dois lados.
 * @param steps quantos valores intermediários; zero é contínuo.
 * @param description como o valor é lido em voz alta.
 */
@Composable
fun FgSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    helpId: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    origin: Float = range.start,
    enabled: Boolean = true,
    description: String = "",
) {
    val requestHelp = LocalHelpRequest.current
    val helpMode = LocalHelpMode.current
    val change by rememberUpdatedState(onChange)
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    fun fraction(v: Float) = ((v - range.start) / span).coerceIn(0f, 1f)
    val shown by animateFloatAsState(fraction(value), FgMotion.snappy(), label = "posição")
    Box(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range, steps)
            }
            .pointerInput(range, steps, helpMode, enabled) {
                val edge = THUMB.toPx() / 2
                // O dedo e o botão andam juntos: a conta desconta a metade do botão que sobra em cada ponta.
                fun at(x: Float): Float {
                    val raw = range.start + ((x - edge) / (size.width - edge * 2)).coerceIn(0f, 1f) * span
                    if (steps <= 0) return raw
                    val step = span / (steps + 1)
                    return (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range)
                }
                detectTapGestures(onLongPress = { requestHelp(helpId) }) { if (helpMode) requestHelp(helpId) else if (enabled) change(at(it.x)) }
            }
            .pointerInput(range, steps, helpMode, enabled) {
                if (helpMode || !enabled) return@pointerInput
                val edge = THUMB.toPx() / 2
                detectHorizontalDragGestures { pointer, _ ->
                    pointer.consume()
                    val raw = range.start + ((pointer.position.x - edge) / (size.width - edge * 2)).coerceIn(0f, 1f) * span
                    val step = span / (steps + 1)
                    change(if (steps <= 0) raw else (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val edge = THUMB.toPx() / 2
            val line = 4.dp.toPx()
            val usable = size.width - edge * 2
            val y = center.y
            // O trilho vai de borda a borda, alinhado com os textos em volta; só o botão para antes, para não sair dele.
            val from = if (origin > range.start) edge + usable * fraction(origin) else 0f
            val to = edge + usable * shown
            drawRoundRect(FgColors.Raised, Offset(0f, y - line / 2), Size(size.width, line), CornerRadius(line / 2))
            drawRoundRect(FgColors.Amber, Offset(minOf(from, to), y - line / 2), Size(kotlin.math.abs(to - from), line), CornerRadius(line / 2))
            if (origin > range.start) drawRoundRect(FgColors.TextTertiary, Offset(from - 1.dp.toPx(), y - 6.dp.toPx()), Size(2.dp.toPx(), 12.dp.toPx()), CornerRadius(1.dp.toPx()))
            drawCircle(Color.White, edge, Offset(to, y))
        }
    }
}

private val THUMB = 22.dp

/** Selo de estado: ok, aviso, falha. */
@Composable
fun FgBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        style = FgType.Caption.copy(color = color, fontWeight = FontWeight.SemiBold),
        maxLines = 1,
        modifier = modifier.clip(FgShapes.Small).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** Uma escolha solta (filtro, sugestão, atalho). Escolhida, o contorno e o texto ficam âmbar. */
@Composable
fun FgChip(text: String, helpId: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, count: Int? = null) {
    val color by animateColorAsState(if (selected) FgColors.Amber else FgColors.TextPrimary, FgMotion.fade(), label = "texto")
    Box(modifier.heightIn(min = FgSpace.Touch), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .semantics(mergeDescendants = true) { this.selected = selected }
                .fgControl(helpId, pressScale = 0.96f, onClick = onClick)
                .clip(CircleShape)
                .background(if (selected) FgColors.AmberSoft else FgColors.CardHigh)
                .border(1.dp, if (selected) FgColors.Amber.copy(alpha = 0.7f) else Color.Transparent, CircleShape)
                .height(36.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (icon != null) Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
            Text(text, style = FgType.Secondary.copy(color = color, fontWeight = FontWeight.Medium), maxLines = 1)
            if (count != null) Text("$count", style = FgType.Caption.copy(color = if (selected) FgColors.Amber.copy(alpha = 0.8f) else FgColors.TextTertiary), modifier = Modifier.clearAndSetSemantics { })
        }
    }
}
