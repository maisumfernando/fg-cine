package com.fgcine.app.gallery

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fgcine.core.help.HelpIds
import com.fgcine.designsystem.FgColors
import com.fgcine.designsystem.FgIconButton
import com.fgcine.designsystem.FgIcons
import com.fgcine.designsystem.FgShapes
import com.fgcine.designsystem.FgSlider
import com.fgcine.designsystem.FgSpace
import com.fgcine.designsystem.FgType
import com.fgcine.designsystem.HELP_BACK
import com.fgcine.designsystem.LocalHelpMode
import com.fgcine.designsystem.LocalHelpRequest
import com.fgcine.designsystem.fgControl
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

private const val MAX_SCALE = 8f
private const val DOUBLE_TAP_SCALE = 2.5f
private const val ZOOMED_FROM = 1.02f
private const val BASE_SIDE = 2048
private const val DETAIL_SIDE = 4096
private const val DETAIL_FROM_SCALE = 1.4f
private val PULL_CLOSE = 110.dp
private const val PULL_VELOCITY = 1_800f
private const val CHROME_HIDE_MS = 3_500L
private const val FIRST_FRAME_MS = 900L

/** O zoom de uma foto: quanto está ampliada e para onde foi arrastada. */
private class ZoomState {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    /** O espaço da tela e o tamanho da imagem, para o arrasto parar na borda da foto. */
    var box by mutableStateOf(IntSize.Zero)
    var content by mutableStateOf(androidx.compose.ui.geometry.Size.Zero)

    val zoomed: Boolean get() = scale > ZOOMED_FROM

    /** A imagem ajustada à tela, sem zoom. */
    private fun fitted(): androidx.compose.ui.geometry.Size {
        val w = box.width.toFloat()
        val h = box.height.toFloat()
        if (content.width <= 0f || content.height <= 0f || w <= 0f || h <= 0f) return androidx.compose.ui.geometry.Size(w, h)
        val fit = minOf(w / content.width, h / content.height)
        return androidx.compose.ui.geometry.Size(content.width * fit, content.height * fit)
    }

    private fun limit(forScale: Float): Offset {
        val image = fitted()
        return Offset(maxOf(0f, (image.width * forScale - box.width) / 2f), maxOf(0f, (image.height * forScale - box.height) / 2f))
    }

    private fun clamp(value: Offset, forScale: Float): Offset {
        val max = limit(forScale)
        return Offset(value.x.coerceIn(-max.x, max.x), value.y.coerceIn(-max.y, max.y))
    }

    /** Dá para arrastar a foto para esse lado, ou ela já está na borda (aí quem anda é a página)? */
    fun canPan(dx: Float): Boolean {
        val max = limit(scale).x
        return if (dx > 0f) offset.x < max - 1f else offset.x > -max + 1f
    }

    /** Amplia em torno de um ponto da tela (o meio dos dedos) e arrasta junto. */
    fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val next = (scale * zoom).coerceIn(1f, MAX_SCALE)
        val around = centroid - Offset(box.width / 2f, box.height / 2f)
        offset = clamp((offset - around) * (next / scale) + around + pan, next)
        scale = next
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    /** Dois toques: amplia no ponto tocado, ou volta ao tamanho da tela. */
    suspend fun toggle(point: Offset) {
        val fromScale = scale
        val fromOffset = offset
        val toScale = if (zoomed) 1f else DOUBLE_TAP_SCALE
        val around = point - Offset(box.width / 2f, box.height / 2f)
        val toOffset = if (toScale == 1f) Offset.Zero else clamp((fromOffset - around) * (toScale / fromScale) + around, toScale)
        animate(0f, 1f, animationSpec = tween(220)) { t, _ ->
            scale = fromScale + (toScale - fromScale) * t
            offset = Offset(fromOffset.x + (toOffset.x - fromOffset.x) * t, fromOffset.y + (toOffset.y - fromOffset.y) * t)
        }
    }
}

/** O vídeo da página atual: o tocador fica na página e os controles ficam na barra de baixo. */
private class VideoControl {
    /** Já saiu do cartaz (a pessoa mandou tocar). */
    var started by mutableStateOf(false)
    var ready by mutableStateOf(false)

    /** O primeiro quadro já está na tela. Até lá o cartaz fica por cima: sem ele, a tela pisca em preto. */
    var showing by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var error by mutableStateOf<String?>(null)
    var view: VideoView? = null
    var player: MediaPlayer? = null

