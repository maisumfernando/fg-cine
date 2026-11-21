package com.fgcine.feature.teleprompter.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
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
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.LocalTurn
import com.fgcine.designsystem.SquircleShape
import com.fgcine.designsystem.rememberBlink
import com.fgcine.designsystem.fgControl
import com.fgcine.feature.teleprompter.PrompterPrefs
import com.fgcine.feature.teleprompter.PrompterUiState
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.VoiceState
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.PrompterStatus
import com.fgcine.feature.teleprompter.engine.Script
import com.fgcine.feature.teleprompter.engine.ScrollMode
import com.fgcine.feature.teleprompter.engine.TokenKind
import androidx.compose.foundation.border
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import androidx.compose.runtime.withFrameNanos
import kotlin.math.exp
import kotlin.math.abs
import kotlin.math.floor

private const val SETTLED_PX = 0.5f
private const val FOLLOW_MS = 90f
private const val JUMP_MS = 180f

/** Medidas que a câmera precisa saber para não pôr nada em cima do texto. */
object PrompterLayout {
    /** Parte do visor (de cima para baixo) que a faixa do texto ocupa, perto da câmera frontal. */
    const val BAND_FRACTION = 0.52f

    /** Deitado: parte da largura que o texto ocupa, do lado da câmera. O resto fica para os avisos da câmera. */
    const val SIDE_FRACTION = 0.62f
}

/**
 * O teleprompter sobre o visor (seção 17): o texto fica numa faixa perto da câmera frontal, para o olhar
 * não fugir da lente. A palavra a ler fica marcada, o que já foi lido apaga e o texto corre com mola.
 * Tocar numa palavra pula para ela; arrastar rola à mão.
 * @param orientation a do celular (0, 90, -90): deitado, o texto gira e fica do lado da câmera.
 * @param timecode o tempo de gravação, ou nulo se não está gravando.
 */
