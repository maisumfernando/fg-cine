package com.fgcine.feature.teleprompter.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgButton
import com.fgcine.designsystem.FgButtonStyle
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgFonts
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgMotion
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.FixedChrome
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.LocalTurn
import com.fgcine.designsystem.fadingEdges
import com.fgcine.designsystem.fgControl
import com.fgcine.designsystem.rememberBlink
import com.fgcine.feature.teleprompter.PrompterPlace
import com.fgcine.feature.teleprompter.PrompterPrefs
import com.fgcine.feature.teleprompter.PrompterUiState
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.VoiceState
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.PrompterStatus
import com.fgcine.feature.teleprompter.engine.Script
import com.fgcine.feature.teleprompter.engine.ScrollMode
import com.fgcine.feature.teleprompter.engine.TokenKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

private const val SETTLED_PX = 0.5f
private const val FOLLOW_MS = 90f
private const val JUMP_MS = 180f

/** Quanto da imagem o texto ocupa: da altura, com o celular em pé; da largura, deitado. */
private const val TALL_SHARE = 0.54f
private const val WIDE_SHARE = 0.7f

/** À esquerda ou à direita, com o celular em pé, o texto fica mais estreito: senão os lados seriam iguais. */
private const val SIDE_WIDTH = 0.75f

/** Com o celular deitado e o texto na lente, a altura da linha de leitura: um pouco acima do meio, onde está a câmera. */
private const val SIDEWAYS_LINE = 0.46f

/**
 * O teleprompter sobre a imagem. O texto encosta na câmera frontal, para o olhar não fugir da lente: a primeira coisa
 * abaixo dela é a linha que está sendo lida. Os botões ficam embaixo do texto, longe do olhar. A palavra a ler fica
 * marcada, o que já foi lido apaga e o texto corre com mola. Tocar numa palavra pula para ela; arrastar rola à mão.
 *
 * Quem desenha a imagem já gira este quadro com o celular: aqui ele está sempre em pé para quem lê.
 * @param lens quanto da imagem está atrás da faixa de cima, no lado da câmera frontal.
 * @param controls quanto dela os controles da câmera cobrem, no lado oposto.
 */