    /** Depois de arrastar a barra, a leitura da posição espera o tocador chegar lá. */
    var seekingUntil = 0L

    fun toggle() {
        val video = view
        when {
            !started -> started = true
            video == null || !ready -> Unit
            playing -> {
                runCatching { video.pause() }
                playing = false
            }
            else -> {
                if (ended) seekTo(0f)
                runCatching { video.start() }
                ended = false
                playing = true
            }
        }
    }

    fun seekTo(fraction: Float) {
        if (!ready || durationMs <= 0) return
        val target = (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        positionMs = target
        ended = false
        seekingUntil = android.os.SystemClock.elapsedRealtime() + 400
        // No ponto exato, não no quadro-chave mais próximo: senão a barra "pula" de segundo em segundo.
        runCatching { player?.seekTo(target, MediaPlayer.SEEK_CLOSEST) }.onFailure { runCatching { view?.seekTo(target.toInt()) } }
    }

    /** Volta ao cartaz: ao trocar de página ou sair do app. */
    fun reset() {
        runCatching { view?.stopPlayback() }
        started = false
        ready = false
        showing = false
        playing = false
        ended = false
        positionMs = 0
        error = null
    }
}

private enum class Gesture { UNDECIDED, ZOOM, PULL, PAGER }

/**
 * Os gestos de uma página. Decide no começo de quem é o movimento: dois dedos, ou um dedo com a foto
 * ampliada, mexem na foto; um dedo para baixo sem zoom puxa para fechar; o resto é da troca de página
 * (inclusive arrastar para o lado com a foto já na borda).
 */
private suspend fun PointerInputScope.zoomAndPull(zoom: ZoomState, zoomable: Boolean, onPull: (Float) -> Unit, onPullEnd: (Float) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var gesture = Gesture.UNDECIDED
        var travelled = Offset.Zero
        var pulled = 0f
        val tracker = VelocityTracker()
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            val pan = event.calculatePan()
            if (zoomable && fingers >= 2 && gesture != Gesture.PULL) gesture = Gesture.ZOOM
            if (gesture == Gesture.UNDECIDED && fingers == 1) {
                travelled += pan
                if (travelled.getDistance() > viewConfiguration.touchSlop) {
                    val sideways = abs(travelled.x) > abs(travelled.y)
                    gesture = when {
                        zoom.zoomed && (!sideways || zoom.canPan(travelled.x)) -> Gesture.ZOOM
                        zoom.zoomed -> Gesture.PAGER
                        !sideways && travelled.y > 0f -> Gesture.PULL
                        else -> Gesture.PAGER
                    }
                }
            }
            when (gesture) {
                Gesture.ZOOM -> {
                    val centroid = event.calculateCentroid(useCurrent = false)
                    if (centroid.isSpecified) zoom.transform(centroid, pan, if (fingers >= 2) event.calculateZoom() else 1f)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                Gesture.PULL -> {
                    pulled += pan.y
                    event.changes.firstOrNull { it.pressed }?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                    onPull(pulled)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                else -> Unit
            }
        } while (event.changes.any { it.pressed })
        if (gesture == Gesture.PULL) onPullEnd(tracker.calculateVelocity().y)
        if (gesture == Gesture.ZOOM && !zoom.zoomed) zoom.reset()
    }
}

/**
 * Tela cheia. Deslizar para os lados passa; pinça e dois toques ampliam a foto; um toque esconde ou mostra
 * os botões; arrastar para baixo fecha; toque longo abre as opções.
 * @param follow uma captura que pode chegar com o visualizador aberto; quando chega, a página vai até ela.
 * @param onGrid mostra a grade da galeria (só quando o visualizador foi aberto direto da câmera).
 * @param message o resultado de algo que a pessoa pediu aqui e não deu certo.
 * @param covered há uma folha ou uma pergunta por cima: o Voltar é dela.
 */
@Composable
internal fun Viewer(
    list: List<MediaItem>,
    start: Int,
    viewModel: GalleryViewModel,
    follow: Uri?,
    onClose: () -> Unit,
    onGrid: (() -> Unit)?,
    onOptions: (MediaItem) -> Unit,
    onShare: (List<MediaItem>) -> Unit,
    onVisibility: (List<MediaItem>) -> Unit,
    onDelete: (List<MediaItem>) -> Unit,
    message: String?,
    onMessageRead: () -> Unit,
    covered: Boolean,
) {
    if (list.isEmpty()) {
        // O último arquivo saiu (apagado ou movido): fecha.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, list.lastIndex)) { list.size }
    // A foto que ainda estava sendo montada quando a pessoa tocou na miniatura: ela aparece assim que fica pronta.
    var followed by remember { mutableStateOf(follow) }
    LaunchedEffect(follow, list) {
        val arrived = list.indexOfFirst { it.isAt(follow) }
        if (follow != followed && arrived >= 0) {
            followed = follow
            pager.animateScrollToPage(arrived)
        }
    }
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    var pull by remember { mutableFloatStateOf(0f) }
    var video by remember { mutableStateOf<VideoControl?>(null) }
    // Um vídeo tocando esconde os botões sozinho depois de uns segundos; um toque traz de volta.
    val autoHide = video?.playing == true
    LaunchedEffect(autoHide, chrome) {
        if (autoHide && chrome) {
            delay(CHROME_HIDE_MS)
            chrome = false
        }
    }
    val closeDistance = with(LocalDensity.current) { PULL_CLOSE.toPx() }
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    // Fechar é o caminho de volta de abrir: a imagem se despede e a grade já está atrás dela.
    LaunchedEffect(appear.isIdle, appear.currentState, appear.targetState) { if (appear.isIdle && !appear.currentState && !appear.targetState) onClose() }
    // Aberto direto da câmera, não há grade atrás: quem anima a saída é a troca de tela.
    fun close() {
        if (onGrid != null) onClose() else appear.targetState = false
    }
    BackHandler(enabled = !covered) { close() }
    AnimatedVisibility(appear, enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.96f), exit = fadeOut(tween(180)) + scaleOut(tween(200), targetScale = 0.94f)) {
        // Puxando para baixo, o fundo clareia e a imagem encolhe um pouco: dá para ver que vai fechar.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1f - (pull / (closeDistance * 3f)).coerceIn(0f, 0.6f)))) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize().graphicsLayer {
                    translationY = pull
                    val shrink = 1f - (pull / (closeDistance * 8f)).coerceIn(0f, 0.2f)
                    scaleX = shrink
                    scaleY = shrink
                },
                key = { list[it].uri.toString() },
                pageSpacing = 16.dp,
            ) { page ->
                MediaPage(
                    list[page],
                    viewModel,
                    active = pager.currentPage == page,
                    chrome = chrome,
                    onTap = { chrome = !chrome },
                    onLongPress = { onOptions(list[page]) },
                    onPull = { pull = it.coerceAtLeast(0f) },
                    onPullEnd = { velocity ->
                        if (pull > closeDistance || velocity > PULL_VELOCITY) {
                            close()
                        } else {
                            scope.launch { animate(pull, 0f) { value, _ -> pull = value } }
                        }
                    },
                    onVideo = { video = it },
                )
            }
            val current = list.getOrNull(pager.currentPage)
            val bars = chrome && pull == 0f && current != null
            AnimatedVisibility(bars, modifier = Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color(0x80000000), Color.Transparent)))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .height(60.dp)
                        .padding(horizontal = FgSpace.Page - 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FgIconButton(FgIcons.Back, HELP_BACK, "Voltar", ::close, ignoresHelpMode = true)
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(current?.let { whenTaken(it.takenMs) }.orEmpty(), style = FgType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${pager.currentPage + 1} de ${list.size}", style = FgType.Secondary, maxLines = 1)
                    }
                    if (current?.private == true) Icon(FgIcons.Lock, "Privado", tint = FgColors.TextSecondary, modifier = Modifier.padding(horizontal = 12.dp).size(18.dp))
                    if (onGrid != null) FgIconButton(FgIcons.Grid, HelpIds.GALLERY_ALBUM, "Ver a galeria toda", onGrid)
                }
            }
            AnimatedVisibility(bars, modifier = Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000), Color(0xE6000000))))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(start = FgSpace.Page, end = FgSpace.Page, top = 20.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AnimatedVisibility(message != null, enter = fadeIn(), exit = fadeOut()) {
                        Text(
                            message.orEmpty(), style = FgType.Body, textAlign = TextAlign.Center,
                            modifier = Modifier.fgControl(HelpIds.VIDEO_MESSAGE, pressScale = 0.98f, onClick = onMessageRead).clip(FgShapes.Medium).background(FgColors.Card).padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                    val playing = video
                    if (current?.isVideo == true && playing != null && playing.started && playing.error == null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(duration(playing.positionMs), style = FgType.Mono)
                            FgSlider(
                                if (playing.durationMs > 0) playing.positionMs.toFloat() / playing.durationMs else 0f,
                                0f..1f,
                                HelpIds.GALLERY_VIDEO,
                                { fraction -> playing.seekTo(fraction) },
                                Modifier.weight(1f),
                                description = "Ponto do vídeo",
                            )
                            Text(duration(playing.durationMs), style = FgType.Mono)
                        }
                    }
                    if (current != null) MediaActions(listOf(current), onShare, onVisibility, onDelete, onDetails = { onOptions(current) })
                }
            }
        }
    }
}