@Composable
fun BoxScope.PrompterOverlay(
    viewModel: TeleprompterViewModel,
    timecode: String?,
    helpMode: Boolean,
    onToggleHelp: () -> Unit,
    onCameraSettings: () -> Unit,
    onOpenScripts: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        viewModel.setOverlayActive(true)
        onDispose { viewModel.setOverlayActive(false) }
    }
    // Quem desenha o visor já gira este quadro com o celular: aqui o quadro está sempre em pé para quem lê.
    val turn = LocalTurn.current
    val landscape = turn == 90 || turn == -90
    Box(Modifier.matchParentSize()) {
        Box(Modifier.fillMaxSize()) {
            val prefs = state.prefs
            // Deitado, a câmera frontal fica do lado direito (giro -90) ou esquerdo (giro 90) de quem olha: o texto vai para lá.
            val bandAlignment = when {
                !landscape -> Alignment.TopCenter
                turn == -90 -> Alignment.CenterEnd
                else -> Alignment.CenterStart
            }
            val bandModifier = if (landscape) {
                Modifier.fillMaxHeight().fillMaxWidth(PrompterLayout.SIDE_FRACTION)
            } else {
                Modifier.fillMaxWidth(prefs.widthFraction).fillMaxHeight(if (prefs.nearCamera) PrompterLayout.BAND_FRACTION else 0.9f)
            }
            Box(
                Modifier
                    .align(bandAlignment)
                    .then(bandModifier)
                    .padding(6.dp)
                    .clip(SquircleShape(20.dp))
                    .background(Color.Black.copy(alpha = prefs.bandOpacity)),
            ) {
                val script = state.script
                if (script == null) {
                    EmptyScript(onOpenScripts, Modifier.align(Alignment.Center))
                } else {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = if (prefs.mirrorHorizontal) -1f else 1f
                                scaleY = if (prefs.mirrorVertical) -1f else 1f
                            },
                    ) {
                        ScrollingScript(script, state, viewModel.position, onJump = viewModel::jumpTo, Modifier.fillMaxSize().padding(top = 44.dp, bottom = 64.dp))
                    }
                    StatusRow(state, timecode, helpMode, onToggleHelp, onCameraSettings, viewModel, Modifier.align(Alignment.TopCenter))
                    ControlBar(state, viewModel, Modifier.align(Alignment.BottomCenter))
                    EventToast(state, Modifier.align(Alignment.Center))
                }
                // A contagem fica no meio do texto, perto da lente: o olhar já começa no lugar certo.
                PrompterCountdown(state.countdown, Modifier.align(Alignment.Center))
                PrompterNotice(state.message, viewModel::dismissMessage, Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun EmptyScript(onOpenScripts: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Nenhum roteiro escolhido", style = FgType.Title)
        Text("Escolha um roteiro, cole um texto ou importe um arquivo.", style = FgType.Secondary)
        FgButton("Abrir roteiros", HelpIds.OPEN_SCRIPTS, onOpenScripts, style = FgButtonStyle.PRIMARY, icon = FgIcons.Document)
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
        if (i > 0) builder.append(if (token.startsParagraph || token.kind == TokenKind.HEADING) "\n\n" else " ")
        starts[i] = builder.length
        when (token.kind) {
            TokenKind.WORD -> builder.withStyle(
                SpanStyle(color = if (token.emphasis) FgColors.Amber else base, fontWeight = if (token.emphasis) FontWeight.Bold else FontWeight.Medium),
            ) { append(token.text) }
            TokenKind.MARK -> builder.withStyle(
                SpanStyle(color = FgColors.Blue, fontSize = 0.58.em, fontWeight = FontWeight.SemiBold, letterSpacing = 0.08.em, background = FgColors.Blue.copy(alpha = 0.18f)),
            ) { append(" ${token.mark?.label?.uppercase() ?: token.text} ") }
            TokenKind.COMMENT -> builder.withStyle(
                SpanStyle(color = FgColors.TextTertiary, fontStyle = FontStyle.Italic, fontSize = 0.58.em),
            ) { append(token.text) }
            TokenKind.HEADING -> builder.withStyle(
                SpanStyle(color = FgColors.Amber, fontSize = 0.6.em, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.em),
            ) { append(token.text.uppercase()) }
        }
        ends[i] = builder.length
    }
    return BuiltScript(builder.toAnnotatedString(), starts, ends)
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

/** Onde, em pixels do texto, está a leitura: anda suave pela linha conforme as palavras dela vão sendo lidas. */
private fun readingY(position: Float, script: Script, layout: TextLayoutResult, lines: LineIndex): Float {
    if (script.size == 0) return 0f
    if (position >= script.size) return layout.size.height.toFloat()
    val word = floor(position).toInt().coerceIn(0, script.size - 1)
    val fraction = (position - word).coerceIn(0f, 1f)
    val line = lines.wordLine[word]
    val top = layout.getLineTop(line)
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
private fun ScrollingScript(script: Script, state: PrompterUiState, position: StateFlow<Float>, onJump: (Int) -> Unit, modifier: Modifier) {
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
        val readingLine = viewport * prefs.readingLine
        val textLayout = layout
        // A posição chega por um canal próprio e só move a rolagem: a tela não é refeita a cada quadro.
        // A rolagem persegue o alvo um pouco a cada quadro, na proporção do tempo passado: nunca trava
        // atrás da leitura, mesmo com a tela lenta, e para de pedir quadros quando chega.
        LaunchedEffect(textLayout, lines, readingLine, dragging) {
            if (dragging) return@LaunchedEffect
            if (drag != 0f) {
                // Fim do arrasto: a rolagem fica onde o dedo deixou e de lá vai para a palavra escolhida.
                scrollY += drag
                drag = 0f
            }
            fun targetOf(pos: Float) = if (textLayout != null && lines != null) readingY(pos, script, textLayout, lines) - readingLine else -readingLine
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
                    .graphicsLayer { translationY = -(scrollY + drag) },
            )
        }

        // Seta da linha de leitura: onde o olho deve estar.
        Canvas(Modifier.fillMaxSize()) {
            val y = readingLine + with(density) { (prefs.textSize * prefs.lineSpacing).sp.toPx() } / 2f
            val arrow = Path().apply {
                moveTo(2f, y - 9f)
                lineTo(13f, y)
                lineTo(2f, y + 9f)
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
        // Degradê nas bordas: o texto some suave em vez de cortar seco.
        Box(Modifier.fillMaxWidth().height(18.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent))))
    }
}

@Composable
private fun StatusRow(
    state: PrompterUiState,
    timecode: String?,
    helpMode: Boolean,
    onToggleHelp: () -> Unit,
    onCameraSettings: () -> Unit,
    viewModel: TeleprompterViewModel,
    modifier: Modifier,
) {
    Row(
        modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { StatusChip(state, viewModel.level) }
        AnimatedVisibility(timecode != null, enter = scaleIn(FgMotion.snappy()) + fadeIn(), exit = scaleOut(FgMotion.snappy()) + fadeOut()) {
            val blink by rememberBlink()
            val alpha = if (blink) 1f else 0.25f
            Row(
                Modifier.clip(FgShapes.Small).background(Color(0xCCFF3B30)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(7.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(Color.White))
                Text(timecode.orEmpty(), style = FgType.Mono.copy(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
            }
        }
        FgIconButton(FgIcons.Help, HelpIds.VIDEO_HELP_MODE, "Modo ajuda", onToggleHelp, active = helpMode, size = 34.dp, ignoresHelpMode = true)
        FgIconButton(FgIcons.Video, HelpIds.VIDEO_SETTINGS, "Ajustes de vídeo", onCameraSettings, size = 34.dp)
        FgIconButton(FgIcons.TextSize, HelpIds.PROMPTER_SETTINGS, "Ajustes do teleprompter", { viewModel.setSettingsOpen(true) }, size = 34.dp)
    }
}

@Composable
private fun StatusChip(state: PrompterUiState, levelFlow: StateFlow<Float>) {
    val (label, color) = when {
        state.voice == VoiceState.CARREGANDO && state.prefs.mode.listens -> "Preparando a voz…" to FgColors.TextSecondary
        state.voice == VoiceState.ERRO && state.prefs.mode.listens -> "Voz indisponível" to FgColors.RecRed
        else -> state.status.label to when (state.status) {
            PrompterStatus.SEGUINDO -> FgColors.Green
            PrompterStatus.OUVINDO -> FgColors.Amber
            PrompterStatus.FORA -> FgColors.Amber
            PrompterStatus.PERDIDO -> FgColors.RecRed
            PrompterStatus.ROLANDO, PrompterStatus.MANUAL -> FgColors.Blue
            PrompterStatus.FIM -> FgColors.Green
            PrompterStatus.PAUSADO -> FgColors.TextSecondary
        }
    }
    val dot by animateColorAsState(color, FgMotion.fade(), label = "cor do estado")
    val listening = state.running && state.prefs.mode.listens
    val pulse by rememberBlink(1_800L)
    val glow = if (pulse) 1f else 0.45f
    Row(
        Modifier
            .clip(FgShapes.Small)
            .background(FgColors.Glass)
            .fgControl(HelpIds.PROMPTER_STATUS, pressScale = 1f) { }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).graphicsLayer { alpha = if (listening) glow else 1f }.clip(CircleShape).background(dot))
        AnimatedContent(label, modifier = Modifier.weight(1f, fill = false), transitionSpec = { fadeIn(FgMotion.fade()) togetherWith fadeOut(FgMotion.fade()) }, label = "estado") { text ->
            Text(text, style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (listening) {
            // Nível do microfone: mostra que o app está ouvindo.
            val raw by levelFlow.collectAsStateWithLifecycle()
            val level by animateFloatAsState(raw, tween(90), label = "nível")
            Box(Modifier.width(28.dp).height(4.dp).clip(SquircleShape(2.dp)).background(FgColors.CardHigh)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(level).background(dot))
            }
        }
    }
}

@Composable
private fun ControlBar(state: PrompterUiState, viewModel: TeleprompterViewModel, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().height(64.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        ModeChip(state.prefs) { next -> viewModel.updatePrefs { it.copy(mode = next) } }
        Spacer(Modifier.weight(1f))
        FgIconButton(FgIcons.SkipBack, HelpIds.PROMPTER_NAVIGATE, "Frase anterior", viewModel::previousSentence, size = 38.dp)
        val playing = state.running || state.countdown > 0
        FgIconButton(
            if (playing) FgIcons.Pause else FgIcons.Play,
            HelpIds.PROMPTER_PLAY,
            if (playing) "Pausar o teleprompter" else "Começar o teleprompter",
            viewModel::toggleRunning,
            active = true,
            size = 48.dp,
        )
        FgIconButton(FgIcons.SkipForward, HelpIds.PROMPTER_NAVIGATE, "Próxima frase", viewModel::nextSentence, size = 38.dp)
        Spacer(Modifier.weight(1f))
        FgIconButton(FgIcons.Restart, HelpIds.PROMPTER_NAVIGATE, "Voltar ao começo do bloco", viewModel::restartBlock, size = 38.dp)
    }
}

/** Troca o modo de rolagem num toque: Voz, Voz + ritmo, Velocidade, Manual. */
@Composable
private fun ModeChip(prefs: PrompterPrefs, onChange: (ScrollMode) -> Unit) {
    val modes = ScrollMode.entries
    AnimatedContent(prefs.mode, transitionSpec = { (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) }, label = "modo") { mode ->
        Row(
            Modifier
                .clip(FgShapes.Small)
                .background(FgColors.Glass)
                .fgControl(HelpIds.PROMPTER_MODE) { onChange(modes[(modes.indexOf(mode) + 1) % modes.size]) }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            androidx.compose.material3.Icon(
                when (mode) {
                    ScrollMode.VOZ, ScrollMode.VOZ_RITMO -> FgIcons.Mic
                    ScrollMode.VELOCIDADE -> FgIcons.Speed
                    ScrollMode.MANUAL -> FgIcons.Pause
                },
                null,
                tint = FgColors.Amber,
                modifier = Modifier.size(15.dp),
            )
            Text(
                if (mode == ScrollMode.VELOCIDADE) "${prefs.wordsPerMinute} ppm" else mode.label,
                style = FgType.Mono.copy(color = FgColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

/** Avisos curtos do alinhamento: retomada marcada, salto, de volta ao roteiro. Somem sozinhos. */
@Composable
private fun EventToast(state: PrompterUiState, modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(state.lastEventId) {
        if (state.lastEventId == 0) return@LaunchedEffect
        visible = true
        delay(1_600)
        visible = false
    }
    val text = when (state.lastEvent) {
        AlignEvent.RETAKE -> "Retomada: marcada no clipe"
        AlignEvent.SKIP -> "Pulou um trecho"
        AlignEvent.RELOCATED -> "Achei onde você está"
        AlignEvent.OFF_SCRIPT -> "Fora do roteiro: esperando"
        AlignEvent.BACK_ON_SCRIPT -> "De volta ao roteiro"
        null -> ""
    }
    AnimatedVisibility(visible && text.isNotEmpty(), modifier = modifier, enter = scaleIn(initialScale = 0.85f, animationSpec = FgMotion.snappy()) + fadeIn(), exit = fadeOut()) {
        Text(
            text,
            style = FgType.Label.copy(color = FgColors.Black, fontWeight = FontWeight.SemiBold),
            modifier = Modifier.clip(FgShapes.Medium).background(FgColors.Amber.copy(alpha = 0.92f)).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/**
 * Avisos do teleprompter (microfone sem permissão, microfone que não abriu, falta de roteiro): aparecem na
 * faixa do texto, onde a pessoa está olhando, e somem sozinhos depois do tempo de ler. Um toque fecha.
 */
@Composable
private fun PrompterNotice(message: String?, onDismiss: () -> Unit, modifier: Modifier) {
    LaunchedEffect(message) {
        if (message != null) {
            delay((2_500L + message.length * 55L).coerceAtMost(9_000L))
            onDismiss()
        }
    }
    AnimatedVisibility(message != null, modifier = modifier, enter = scaleIn(initialScale = 0.9f, animationSpec = FgMotion.snappy()) + fadeIn(), exit = fadeOut()) {
        var last by remember { mutableStateOf("") }
        if (message != null) last = message
        Text(
            last,
            style = FgType.Secondary.copy(color = FgColors.TextPrimary),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .clip(FgShapes.Medium)
                .background(Color(0xF2151517))
                .border(1.dp, FgColors.Amber.copy(alpha = 0.5f), FgShapes.Medium)
                .fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f, onClick = onDismiss)
                .padding(12.dp),
        )
    }
}

@Composable
private fun PrompterCountdown(seconds: Int, modifier: Modifier) {
    AnimatedContent(seconds, transitionSpec = { (scaleIn(initialScale = 1.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut()) }, modifier = modifier, label = "contagem") { value ->
        if (value > 0) Text("$value", style = FgType.Display.copy(fontSize = 96.sp, color = Color.White))
    }
}