@Composable
fun BoxScope.PrompterOverlay(viewModel: TeleprompterViewModel, lens: Dp, controls: Dp, onOpenScripts: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        viewModel.setOverlayActive(true)
        onDispose { viewModel.setOverlayActive(false) }
    }
    val turn = LocalTurn.current
    val sideways = turn == 90 || turn == -90
    val lensAtStart = turn == 90
    val prefs = state.prefs
    val region = if (sideways) {
        val side = when (prefs.place) {
            PrompterPlace.LENTE -> if (lensAtStart) Alignment.CenterStart else Alignment.CenterEnd
            PrompterPlace.CENTRO -> Alignment.Center
            PrompterPlace.ESQUERDA -> Alignment.CenterStart
            PrompterPlace.DIREITA -> Alignment.CenterEnd
        }
        Modifier.align(side).padding(start = (if (lensAtStart) lens else controls) + 6.dp, end = (if (lensAtStart) controls else lens) + 6.dp, top = 8.dp, bottom = 8.dp).fillMaxWidth(WIDE_SHARE).fillMaxHeight()
    } else {
        Modifier.align(if (prefs.place == PrompterPlace.CENTRO) Alignment.Center else Alignment.TopCenter).padding(top = lens + 4.dp, bottom = controls + 4.dp, start = 8.dp, end = 8.dp).fillMaxWidth().fillMaxHeight(TALL_SHARE)
    }
    // O texto e os botões encostam no mesmo lado.
    val lean = when (prefs.place) {
        PrompterPlace.ESQUERDA -> Alignment.Start
        PrompterPlace.DIREITA -> Alignment.End
        PrompterPlace.CENTRO -> Alignment.CenterHorizontally
        PrompterPlace.LENTE -> if (!sideways) Alignment.CenterHorizontally else if (lensAtStart) Alignment.Start else Alignment.End
    }
    // Deitado, a câmera frontal fica no meio da altura: a linha que se lê desce até perto dela.
    val lineAt = if (sideways && prefs.place == PrompterPlace.LENTE) SIDEWAYS_LINE + prefs.lineAt * 0.3f else prefs.lineAt
    Column(region, verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = lean) {
        val across = if (!sideways && lean != Alignment.CenterHorizontally) prefs.widthFraction * SIDE_WIDTH else prefs.widthFraction
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(across)
                .clip(FgShapes.Large)
                .background(Color.Black.copy(alpha = prefs.bandOpacity)),
        ) {
            val script = state.script
            if (script == null) {
                EmptyScript(onOpenScripts, Modifier.align(Alignment.Center))
            } else {
                // Na contagem, o texto recua: o número não disputa espaço com as linhas que estão atrás dele.
                val presence by animateFloatAsState(if (state.countdown > 0) 0.22f else 1f, FgMotion.fade(), label = "presença do texto")
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = presence
                            scaleX = if (prefs.mirrorHorizontal) -1f else 1f
                            scaleY = if (prefs.mirrorVertical) -1f else 1f
                        },
                ) {
                    // O texto que continua some aos poucos nas bordas: nenhuma linha fica cortada ao meio.
                    val fade = if (lineAt > 0.12f) 34.dp else 12.dp
                    ScrollingScript(script, state, viewModel.position, lineAt, fade, onJump = viewModel::jumpTo, Modifier.fillMaxSize().fadingEdges(top = fade, bottom = 56.dp))
                }
            }
            // A contagem fica no meio do texto, perto da lente: o olhar já começa no lugar certo.
            PrompterCountdown(state.countdown, Modifier.align(Alignment.Center))
        }
        PrompterNotice(state.message, viewModel::dismissMessage, Modifier.fillMaxWidth(across))
        if (state.script != null) FixedChrome { ControlBar(state, viewModel, Modifier.atLeast(across)) }
    }
}

@Composable
private fun EmptyScript(onOpenScripts: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Nenhum roteiro escolhido", style = FgType.Title, textAlign = TextAlign.Center)
        Text("Escreva, cole ou importe um texto para ler olhando para a câmera.", style = FgType.Body.copy(color = FgColors.TextSecondary), textAlign = TextAlign.Center)
        FgButton("Abrir roteiros", HelpIds.OPEN_SCRIPTS, onOpenScripts, style = FgButtonStyle.PRIMARY)
    }
}

/** O texto montado uma vez por roteiro: onde cada pedaço começa e termina na string. */
private class BuiltScript(val text: AnnotatedString, val tokenStart: IntArray, val tokenEnd: IntArray)

private val YELLOW = Color(0xFFFFE14D)

private fun buildScript(script: Script, prefs: PrompterPrefs): BuiltScript {
    val base = if (prefs.yellowText) YELLOW else Color.White
    val builder = AnnotatedString.Builder()
    val starts = IntArray(script.tokens.size)
    val ends = IntArray(script.tokens.size)
    script.tokens.forEachIndexed { i, token ->
        // Um comentário não é para ler em voz alta: em linha própria, o olho passa por ele sem tropeçar.
        val apart = token.kind == TokenKind.COMMENT || i > 0 && script.tokens[i - 1].kind == TokenKind.COMMENT
        if (i > 0) builder.append(if (token.startsParagraph || token.kind == TokenKind.HEADING) "\n\n" else if (apart) "\n" else " ")
        starts[i] = builder.length
        when (token.kind) {
            TokenKind.WORD -> builder.withStyle(
                SpanStyle(color = if (token.emphasis) FgColors.Amber else base, fontWeight = if (token.emphasis) FontWeight.Bold else FontWeight.Medium),
            ) { append(token.text) }
            // A etiqueta não quebra em duas linhas: os espaços dela são dos que não se separam. O fundo é desenhado à parte.
            TokenKind.MARK -> builder.withStyle(
                SpanStyle(color = Color.White.copy(alpha = 0.78f), fontSize = MARK_SIZE.em, fontWeight = FontWeight.SemiBold),
            ) { append(" ${token.mark?.label ?: token.text} ".replace(' ', '\u00A0')) }
            TokenKind.COMMENT -> builder.withStyle(
                SpanStyle(color = FgColors.TextTertiary, fontStyle = FontStyle.Italic, fontSize = 0.58.em),
            ) { append(token.text) }
            TokenKind.HEADING -> builder.withStyle(
                SpanStyle(color = FgColors.Amber, fontSize = 0.66.em, fontWeight = FontWeight.SemiBold),
            ) { append(token.text) }
        }
        ends[i] = builder.length
    }
    return BuiltScript(builder.toAnnotatedString(), starts, ends)
}

