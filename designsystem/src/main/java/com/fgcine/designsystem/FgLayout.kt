package com.fgcine.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Some aos poucos nas bordas: um conteúdo que continua para fora não acaba num corte seco. Ele some de todo um pouco antes
 * da borda: uma letra pela metade, mesmo fraca, ainda parece um defeito.
 */
fun Modifier.fadingEdges(start: Dp = 0.dp, end: Dp = 0.dp, top: Dp = 0.dp, bottom: Dp = 0.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val width = size.width
        val height = size.height
        val appears = arrayOf(0f to Color.Transparent, EDGE_CLEAR to Color.Transparent, 1f to Color.Black)
        val vanishes = arrayOf(0f to Color.Black, 1f - EDGE_CLEAR to Color.Transparent, 1f to Color.Transparent)
        if (start > 0.dp) drawRect(Brush.horizontalGradient(*appears, startX = 0f, endX = start.toPx()), blendMode = BlendMode.DstIn)
        if (end > 0.dp) drawRect(Brush.horizontalGradient(*vanishes, startX = width - end.toPx(), endX = width), blendMode = BlendMode.DstIn)
        if (top > 0.dp) drawRect(Brush.verticalGradient(*appears, startY = 0f, endY = top.toPx()), blendMode = BlendMode.DstIn)
        if (bottom > 0.dp) drawRect(Brush.verticalGradient(*vanishes, startY = height - bottom.toPx(), endY = height), blendMode = BlendMode.DstIn)
    }

/** A parte da borda, em relação à faixa que some, onde já não se vê nada. */
private const val EDGE_CLEAR = 0.3f

/**
 * Para o que tem tamanho fixo (faixas, botões e selos da câmera): a letra grande do sistema vale até onde cabe. Nas páginas
 * e nas folhas, que rolam, ela vale inteira.
 */
@Composable
fun FixedChrome(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(CHROME_FONT_SCALE)), content = content)
}

private const val CHROME_FONT_SCALE = 1.1f

/** Um grupo de ajustes: o nome por fora e as linhas num cartão. */
@Composable
fun FgGroup(title: String?, modifier: Modifier = Modifier, note: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, style = FgType.Section.copy(color = FgColors.TextSecondary), modifier = Modifier.padding(start = 4.dp).semantics { heading() })
        FgCard(content = content)
        if (note != null) Text(note, style = FgType.Secondary.copy(color = FgColors.TextTertiary), modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
fun FgCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(FgShapes.Large).background(FgColors.Card).padding(horizontal = 16.dp, vertical = 8.dp),
        content = content,
    )
}

@Composable
fun FgDivider(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(FgColors.Hairline))

@Composable
fun FgSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = FgType.Section.copy(color = FgColors.TextSecondary), modifier = modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() })
}

/** Uma escolha com título em cima e o trilho embaixo, dentro de um cartão. */
@Composable
fun <T> FgChoiceRow(
    title: String,
    helpId: String,
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    enabled: Boolean = true,
    note: String? = null,
    mark: (T) -> String? = { null },
    dimmed: (T) -> Boolean = { false },
    onSelect: (T) -> Unit,
) {
    if (options.isEmpty()) return
    // Uma opção só não é escolha: vira uma linha que informa.
    if (options.size == 1 && mark(options[0]) == null) {
        FgInfoRow(title, label(options[0]), helpId)
        return
    }
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = FgType.Label, modifier = Modifier.fgControl(helpId, pressScale = 1f, enabled = false) { })
        FgSegmented(options, label, selected, helpId, onSelect, enabled = enabled, mark = mark, dimmed = dimmed)
        if (note != null) Text(note, style = FgType.Secondary)
    }
}

/** Uma informação, sem nada para mudar. */
@Composable
fun FgInfoRow(title: String, value: String, helpId: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).fgControl(helpId, pressScale = 1f, enabled = false) { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = FgType.Label, modifier = Modifier.weight(1f))
        Text(value, style = FgType.Label.copy(color = FgColors.TextSecondary))
    }
}

@Composable
fun FgToggleRow(title: String, helpId: String, checked: Boolean, subtitle: String? = null, enabled: Boolean = true, icon: ImageVector? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .semantics(mergeDescendants = true) { stateDescription = if (checked) "Ligado" else "Desligado" }
            .fgControl(helpId, pressScale = 0.985f, enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = FgColors.TextSecondary, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = FgType.Label)
            if (subtitle != null) Text(subtitle, style = FgType.Secondary)
        }
        FgSwitch(checked)
    }
}

/** Linha que leva a outro lugar. @param value o que está valendo agora, à direita. */
@Composable
fun FgListRow(
    title: String,
    helpId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    chevron: Boolean = true,
    tint: Color = FgColors.TextPrimary,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .semantics(mergeDescendants = true) { }
            .fgControl(helpId, pressScale = 0.985f, enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = if (tint == FgColors.TextPrimary) FgColors.TextSecondary else tint, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = FgType.Label.copy(color = tint))
            if (subtitle != null) Text(subtitle, style = FgType.Secondary)
        }
        if (value != null) Text(value, style = FgType.Label.copy(color = FgColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
        if (chevron) Icon(FgIcons.Chevron, null, tint = FgColors.TextTertiary, modifier = Modifier.size(18.dp))
    }
}

/**
 * Página inteira: barra com voltar e título, e o conteúdo que rola por baixo das barras do sistema e some aos poucos.
 * O ícone de voltar e o texto da página começam na mesma linha vertical.
 * @param onBack nulo esconde o botão: há um trabalho em andamento, e a saída dele está na página.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FgPage(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Dentro de um quadro girado, as barras do sistema e o furo da câmera estão em outros lados: valem margens fixas.
    val turned = LocalTurn.current != 0
    Column(
        modifier
            .fillMaxSize()
            .background(FgColors.Surface)
            .then(
                if (turned) {
                    Modifier.padding(horizontal = if (LocalTurn.current == 180) 0.dp else 48.dp, vertical = 8.dp)
                } else {
                    // A barra de status conta mesmo enquanto ainda está aparecendo: o título não desce depois de a página abrir.
                    Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility.union(WindowInsets.displayCutout).union(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))).imePadding()
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FgPageBar(title, onBack, action)
        val body = Modifier.fillMaxWidth().weight(1f)
        if (scroll) {
            Box(body.fadingEdges(top = 10.dp), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).widthIn(max = 640.dp).padding(horizontal = FgSpace.Page, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(FgSpace.Group),
                ) {
                    content()
                    if (!turned) Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        } else {
            Column(body, content = content)
        }
    }
}

@Composable
fun FgPageBar(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null, subtitle: String? = null) {
    Row(
        // O botão tem 12 dp de folga em volta do ícone: descontada, o ícone cai na margem da página.
        Modifier.fillMaxWidth().height(60.dp).padding(start = FgSpace.Page - 12.dp, end = FgSpace.Page - 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) FgIconButton(FgIcons.Back, HELP_BACK, "Voltar", onBack, ignoresHelpMode = true)
        Column(Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 12.dp, end = 4.dp)) {
            Text(title, style = FgType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = FgType.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action?.invoke()
    }
}

/** Uma tela sem nada ainda: o que é, e o que fazer. */
@Composable
fun FgEmpty(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = FgColors.TextTertiary, modifier = Modifier.size(40.dp))
        Text(title, style = FgType.Title, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(body, style = FgType.Body.copy(color = FgColors.TextSecondary), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) Box(Modifier.padding(top = 8.dp)) { action() }
    }
}

/** Um nome falado para o leitor de tela onde só há desenho. */
fun Modifier.named(description: String): Modifier = semantics { contentDescription = description }