/**
 * O que fazer com um arquivo ou com vários: quatro ações do mesmo tamanho e da mesma cor, em colunas iguais. Apagar só
 * fica vermelho na pergunta, que é onde se decide.
 */
@Composable
internal fun MediaActions(targets: List<MediaItem>, onShare: (List<MediaItem>) -> Unit, onVisibility: (List<MediaItem>) -> Unit, onDelete: (List<MediaItem>) -> Unit, onDetails: (() -> Unit)?) {
    val toPrivate = targets.any { !it.private }
    val enabled = targets.isNotEmpty()
    Row(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        MediaAction(FgIcons.Share, "Enviar", HelpIds.GALLERY_SHARE, enabled) { onShare(targets) }
        MediaAction(if (toPrivate) FgIcons.Lock else FgIcons.Unlock, if (toPrivate) "Privado" else "Publicar", HelpIds.GALLERY_VISIBILITY, enabled) { onVisibility(targets) }
        MediaAction(FgIcons.Trash, "Apagar", HelpIds.GALLERY_DELETE, enabled) { onDelete(targets) }
        if (onDetails != null) MediaAction(FgIcons.Info, "Detalhes", HelpIds.GALLERY_VIEWER, enabled, onDetails)
    }
}

@Composable
private fun RowScope.MediaAction(icon: ImageVector, label: String, helpId: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .fgControl(helpId, enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = FgColors.TextPrimary, modifier = Modifier.size(24.dp))
        Text(label, style = FgType.Tiny.copy(color = FgColors.TextPrimary), maxLines = 1)
    }
}