/** O tamanho das etiquetas (pausa, respira) em relação ao texto. */
private const val MARK_SIZE = 0.58f

/** O fundo de cada etiqueta, centrado nas letras dela e não na altura da linha. */
private fun markPlates(script: Script, built: BuiltScript, layout: TextLayoutResult, textPx: Float): List<Rect> = script.tokens.indices.mapNotNull { i ->
    if (script.tokens[i].kind != TokenKind.MARK) return@mapNotNull null
    val line = layout.getLineForOffset(built.tokenStart[i])
    val size = textPx * MARK_SIZE
    // O meio das letras minúsculas fica a pouco mais de um quarto do tamanho da letra acima da linha de base.
    val middle = layout.getLineBaseline(line) - size * 0.27f
    val left = layout.getHorizontalPosition(built.tokenStart[i], usePrimaryDirection = true)
    val right = layout.getHorizontalPosition(built.tokenEnd[i], usePrimaryDirection = true)
    // No fim da linha, a posição seguinte já é a da linha de baixo: aí vale a borda do último caractere.
    val end = if (right > left) right else layout.getBoundingBox((built.tokenEnd[i] - 1).coerceAtLeast(0)).right
    Rect(left, middle - size * 0.74f, end, middle + size * 0.74f)
}

/** Para cada linha do texto, a primeira palavra falada e quantas há nela: a rolagem anda dentro da linha. */
private class LineIndex(val wordLine: IntArray, val lineFirst: IntArray, val lineCount: IntArray)

private fun indexLines(script: Script, built: BuiltScript, layout: TextLayoutResult): LineIndex {
    val wordLine = IntArray(script.size) { w -> layout.getLineForOffset(built.tokenStart[script.words[w].token]) }
    val first = IntArray(layout.lineCount) { -1 }
    val count = IntArray(layout.lineCount)
    wordLine.forEachIndexed { w, line ->
        if (first[line] < 0) first[line] = w
        count[line]++
    }
    return LineIndex(wordLine, first, count)
}

/**
 * Onde, em pixels do texto, está a leitura.
 * @param rolling na velocidade escolhida, anda suave pela linha conforme o tempo passa. Seguindo a voz ou à mão, a linha
 *   fica parada enquanto é lida, e o texto sobe quando a leitura passa para a de baixo: ler um texto parado é mais fácil,
 *   e o olhar não se mexe.
 */
private fun readingY(position: Float, script: Script, layout: TextLayoutResult, lines: LineIndex, rolling: Boolean): Float {
    if (script.size == 0) return 0f
    if (position >= script.size) return layout.size.height.toFloat()
    val word = floor(position).toInt().coerceIn(0, script.size - 1)
    val fraction = (position - word).coerceIn(0f, 1f)
    val line = lines.wordLine[word]
    val top = layout.getLineTop(line)
    if (!rolling) return top
    val height = layout.getLineBottom(line) - top
    val inLine = ((word - lines.lineFirst[line]) + fraction) / lines.lineCount[line].coerceAtLeast(1)
    return top + inLine * height
}

/** A palavra (falada) do roteiro mais perto de um ponto do texto. */
private fun wordAt(offset: Int, script: Script, built: BuiltScript): Int {
    var token = built.tokenStart.indexOfLast { it <= offset }.coerceAtLeast(0)
    while (token < script.tokens.size && script.tokens[token].kind != TokenKind.WORD) token++
    return if (token >= script.tokens.size) script.size else script.tokens[token].firstWord.coerceIn(0, script.size)
}

@Composable
private fun ScrollingScript(script: Script, state: PrompterUiState, position: StateFlow<Float>, lineAt: Float, fade: Dp, onJump: (Int) -> Unit, modifier: Modifier) {
    val prefs = state.prefs
    val built = remember(script, prefs.yellowText) { buildScript(script, prefs) }
    var layout by remember(built) { mutableStateOf<TextLayoutResult?>(null) }
    val lines = remember(layout) { layout?.let { indexLines(script, built, it) } }
    var scrollY by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val helpMode = LocalHelpMode.current
    val requestHelp = LocalHelpRequest.current
    val currentJump by rememberUpdatedState(onJump)
    val density = LocalDensity.current

    BoxWithConstraints(modifier.clipToBounds()) {
        val viewport = constraints.maxHeight.toFloat()
        val rolling = prefs.mode == ScrollMode.VELOCIDADE
        val linePx = with(density) { (prefs.textSize * prefs.lineSpacing).sp.toPx() }
        // A linha que está sendo lida aparece inteira do começo ao fim: rolando, ela sobe uma altura de linha até a
        // última palavra, e esse espaço precisa existir acima da marca.
        val readingLine = maxOf(viewport * lineAt, with(density) { fade.toPx() } + if (rolling) linePx else 0f)
        val textLayout = layout
        // A posição chega por um canal próprio e só move a rolagem: a tela não é refeita a cada quadro.
        // A rolagem persegue o alvo um pouco a cada quadro, na proporção do tempo passado: nunca trava
        // atrás da leitura, mesmo com a tela lenta, e para de pedir quadros quando chega.
        LaunchedEffect(textLayout, lines, readingLine, dragging, rolling) {
            if (dragging) return@LaunchedEffect
            if (drag != 0f) {
                // Fim do arrasto: a rolagem fica onde o dedo deixou e de lá vai para a palavra escolhida.
                scrollY += drag
                drag = 0f
            }
            fun targetOf(pos: Float) = if (textLayout != null && lines != null) readingY(pos, script, textLayout, lines, rolling) - readingLine else -readingLine
            while (isActive) {
                position.first { abs(targetOf(it) - scrollY) > SETTLED_PX }
                var last = 0L
                var settled = false
                while (!settled) {
                    settled = withFrameNanos { now ->
                        val diff = targetOf(position.value) - scrollY
                        val dt = if (last == 0L) 16f else ((now - last) / 1_000_000f).coerceIn(1f, 100f)
                        last = now
                        if (abs(diff) <= SETTLED_PX) {
                            scrollY += diff
                            true
                        } else {
                            // Saltos longos deslizam mais devagar, para o olho acompanhar para onde o texto foi.
                            val tau = if (abs(diff) > viewport * 0.25f) JUMP_MS else FOLLOW_MS
                            scrollY += diff * (1f - exp(-dt / tau))
                            false
                        }
                    }
                }
            }
        }

        val pointer = state.pointer.coerceIn(0, script.size)
        val highlightTarget = if (textLayout != null && pointer < script.size) {
            val token = script.words[pointer].token
            val start = textLayout.getBoundingBox(built.tokenStart[token])
            val end = textLayout.getBoundingBox((built.tokenEnd[token] - 1).coerceAtLeast(built.tokenStart[token]))
            if (abs(start.top - end.top) < 1f) Rect(start.left, start.top, end.right, end.bottom) else start
        } else {
            Rect.Zero
        }
        val highlight by animateValueAsState(highlightTarget, Rect.VectorConverter, spring(dampingRatio = 0.85f, stiffness = 500f), label = "palavra atual")
        val currentLine = if (textLayout != null && pointer < script.size) textLayout.getLineForOffset(built.tokenStart[script.words[pointer].token]) else -1
        val pad = with(density) { 4.dp.toPx() }
        val plates = remember(layout, prefs.textSize) { layout?.let { markPlates(script, built, it, with(density) { prefs.textSize.sp.toPx() }) }.orEmpty() }

        val margin = with(density) { 18.dp.toPx() }
        val textStyle = remember(prefs.textSize, prefs.lineSpacing) {
            FgType.Display.copy(
                fontFamily = FgFonts.Inter,
                fontSize = prefs.textSize.sp,
                lineHeight = (prefs.textSize * prefs.lineSpacing).sp,
                color = Color.White,
            )
        }
        // A camada que apaga o já lido tem o tamanho da janela, não do roteiro inteiro: um roteiro longo
        // passaria do limite de memória de vídeo se a camada tivesse a altura de todo o texto.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val lay = layout ?: return@drawWithContent
                    val shift = -(scrollY + drag)
                    // O que já foi lido apaga: tira 60% da opacidade das linhas de cima e do começo da linha atual.
                    val fade = Color.Black.copy(alpha = 0.6f)
                    if (currentLine < 0) {
                        if (pointer >= script.size) drawRect(fade, blendMode = BlendMode.DstOut)
                    } else {
                        val top = lay.getLineTop(currentLine) + shift
                        if (top > 0) drawRect(fade, size = androidx.compose.ui.geometry.Size(size.width, top), blendMode = BlendMode.DstOut)
                        if (highlight.left > pad) {
                            drawRect(
                                fade,
                                topLeft = Offset(0f, top),
                                size = androidx.compose.ui.geometry.Size(margin + highlight.left - pad, lay.getLineBottom(currentLine) - lay.getLineTop(currentLine)),
                                blendMode = BlendMode.DstOut,
                            )
                        }
                    }
                },
        ) {
            // A marca da palavra atual é desenhada à parte, embaixo do texto. Assim o roteiro inteiro é
            // desenhado uma vez só e depois apenas desliza: mexer na marca não redesenha mil palavras.
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        if (highlight != Rect.Zero) {
                            drawRoundRect(
                                FgColors.Amber.copy(alpha = 0.30f),
                                topLeft = Offset(margin + highlight.left - pad, highlight.top - (scrollY + drag)),
                                size = androidx.compose.ui.geometry.Size(highlight.width + pad * 2, highlight.height),
                                cornerRadius = CornerRadius(pad * 2, pad * 2),
                            )
                        }
                    },
            )
            Text(
                built.text,
                style = textStyle,
                onTextLayout = { layout = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .wrapContentHeight(Alignment.Top, unbounded = true)
                    .graphicsLayer { translationY = -(scrollY + drag) }
                    .drawBehind { plates.forEach { plate -> drawRoundRect(Color.White.copy(alpha = 0.16f), plate.topLeft, plate.size, CornerRadius(plate.height * 0.3f)) } },
            )
        }

        // Seta da linha de leitura: onde o olho deve estar.
        Canvas(Modifier.fillMaxSize()) {
            val y = readingLine + linePx / 2f
            val arrow = Path().apply {
                moveTo(5.dp.toPx(), y - 5.dp.toPx())
                lineTo(12.dp.toPx(), y)
                lineTo(5.dp.toPx(), y + 5.dp.toPx())
                close()
            }
            drawPath(arrow, FgColors.Amber)
        }

        // Toque pula para a palavra; arrastar rola à mão e, ao soltar, a leitura continua da linha marcada.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(built, helpMode) {
                    detectTapGestures(onLongPress = { requestHelp(HelpIds.PROMPTER_NAVIGATE) }) { tap ->
                        if (helpMode) {
                            requestHelp(HelpIds.PROMPTER_NAVIGATE)
                            return@detectTapGestures
                        }
                        val lay = layout ?: return@detectTapGestures
                        val offset = lay.getOffsetForPosition(Offset(tap.x - 18.dp.toPx(), tap.y + scrollY))
                        currentJump(wordAt(offset, script, built))
                    }
                }
                .pointerInput(built, helpMode) {
                    if (helpMode) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            val lay = layout
                            val y = readingLine + scrollY + drag
                            dragging = false
                            if (lay != null) {
                                val offset = lay.getOffsetForPosition(Offset(1f, y.coerceIn(0f, lay.size.height.toFloat())))
                                currentJump(wordAt(offset, script, built))
                            }
                        },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        drag -= amount
                    }
                },
        )
    }
}