/** Uma página do visualizador: a foto (com zoom) ou o vídeo, e os gestos em cima. */
@Composable
private fun MediaPage(
    item: MediaItem,
    viewModel: GalleryViewModel,
    active: Boolean,
    chrome: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onPull: (Float) -> Unit,
    onPullEnd: (Float) -> Unit,
    onVideo: (VideoControl?) -> Unit,
) {
    val zoom = remember(item.uri) { ZoomState() }
    val control = remember(item.uri) { if (item.isVideo) VideoControl() else null }
    val scope = rememberCoroutineScope()
    val helpMode = LocalHelpMode.current
    val requestHelp = LocalHelpRequest.current
    // Só a página na tela toca e fica ampliada: ao sair dela, o vídeo volta ao cartaz e a foto ao tamanho da tela.
    LaunchedEffect(active) {
        if (active) {
            onVideo(control)
        } else {
            zoom.reset()
            control?.reset()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { zoom.box = it }
            .pointerInput(item.isVideo, helpMode) {
                detectTapGestures(
                    onTap = { if (helpMode) requestHelp(if (item.isVideo) HelpIds.GALLERY_VIDEO else HelpIds.GALLERY_VIEWER) else onTap() },
                    onLongPress = { onLongPress() },
                    // Sem zoom no vídeo, o toque responde na hora (não espera para ver se vem um segundo).
                    onDoubleTap = if (item.isVideo) null else { point -> scope.launch { zoom.toggle(point) } },
                )
            }
            .pointerInput(item.isVideo) { zoomAndPull(zoom, zoomable = !item.isVideo, onPull, onPullEnd) },
        contentAlignment = Alignment.Center,
    ) {
        if (control != null) VideoPage(item, viewModel, active, control, chrome) else PhotoPage(item, viewModel, zoom)
    }
}

@Composable
private fun PhotoPage(item: MediaItem, viewModel: GalleryViewModel, zoom: ZoomState) {
    // A miniatura da grade aparece na hora, enquanto a foto do tamanho da tela é lida.
    val base by produceState(viewModel.cachedThumbnail(item), item.uri) { viewModel.photo(item, BASE_SIDE)?.let { value = it } }
    // Ampliada, a foto é relida com mais detalhe: a do tamanho da tela ficaria borrada.
    var detail by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    val wantsDetail = zoom.scale > DETAIL_FROM_SCALE
    LaunchedEffect(item.uri, wantsDetail) {
        if (wantsDetail && detail == null) detail = viewModel.photo(item, DETAIL_SIDE)
    }
    val bitmap = detail ?: base ?: return
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    SideEffect { zoom.content = androidx.compose.ui.geometry.Size(bitmap.width.toFloat(), bitmap.height.toFloat()) }
    Image(
        image,
        item.name,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.offset.x
            translationY = zoom.offset.y
        },
    )
}

/** O cartaz do vídeo: um quadro dele, parado. */
@Composable
private fun Poster(item: MediaItem, viewModel: GalleryViewModel) {
    val bitmap by produceState(viewModel.cachedThumbnail(item), item.uri) { viewModel.thumbnail(item, 720)?.let { value = it } }
    bitmap?.let { poster ->
        val image = remember(poster) { poster.asImageBitmap() }
        Image(image, item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/**
 * O vídeo toca dentro do app. Começa parado, no cartaz; o botão do meio toca e pausa, e a barra de tempo
 * fica com os outros botões, embaixo.
 */
@Composable
private fun VideoPage(item: MediaItem, viewModel: GalleryViewModel, active: Boolean, control: VideoControl, chrome: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, control) {
        // Ao sair do app, o vídeo volta ao cartaz: o sistema solta o tocador de qualquer jeito.
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) control.reset() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            control.reset()
        }
    }
    if (control.started && active) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                VideoView(context).apply {
                    setOnPreparedListener { player ->
                        control.player = player
                        control.durationMs = player.duration.toLong().coerceAtLeast(0L)
                        control.ready = true
                        start()
                        control.playing = true
                    }
                    setOnInfoListener { _, what, _ ->
                        if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) control.showing = true
                        false
                    }
                    setOnCompletionListener {
                        control.playing = false
                        control.ended = true
                        control.positionMs = control.durationMs
                    }
                    // Devolver verdadeiro evita a janela de erro do sistema: o aviso é o do app.
                    setOnErrorListener { _, _, _ ->
                        control.playing = false
                        control.error = "Este vídeo não tocou aqui. Em Detalhes, abra em outro app."
                        true
                    }
                    setVideoURI(item.uri)
                    control.view = this
                }
            },
            onRelease = { view ->
                runCatching { view.stopPlayback() }
                if (control.view === view) {
                    control.view = null
                    control.player = null
                }
            },
        )
        // Alguns aparelhos não avisam do primeiro quadro: o cartaz sai de qualquer jeito.
        LaunchedEffect(control.ready) {
            if (control.ready) {
                delay(FIRST_FRAME_MS)
                control.showing = true
            }
        }
        if (!control.showing) Poster(item, viewModel)
        // A posição para a barra de tempo, e a tela acesa enquanto toca.
        val screen = LocalView.current
        DisposableEffect(control.playing) {
            screen.keepScreenOn = control.playing
            onDispose { screen.keepScreenOn = false }
        }
        LaunchedEffect(control.playing) {
            while (control.playing) {
                if (android.os.SystemClock.elapsedRealtime() > control.seekingUntil) {
                    runCatching { control.view?.currentPosition?.let { control.positionMs = it.toLong() } }
                }
                delay(200)
            }
        }
    } else {
        Poster(item, viewModel)
    }
    val error = control.error
    when {
        error != null -> Text(
            error,
            style = FgType.Body.copy(color = Color.White),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(32.dp).clip(FgShapes.Medium).background(Color(0xCC000000)).padding(16.dp),
        )
        control.started && !control.ready -> CircularProgressIndicator(color = FgColors.Amber, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
        else -> AnimatedVisibility(!control.playing || chrome, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Color(0x99000000))
                    .semantics { contentDescription = if (control.playing) "Pausar" else "Tocar" }
                    .fgControl(HelpIds.GALLERY_VIDEO) { control.toggle() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (control.playing) FgIcons.Pause else FgIcons.Play, null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    }
}

internal fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}