/** Pelo menos esta parte da largura: as bordas batem com as do texto, a não ser que os botões precisem de mais. */
private fun Modifier.atLeast(share: Float): Modifier = layout { measurable, constraints ->
    val wanted = if (constraints.hasBoundedWidth) (constraints.maxWidth * share).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth) else constraints.minWidth
    val placed = measurable.measure(constraints.copy(minWidth = wanted))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** O estado da leitura e os botões, numa barra só. */
@Composable
private fun ControlBar(state: PrompterUiState, viewModel: TeleprompterViewModel, modifier: Modifier) {
    val playing = state.running || state.countdown > 0
    Row(
        modifier.height(56.dp).clip(CircleShape).background(FgColors.Glass).padding(start = 6.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ReadingState(state, viewModel, Modifier.weight(1f, fill = false))
        FgIconButton(FgIcons.SkipBack, HelpIds.PROMPTER_NAVIGATE, "Frase anterior", viewModel::previousSentence)
        Box(
            Modifier
                .size(48.dp)
                .semantics { contentDescription = if (playing) "Pausar o texto" else "Começar a leitura" }
                .fgControl(HelpIds.PROMPTER_PLAY, onClick = viewModel::toggleRunning)
                .padding(2.dp)
                .clip(CircleShape)
                .background(FgColors.Amber),
            contentAlignment = Alignment.Center,
        ) { Icon(if (playing) FgIcons.Pause else FgIcons.Play, null, tint = FgColors.Black, modifier = Modifier.size(22.dp)) }
        FgIconButton(FgIcons.SkipForward, HelpIds.PROMPTER_NAVIGATE, "Próxima frase", viewModel::nextSentence)
        FgIconButton(FgIcons.Restart, HelpIds.PROMPTER_NAVIGATE, "Voltar ao começo do bloco", viewModel::restartBlock)
        FgIconButton(FgIcons.TextSize, HelpIds.PROMPTER_SETTINGS, "Ajustes do teleprompter", { viewModel.setSettingsOpen(true) })
    }
}

/**
 * Como o texto está andando, com uma luz que diz se ele acompanha a voz. Toque troca o modo. Os acontecimentos da
 * leitura (retomada, salto) passam por aqui, em vez de aparecer em cima do texto que está sendo lido.
 */
@Composable
private fun ReadingState(state: PrompterUiState, viewModel: TeleprompterViewModel, modifier: Modifier) {
    var event by remember { mutableStateOf<AlignEvent?>(null) }
    LaunchedEffect(state.lastEventId) {
        if (state.lastEventId == 0) return@LaunchedEffect
        event = state.lastEvent
        delay(EVENT_MS)
        event = null
    }
    val listens = state.prefs.mode.listens
    val (label, color) = when {
        listens && state.voice == VoiceState.CARREGANDO -> "Preparando" to FgColors.TextSecondary
        listens && state.voice == VoiceState.ERRO -> "Sem voz" to FgColors.RecRed
        event == AlignEvent.RETAKE -> "Retomada" to FgColors.Amber
        event == AlignEvent.SKIP -> "Pulou" to FgColors.Amber
        event == AlignEvent.RELOCATED || event == AlignEvent.BACK_ON_SCRIPT -> "Achei" to FgColors.Green
        event == AlignEvent.OFF_SCRIPT -> "Esperando" to FgColors.Amber
        else -> when (state.status) {
            PrompterStatus.SEGUINDO -> "Seguindo" to FgColors.Green
            PrompterStatus.OUVINDO -> "Ouvindo" to FgColors.Green
            PrompterStatus.FORA -> "Esperando" to FgColors.Amber
            PrompterStatus.PERDIDO -> "Procurando" to FgColors.RecRed
            PrompterStatus.ROLANDO -> "Rolando" to FgColors.Green
            PrompterStatus.MANUAL -> "Manual" to FgColors.TextSecondary
            PrompterStatus.FIM -> "Fim" to FgColors.TextSecondary
            PrompterStatus.PAUSADO -> "Pausado" to FgColors.TextSecondary
        }
    }
    val dot by animateColorAsState(color, FgMotion.fade(), label = "luz")
    val pulse by rememberBlink(1_800L)
    val raw by viewModel.level.collectAsStateWithLifecycle()
    val level by animateFloatAsState(if (state.running && listens) raw else 0f, tween(90), label = "voz")
    val modes = ScrollMode.entries
    Column(
        modifier
            .height(48.dp)
            .fgControl(HelpIds.PROMPTER_MODE, label = "Trocar como o texto anda") { viewModel.updatePrefs { it.copy(mode = modes[(modes.indexOf(it.mode) + 1) % modes.size]) } }
            .padding(start = 12.dp, end = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            if (state.prefs.mode == ScrollMode.VELOCIDADE) "${state.prefs.wordsPerMinute} por min" else state.prefs.mode.label,
            style = FgType.Secondary.copy(color = FgColors.TextPrimary, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            // A luz cresce com a voz: dá para ver que o microfone está ouvindo.
            Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(7.dp)
                        .graphicsLayer {
                            alpha = if (state.running && !pulse) 0.55f else 1f
                            scaleX = 1f + level * 0.5f
                            scaleY = 1f + level * 0.5f
                        }
                        .clip(CircleShape)
                        .background(dot),
                )
            }
            Text(label, style = FgType.Tiny, maxLines = 1, softWrap = false)
        }
    }
}

/** Problemas (microfone sem permissão, falta de roteiro): entram entre o texto e os botões, sem cobrir nada. */
@Composable
private fun PrompterNotice(message: String?, onDismiss: () -> Unit, modifier: Modifier) {
    LaunchedEffect(message) {
        if (message != null) {
            delay((2_500L + message.length * 55L).coerceAtMost(9_000L))
            onDismiss()
        }
    }
    val last = remember { arrayOf("") }
    if (message != null) last[0] = message
    AnimatedVisibility(message != null, enter = expandVertically(FgMotion.snappy()) + fadeIn(), exit = shrinkVertically(FgMotion.snappy()) + fadeOut()) {
        Row(
            modifier.fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f, onClick = onDismiss).clip(FgShapes.Medium).background(Color(0xF01C1C20)).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(FgIcons.Warning, null, tint = FgColors.Amber, modifier = Modifier.size(18.dp))
            Text(last[0], style = FgType.Secondary.copy(color = FgColors.TextPrimary))
        }
    }
}

@Composable
private fun PrompterCountdown(seconds: Int, modifier: Modifier) {
    AnimatedContent(seconds, modifier, transitionSpec = { (scaleIn(initialScale = 1.4f, animationSpec = FgMotion.snappy()) + fadeIn()) togetherWith fadeOut() }, contentAlignment = Alignment.Center, label = "contagem") { value ->
        if (value > 0) {
            Box(Modifier.size(116.dp).clip(CircleShape).background(FgColors.Glass), contentAlignment = Alignment.Center) { Text("$value", style = FgType.Display.copy(fontSize = 60.sp, lineHeight = 68.sp)) }
        }
    }
}

private const val EVENT_MS = 1_800L
