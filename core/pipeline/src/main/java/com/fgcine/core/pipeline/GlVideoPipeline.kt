package com.fgcine.core.pipeline

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.Surface
import com.fgcine.core.pipeline.gl.EglScope
import com.fgcine.core.pipeline.gl.FrameBridge
import com.fgcine.core.pipeline.gl.GlProgram
import com.fgcine.core.pipeline.gl.GlTextures
import com.fgcine.core.pipeline.gl.RenderTarget
import com.fgcine.core.pipeline.gl.Screen
import com.fgcine.core.pipeline.gl.Shaders
import com.fgcine.core.pipeline.gl.Shaders.Feature
import com.fgcine.core.pipeline.gl.TargetPool
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumSet
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Uma foto feita na GPU: RGBA, da linha de cima para a de baixo, na orientação do sensor. */
class StillFrame(val width: Int, val height: Int, val pixels: ByteBuffer) {
    fun toBitmap(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        pixels.position(0)
        it.copyPixelsFromBuffer(pixels)
    }
}

/** Como os quadros de uma exposição longa se somam. */
enum class LightMode {
    /** Fica o ponto mais claro que já passou: rastros de luz e estrelas. */
    TRAILS,

    /** A média de tudo: água lisa, nuvens arrastadas. */
    SILK,
}

/**
 * O caminho dos quadros: câmera → textura → GPU → saídas (visor, codificador e fotos). Tudo que toca em OpenGL roda
 * em uma única thread. O que aparece sobre o visor (grade, avisos) é desenhado pela interface, fora daqui, e nunca
 * vai para o arquivo.
 */
class GlVideoPipeline {
    private val thread = HandlerThread("fg-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private lateinit var egl: EglScope
    private lateinit var screen: Screen
    private val pool = TargetPool()
    private val programs = HashMap<Set<Feature>, GlProgram>()
    private val effects = HashMap<String, GlProgram>()

    /** Uma entrada da câmera: textura, superfície e o tamanho que a câmera entrega nela. Chega pela textura ou pela ponte. */
    private class Input(val textureId: Int, val surface: Surface, val texture: SurfaceTexture? = null, val bridge: FrameBridge? = null) {
        var width = 0
        var height = 0
        var frames = 0L
    }

    /** A entrada do tamanho do arquivo. Sem gravar, só recebe quadros se não houver a do visor. */
    private var recordInput: Input? = null

    /** A comum, que serve a todas as câmeras. A outra é a ponte, feita para um formato só. */
    private var plainInput: Input? = null
    private var retired: Input? = null

    /** Entrada pequena só para o visor: sem gravar, a câmera não precisa produzir 4K. */
    private var viewInput: Input? = null
    private var current: Input? = null

    private var preview: EGLSurface? = null
    private var encoder: EGLSurface? = null

    /** A imagem limpa que vai para a TV: o que o visor mostra, sem as ferramentas de medir. */
    private var monitor: EGLSurface? = null
    private var monitorWidth = 0
    private var monitorHeight = 0
    private var monitorRotation = 0
    private var monitorMirror = false
    private var monitorMatrix = TextureMath.transform(0, false)
    private var monitorGapNs = 0L
    private var lastMonitorNs = 0L
    private var monitorAccepts: () -> Boolean = { false }

    private var encoderWidth = 0
    private var encoderHeight = 0
    private var encoderNotBeforeNs = 0L
    private var encoderWaitUntilNs = 0L
    private var selector: FrameSelector = FrameSelector.all()
    private var onEncoderFrame: ((Long) -> Unit)? = null

    private var lutTexture = 0
    private var lutSize = 0
    private lateinit var portrait: LivePortrait
    private lateinit var handover: LensHandover

    // ---------- o zoom ----------
    private val glide = ZoomGlide()

    /** O recorte que leva o zoom do quadro da câmera ao que se quer ver. */
    @Volatile var zoomCrop = 1f
        private set

    /** O zoom do quadro que está na tela, na régua do app. */
    private var frameZoom = 1f
    private var frameLens: String? = null
    private var lastFrameNs = 0L
    private var lastDrawnNs = 0L
    private var ticking = false
    private var tickedAtNs = 0L
    private var waitedForFacts = 0
    private var released = false
    private var gains: FloatArray? = null

    private var expectedFps = 0
    private var previewRotation = 0
    private var previewMirror = false
    private var cropS = 1f
    private var cropT = 1f
    private var previewMatrix = TextureMath.transform(0, false)
    private var fileMatrix = TextureMath.transform(0, false)
    private var previewCounter = 0
    private var lastHistogramNs = 0L
    private var fadeStartNs = 0L
    private var hasVeil = false

    private val thumbnailRequests = ArrayList<(Thumbnail) -> Unit>()
    private class SnapshotRequest(val width: Int, val height: Int, val onReady: (IntArray) -> Unit)
    private val snapshotRequests = ArrayList<SnapshotRequest>()
    private var stillRequest: ((StillFrame?) -> Unit)? = null
    private var stack: Stack? = null
    private var light: Light? = null

    /** Força do look (0 a 1). Vale para o visor e para o arquivo. */
    @Volatile var lutStrength = 1f

    /** A força do look só no visor, para comparar com a imagem sem ele; nulo é a mesma do arquivo. */
    @Volatile var viewLutStrength: Float? = null

    /** Realce de foco no visor: bordas nítidas ficam vermelhas. O arquivo não muda. */
    @Volatile var peaking = false

    /** Zebra no visor: listras onde a imagem estoura. O arquivo não muda. */
    @Volatile var zebra = false

    /** Grava em FG Flat (o "log" do app): o arquivo sai plano e sem look. */
    @Volatile var flatFile = false

    /** Com o FG Flat ligado, o visor mostra a imagem corrigida (verdadeiro) ou plana como no arquivo. */
    @Volatile var flatViewCorrected = true

    /** Recebe o histograma de brilho do visor (64 faixas) algumas vezes por segundo. */
    @Volatile var onHistogram: ((IntArray) -> Unit)? = null

    /** Recebe o brilho médio (0 a 1) da imagem pura da câmera: é como o app mede a luz no modo manual. */
    @Volatile var onBrightness: ((Float) -> Unit)? = null

    /** Quanto o fundo do retrato desfoca, de 0 a 1. */
    @Volatile var softness = 0.6f

    /** Quantos quartos de volta para a direita deixam em pé a cena que está no visor: o celular pode estar deitado. */
    @Volatile var portraitQuarters = 0

    /**
     * O que a câmera disse de cada quadro. Sem isto, o zoom é só o dela.
     */
    @Volatile var book: FrameBook? = null

    /**
     * A GPU completa o zoom que a câmera ainda não fez: a imagem anda a cada quadro da tela, e não aos degraus da câmera. Falso
     * quando o visor precisa mostrar exatamente o que a câmera entrega, porque a gravação vem direto dela.
     */
    @Volatile var fillsZoom = false

    /**
     * A partir deste zoom, a câmera pode trocar de lente sozinha. Cada quadro espera o que ela diz dele, e a última imagem fica
     * guardada para a troca não aparecer. Nulo se ela tem uma lente só.
     */
    @Volatile var watchLensFrom: Float? = null

    /** O zoom andou: o que se vê, o menor por que se vai passar logo, e se ele ainda está andando. Na thread da GPU. */
    @Volatile var onZoom: ((shown: Float, lowestSoon: Float, moving: Boolean) -> Unit)? = null

    /** O encaixe medido entre duas câmeras. Na thread da GPU. */
    @Volatile var onLensFit: ((LensFit) -> Unit)? = null

    /** Quantas vezes por segundo o recorte do retrato se renova. */
    val portraitRate: Float get() = if (::portrait.isInitialized) portrait.looksPerSecond else 0f

    /** Desenha 1 quadro do visor a cada N. O arquivo não muda: é só carga a menos na GPU. */
    @Volatile var previewDivisor = 1

    /** Com a tela apagada, o visor não é desenhado. */
    @Volatile var previewEnabled = true

    /** A gravação em pausa: a câmera e o visor continuam, o arquivo não. */
    @Volatile var encoderPaused = false

    /** Taxa real entregue pela câmera, sempre medida. */
    val inputMeter = FrameRateMeter()

    /** Última falha na GPU, para a tela avisar. */
    @Volatile var lastError: String? = null
        private set

    /** Chamado na thread da GPU quando o primeiro quadro de uma câmera recém-aberta aparece no visor. */
    @Volatile var onFirstFrame: (() -> Unit)? = null

    private fun <T> onGlThread(block: () -> T): T {
        val done = CountDownLatch(1)
        var value: Result<T>? = null
        handler.post {
            value = runCatching(block)
            done.countDown()
        }
        check(done.await(TIMEOUT_S, TimeUnit.SECONDS)) { "A GPU não respondeu." }
        return checkNotNull(value).getOrThrow()
    }

    fun start() = onGlThread {
        egl = EglScope()
        screen = Screen()
        portrait = LivePortrait(handler, screen)
        handover = LensHandover(screen) { handler.post(it) }.apply { onFit = { onLensFit?.invoke(it) } }
        plainInput = createInput()
        recordInput = plainInput
    }

    private fun createInput(): Input {
        val id = GlTextures.external()
        val texture = SurfaceTexture(id)
        val input = Input(id, Surface(texture), texture)
        texture.setOnFrameAvailableListener({ onFrame(input) }, handler)
        return input
    }

    // ---------- entradas ----------

    /**
     * Prepara a entrada do tamanho do arquivo e devolve a superfície que a câmera deve usar.
     * @param sensorClock pede a entrada que alcança tamanhos que a câmera não anuncia (ver [FrameBridge]); diz o carimbo do
     * último quadro, no relógio da câmera.
     */
    fun configureInput(width: Int, height: Int, fps: Int, sensorClock: (() -> Long)? = null): Surface = onGlThread {
        expectedFps = fps
        inputMeter.reset()
        egl.makeIdle()
        portrait.forget()
        closeRetired()
        retired = recordInput?.takeIf { it.bridge != null }
        recordInput = if (sensorClock == null) plainInput else createBridge(width, height, sensorClock)
        configure(checkNotNull(recordInput), width, height)
    }

    private fun createBridge(width: Int, height: Int, sensorClock: () -> Long): Input {
        val id = GlTextures.external()
        lateinit var input: Input
        val bridge = FrameBridge(egl.display, width, height, handler, sensorClock) { onBridgeFrame(input) }
        input = Input(id, bridge.surface, bridge = bridge)
        return input
    }

    /** A ponte de antes só fecha quando a câmera já não escreve nela. */
    fun closeOldBridge() {
        handler.post {
            runCatching {
                egl.makeIdle()
                closeRetired()
            }
        }
    }

    private fun closeRetired() {
        val old = retired ?: return
        retired = null
        if (current === old) current = null
        old.bridge?.close()
        GlTextures.delete(old.textureId)
    }

    /** Prepara a entrada pequena do visor, usada enquanto não grava. */
    fun configureViewInput(width: Int, height: Int): Surface = onGlThread {
        configure(viewInput ?: createInput().also { viewInput = it }, width, height)
    }

    private fun configure(input: Input, width: Int, height: Int): Surface {
        input.width = width
        input.height = height
        input.frames = 0
        awaitsNewCamera = false
        input.texture?.setDefaultBufferSize(width, height)
        return input.surface
    }

    /** A câmera trocou de fluxo (visor ou gravação): a taxa medida recomeça para não contar a troca como salto. */
    fun onStreamSwitched() {
        handler.post { inputMeter.reset() }
    }

    // ---------- visor ----------

    fun setPreview(surface: Surface?) = onGlThread {
        egl.destroy(preview)
        preview = null
        if (surface != null && surface.isValid) {
            preview = egl.window(surface)
            if (preview == null) lastError = "O visor não aceitou a imagem."
        }
        egl.makeIdle()
    }

    fun setPreviewTransform(rotationDegrees: Int, mirror: Boolean) = onGlThread {
        previewRotation = rotationDegrees
        previewMirror = mirror
        rebuildMatrices()
    }

    /**
     * Recorte central, igual no visor, no arquivo, nas miniaturas e no histograma: o que se vê é o que sai. Junta a
     * proporção escolhida e o zoom além do que a câmera alcança. 1 e 1 desligam.
     */
    fun setCrop(fractionS: Float, fractionT: Float) = handler.post {
        cropS = fractionS.coerceIn(0.02f, 1f)
        cropT = fractionT.coerceIn(0.02f, 1f)
        rebuildMatrices()
    }.let { }

    private fun rebuildMatrices() {
        val s = (cropS * zoomCrop).coerceIn(0.02f, 1f)
        val t = (cropT * zoomCrop).coerceIn(0.02f, 1f)
        val now = System.nanoTime()
        val aspect = current?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: 1f
        fun placed(matrix: FloatArray) = if (handover.covering) handover.place(matrix, aspect, frameZoom, now) else matrix
        previewMatrix = placed(TextureMath.transform(previewRotation, previewMirror, s, t))
        fileMatrix = placed(TextureMath.transform(0, false, s, t))
        monitorMatrix = placed(TextureMath.transform(monitorRotation, monitorMirror, s, t))
    }

    /** Leva o zoom até [zoom], na régua do app. */
    fun zoomTo(zoom: Float, how: ZoomMove) {
        handler.post {
            glide.go(zoom, how)
            if (how == ZoomMove.JUMP) lag.reset()
            if (how == ZoomMove.JUMP) onZoom?.invoke(glide.zoom, glide.zoom, false)
            tick()
        }
    }

    /** A cada quadro da tela, enquanto algo anda. */
    private fun tick() {
        if (ticking || !glide.moving && !handover.covering && !lag.catching) return
        ticking = true
        tickedAtNs = 0L
        Choreographer.getInstance().postFrameCallback(::onVsync)
    }

    private fun onVsync(atNs: Long) {
        ticking = false
        if (released) return
        val seconds = if (tickedAtNs == 0L) 1f / 60 else (atNs - tickedAtNs) / 1e9f
        tickedAtNs = atNs
        val wasMoving = glide.moving
        val shown = glide.advance(seconds)
        if (wasMoving) onZoom?.invoke(shown, glide.lowestWithin(CAMERA_LAG_S), glide.moving)
        timed("zoom") { runCatching { redraw() }.onFailure { fail(it) } }
        if (glide.moving || handover.covering || lag.catching) {
            ticking = true
            Choreographer.getInstance().postFrameCallback(::onVsync)
        }
    }

    /** O zoom andou entre um quadro da câmera e outro: o mesmo quadro, visto de mais perto ou de mais longe. */
    private fun redraw() {
        val surface = preview ?: return
        if (!previewEnabled) return
        if (handover.waiting) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            egl.makeCurrent(surface)
            val (width, height) = egl.size(surface)
            GLES30.glViewport(0, 0, width, height)
            val now = System.nanoTime()
            handover.cover(handover.visible(glide.zoom, now), now)
            egl.present(surface)
            return
        }
        val input = current?.takeIf { it.frames > 0 } ?: return
        // O retrato refaz muita coisa por quadro, e um quadro que acabou de sair já está certo.
        if (book == null || !fillsZoom || portrait.active || light != null || hasVeil || System.nanoTime() - lastDrawnNs < REDRAW_AFTER_NS) return
        aim()
        drawPreview(surface, input, lastFrameNs, blurred = false)
    }

    private val lag = ZoomLag()

    /** O zoom com que a imagem aparece agora. */
    private var shownZoom = 1f

    /** Acerta o recorte de agora para o quadro que está na mão. */
    private fun aim() {
        val now = System.nanoTime()
        shownZoom = when {
            book == null -> glide.zoom
            !fillsZoom -> maxOf(glide.zoom, frameZoom)
            handover.covering -> handover.visible(glide.zoom, now).also { lag.reset() }
            else -> lag.shown(glide.zoom, frameZoom, now)
        }
        zoomCrop = if (book == null || !fillsZoom) 1f else (frameZoom / shownZoom).coerceIn(0.02f, 1f)
        rebuildMatrices()
    }

    /** O que a câmera disse do quadro que chegou; se a lente mudou, começa a passagem. */
    private fun readFacts(input: Input, timestamp: Long) {
        val facts = book?.of(timestamp)
        if (facts != null) {
            val before = frameLens
            frameZoom = facts.zoom
            frameLens = facts.lens ?: before
            if (before != null && facts.lens != null && facts.lens != before && !handover.covering) {
                handover.changed(System.nanoTime())
                tick()
            }
        }
        aim()
        if (!handover.covering) return
        handover.arrived(frameZoom, cropS, cropT, ready = !portrait.active || portrait.settled, System.nanoTime()) {
            val k = (frameZoom / handover.compareZoom).coerceIn(0.02f, 1f)
            drawFrame(input, TextureMath.transform(0, false, (cropS * k).coerceAtMost(1f), (cropT * k).coerceAtMost(1f)), tools = false, file = false, grade = false, matched = false)
        }
        aim()
    }

    /** Guarda a imagem da tela, para o caso de a próxima vir de outra lente. */
    private fun keepImage(input: Input, blurred: Boolean) {
        val surface = preview ?: return
        val (width, height) = egl.size(surface)
        handover.keep(
            width, height, input.width * cropS / (input.height * cropT).coerceAtLeast(1f), shownZoom, System.nanoTime(),
            drawView = { drawFrame(input, previewMatrix, tools = false, file = false, softBackground = blurred) },
            drawRaw = { drawFrame(input, fileMatrix, tools = false, file = false, grade = false) },
        )
    }

    /** A câmera antiga está fechando, e a imagem da nova ainda não foi pedida. */
    private var awaitsNewCamera = false

    /**
     * Antes de trocar para outra lente traseira: a última imagem continua na tela, respondendo ao zoom, e a nova entra encaixada
     * nela.
     * @return falso se não há imagem para segurar.
     */
    fun holdForLens(): Boolean = onGlThread {
        if (handover.waiting) return@onGlThread true
        val input = current?.takeIf { it.frames > 0 && preview != null } ?: return@onGlThread false
        aim()
        keepImage(input, portrait.readyFor(lastFrameNs, softness))
        handover.begin(System.nanoTime())
        awaitsNewCamera = true
        frameLens = null
        tick()
        true
    }

    /**
     * Antes de trocar de câmera ou de modo: o visor fica com a última imagem, desfocada, e a próxima câmera entra
     * por cima dela aos poucos. Sem isso, a troca é uma piscada preta.
     */
    fun veil() = handler.post {
        runCatching {
            handover.cancel()
            val surface = preview ?: return@post
            val input = current?.takeIf { it.frames > 0 } ?: return@post
            val small = pool.get("veu", VEIL_WIDTH, VEIL_HEIGHT)
            val other = pool.get("veu2", VEIL_WIDTH, VEIL_HEIGHT)
            egl.makeIdle()
            small.bind()
            drawFrame(input, previewMatrix, tools = false, file = false, viewAsFile = false)
            soften(small, other, rounds = 3)
            hasVeil = true
            fadeStartNs = 0L
            showVeil(surface, 1f)
            egl.present(surface)
        }
    }.let { }

    private fun soften(target: RenderTarget, scratch: RenderTarget, rounds: Int) {
        val program = effect("suavizar", Shaders.SOFTEN)
        repeat(rounds) {
            scratch.bind()
            program.use().set("uTransform", IDENTITY)
            program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, target.texture)
            program.set("uStep", 1f / target.width, 0f)
            screen.draw()
            target.bind()
            program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, scratch.texture)
            program.set("uStep", 0f, 1f / target.height)
            screen.draw()
        }
    }

    private fun showVeil(surface: EGLSurface, alpha: Float) {
        val (width, height) = egl.size(surface)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        egl.makeCurrent(surface)
        GLES30.glViewport(0, 0, width, height)
        val program = effect("passagem", Shaders.FADE).use()
        program.set("uTransform", IDENTITY)
        program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, pool.get("veu", VEIL_WIDTH, VEIL_HEIGHT).texture)
        program.set("uAlpha", alpha)
        if (alpha < 1f) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        }
        screen.draw()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    // ---------- cor ----------

    /**
     * Troca o look: uma tabela 3D de cores (LUT) com [size]³ pontos em RGBA, vermelho variando mais rápido, como no
     * formato .cube. Nulo desliga. Vale para o visor e para o arquivo.
     */
    fun setLut(size: Int, rgba: ByteArray?) = onGlThread {
        egl.makeIdle()
        if (rgba == null || size < 2) {
            lutSize = 0
        } else {
            lutTexture = GlTextures.lut(size, rgba, lutTexture)
            lutSize = size
        }
    }

    /** Quanto multiplicar vermelho, verde e azul para o branco escolhido. Nulo desliga. */
    fun setWhiteBalance(rgb: FloatArray?) {
        handler.post { gains = rgb?.takeIf { values -> values.any { kotlin.math.abs(it - 1f) > 0.004f } } }
    }

    /** Liga o retrato: quem procura a pessoa na cena. Nulo desliga. */
    fun setPortrait(eyes: PortraitEyes?) {
        handler.post {
            runCatching {
                egl.makeIdle()
                portrait.use(eyes)
            }.onFailure { fail(it) }
        }
    }

    // ---------- gravação ----------

    /**
     * Liga ou desliga a saída para o codificador. Ao voltar, nenhum quadro novo vai mais para ele.
     * @param width e [height] o tamanho do arquivo, que pode ser um recorte do que a câmera entrega.
     * @param notBeforeNs só quadros captados a partir deste instante (relógio do sensor) vão para o arquivo: os que já
     * estavam a caminho quando a gravação foi pedida são de antes de o som começar.
     */
    fun setEncoder(
        surface: Surface?,
        width: Int = 0,
        height: Int = 0,
        notBeforeNs: Long = 0L,
        frames: FrameSelector = FrameSelector.all(),
        onFrame: ((Long) -> Unit)? = null,
    ) = onGlThread {
        egl.destroy(encoder)
        encoder = null
        encoderPaused = false
        selector = frames
        onEncoderFrame = onFrame
        encoderNotBeforeNs = notBeforeNs
        encoderWaitUntilNs = System.nanoTime() + ENCODER_WAIT_NS
        encoderWidth = width
        encoderHeight = height
        if (surface != null) encoder = checkNotNull(egl.window(surface, keepsAll = true)) { "O codificador não aceitou a imagem." }
        egl.makeIdle()
    }

    // ---------- monitor ----------

    /**
     * Liga uma terceira saída, para ver a imagem em outra tela: igual ao visor (look, retrato, recorte), sem realce de
     * foco nem zebra, e já em pé. Ela é a última da fila: se quem recebe se atrasa, o quadro dela é pulado e nem o arquivo
     * nem o visor sentem.
     * @param rotationDegrees quanto girar a imagem do sensor, no sentido do relógio, para ela ficar em pé.
     * @param accepts chamado antes de cada quadro: falso pula este.
     * @return falso se a superfície não serviu.
     */
    fun setMonitor(surface: Surface?, width: Int = 0, height: Int = 0, rotationDegrees: Int = 0, mirror: Boolean = false, fps: Int = 30, accepts: () -> Boolean = { true }): Boolean = onGlThread {
        egl.destroy(monitor)
        monitor = surface?.let { egl.window(it) }
        monitorWidth = width
        monitorHeight = height
        monitorAccepts = accepts
        // Um quarto de quadro de folga: o carimbo da câmera nunca cai exatamente na conta.
        monitorGapNs = 750_000_000L / fps.coerceAtLeast(1)
        lastMonitorNs = 0L
        turnMonitor(rotationDegrees, mirror)
        egl.makeIdle()
        if (surface == null) pool.drop("tv")
        surface == null || monitor != null
    }

    /** O celular girou sem mudar de forma (de um lado deitado para o outro), ou a pessoa pediu a imagem espelhada. */
    fun setMonitorTransform(rotationDegrees: Int, mirror: Boolean) = handler.post { turnMonitor(rotationDegrees, mirror) }.let { }

    private fun turnMonitor(rotationDegrees: Int, mirror: Boolean) {
        monitorRotation = rotationDegrees
        monitorMirror = mirror
        rebuildMatrices()
    }

    /**
     * Pede uma miniatura do próximo quadro, como vai para o arquivo. É a referência para conferir depois se o arquivo
     * gravado mostra a mesma cena. A resposta chega na thread da GPU.
     */
    fun requestThumbnail(onReady: (Thumbnail) -> Unit) {
        handler.post { thumbnailRequests += onReady }
    }

    /**
     * Pede uma imagem pequena do próximo quadro do visor, na orientação da tela e sem look: é dela que saem as
     * miniaturas dos looks. Chega como ARGB, linha a linha de cima para baixo, na thread da GPU.
     */
    fun requestSnapshot(width: Int, height: Int, onReady: (IntArray) -> Unit) {
        handler.post { snapshotRequests += SnapshotRequest(width, height, onReady) }
    }

    /** Pede uma foto do próximo quadro, como vai para o arquivo, no tamanho dele: é a foto durante o vídeo. */
    fun requestStill(onReady: (StillFrame?) -> Unit) {
        handler.post {
            stillRequest?.invoke(null)
            stillRequest = onReady
        }
    }

    // ---------- foto noturna e luz longa ----------

    private class Stack(val count: Int, val lift: Float, val accepts: (Long) -> Boolean, val onProgress: (Int) -> Unit, val onDone: (StillFrame?) -> Unit) {
        var taken = 0
        var aligner: FrameAligner? = null
        val startedAt = System.nanoTime()
    }

    /**
     * Junta [count] quadros do fluxo grande numa foto só, alinhando o tremor da mão. O ruído cai com a raiz da
     * quantidade: 9 quadros deixam um terço dele.
     * @param lift quanto levantar as sombras.
     * @param accepts diz, pelo carimbo, se o quadro já é com a exposição da foto.
     */
    fun stack(count: Int, lift: Float, accepts: (Long) -> Boolean, onProgress: (Int) -> Unit, onDone: (StillFrame?) -> Unit) {
        handler.post {
            stack?.onDone?.invoke(null)
            stack = Stack(count, lift, accepts, onProgress, onDone)
        }
    }

    fun cancelStack() {
        handler.post {
            stack?.onDone?.invoke(null)
            stack = null
            pool.drop("pilha", "referencia")
        }
    }

    private class Light(val mode: LightMode) {
        var frames = 0
    }

    /** Começa a somar luz. O visor passa a mostrar a foto se formando. */
    fun startLight(mode: LightMode) {
        handler.post { light = Light(mode) }
    }

    /** Termina e entrega a foto. */
    fun finishLight(onDone: (StillFrame?) -> Unit) {
        handler.post {
            val active = light
            light = null
            val frame = if (active == null || active.frames == 0) null else runCatching { lightFrame(active) }.onFailure { fail(it) }.getOrNull()
            pool.drop("luz", "luz_pronta")
            onDone(frame)
        }
    }

    // ---------- cada quadro ----------

    private fun onFrame(input: Input) {
        val texture = input.texture ?: return
        if (mustWaitForFacts()) {
            handler.postDelayed({ onFrame(input) }, FACTS_POLL_MS)
            return
        }
        try {
            texture.updateTexImage()
        } catch (t: Throwable) {
            fail(t)
            return
        }
        handle(input, texture.timestamp)
    }

    /**
     * Onde a câmera pode trocar de lente, um quadro só é mostrado depois que ela diz de qual lente ele veio: sem isso, o primeiro
     * da lente nova apareceria fora do lugar. Quase sempre o aviso chega antes da imagem.
     */
    private fun mustWaitForFacts(): Boolean {
        val from = watchLensFrom
        val known = book
        if (from == null || known == null || frameZoom < from && glide.zoom < from || waitedForFacts >= FACTS_POLLS || known.knowsAfter(lastFrameNs)) {
            waitedForFacts = 0
            return false
        }
        waitedForFacts++
        return true
    }

    private fun onBridgeFrame(input: Input) {
        val bridge = input.bridge ?: return
        // Uma ponte já trocada pode ter um último quadro na fila.
        if (input !== recordInput) return
        val timestamp = try {
            egl.makeIdle()
            bridge.next(input.textureId)
        } catch (t: Throwable) {
            fail(t)
            null
        }
        if (timestamp != null) handle(input, timestamp)
        bridge.drawn()
    }

    private fun handle(input: Input, timestamp: Long) {
        // A câmera antiga ainda entrega um ou dois quadros depois que a troca começou: não são da lente nova.
        if (awaitsNewCamera) return
        try {
            val first = input.frames == 0L
            input.frames++
            current = input
            inputMeter.add(timestamp, expectedFps)
            timed("troca de lente") { readFacts(input, timestamp) }
            lastFrameNs = timestamp
            if (thumbnailRequests.isNotEmpty()) answerThumbnails(input, timestamp)
            // O arquivo vem primeiro: se o visor atrasar, a gravação não sente. Só quadros do fluxo grande vão para ele.
            if (input === recordInput) toEncoder(input, timestamp)
            stillRequest?.let { answer ->
                stillRequest = null
                answer(runCatching { still(input) }.onFailure { fail(it) }.getOrNull())
            }
            stack?.let { addToStack(it, input, timestamp) }
            light?.let { addLight(it, input) }
            if (portrait.active) timed("retrato") { preparePortrait(input, timestamp) }
            timed("visor") { toPreview(input, first, timestamp) }
            answerSnapshots(input)
            toMonitor(input, timestamp)
            measure(input, timestamp)
            timed("ensaio") { warmUp(input) }
        } catch (t: Throwable) {
            fail(t)
        }
    }

    private fun fail(t: Throwable) {
        lastError = t.message ?: t.javaClass.simpleName
    }

    private fun toEncoder(input: Input, timestamp: Long) {
        val surface = encoder ?: return
        if (encoderPaused) return
        if (timestamp < encoderNotBeforeNs) {
            // A espera é de poucos quadros. Um quadro muito distante do som é de uma câmera com outro relógio: esperar por
            // ela não adiantaria.
            if (encoderNotBeforeNs - timestamp < CLOCKS_APART_NS && System.nanoTime() < encoderWaitUntilNs) return
            encoderNotBeforeNs = 0L
        }
        val stamp = selector.stampFor(timestamp)
        if (stamp == FrameSelector.SKIP) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        egl.makeCurrent(surface)
        GLES30.glViewport(0, 0, encoderWidth, encoderHeight)
        drawFrame(input, fileMatrix, tools = false, file = true)
        egl.present(surface, stamp)
        onEncoderFrame?.invoke(stamp)
    }

    private fun toPreview(input: Input, first: Boolean, timestamp: Long) {
        val surface = preview ?: return
        if (first) {
            if (hasVeil) fadeStartNs = System.nanoTime()
            onFirstFrame?.invoke()
        }
        previewCounter++
        if (!previewEnabled || previewCounter % previewDivisor.coerceAtLeast(1) != 0) return
        val blurred = portrait.readyFor(timestamp, softness)
        // Perto de uma troca de lente que a câmera faz sozinha, a última imagem fica sempre à mão.
        val watched = watchLensFrom
        val watching = watched != null && book != null && frameZoom >= watched && light == null && !handover.covering
        if (watching) keepImage(input, blurred)
        drawPreview(surface, input, timestamp, blurred)
    }

    private fun drawPreview(surface: EGLSurface, input: Input, timestamp: Long, blurred: Boolean) {
        val accumulated = light?.takeIf { it.frames > 0 }?.let { lightView(it) }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        egl.makeCurrent(surface)
        val (width, height) = egl.size(surface)
        GLES30.glViewport(0, 0, width, height)
        if (accumulated != null) {
            drawTexture(accumulated, previewMatrix)
        } else {
            drawFrame(input, previewMatrix, tools = true, file = false, softBackground = blurred)
        }
        if (handover.covering) {
            val now = System.nanoTime()
            handover.cover(handover.visible(glide.zoom, now), now)
        } else if (hasVeil) {
            val progress = if (fadeStartNs == 0L) 0f else (System.nanoTime() - fadeStartNs) / FADE_NS.toFloat()
            if (progress >= 1f) hasVeil = false else showVeil(surface, 1f - progress)
        }
        egl.present(surface)
        lastDrawnNs = System.nanoTime()
    }

    private fun toMonitor(input: Input, timestamp: Long) {
        val surface = monitor ?: return
        if (timestamp - lastMonitorNs in 0 until monitorGapNs || !monitorAccepts()) return
        lastMonitorNs = timestamp
        val accumulated = light?.takeIf { it.frames > 0 }?.let { lightView(it) }
        // O fundo do retrato é calculado com a imagem como está no visor: ela é montada assim e só depois girada.
        val blurred = if (accumulated == null && portrait.readyFor(timestamp, softness)) {
            pool.get("tv", MONITOR_PORTRAIT_WIDTH, MONITOR_PORTRAIT_HEIGHT).also {
                it.bind()
                drawFrame(input, previewMatrix, tools = false, file = false, softBackground = true)
            }
        } else {
            null
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        egl.makeCurrent(surface)
        GLES30.glViewport(0, 0, monitorWidth, monitorHeight)
        when {
            accumulated != null -> drawTexture(accumulated, monitorMatrix)
            blurred != null -> {
                val program = effect("passagem", Shaders.FADE).use()
                program.set("uTransform", TextureMath.between(monitorMatrix, previewMatrix))
                program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, blurred.texture)
                program.set("uAlpha", 1f)
                screen.draw()
            }
            else -> drawFrame(input, monitorMatrix, tools = false, file = false)
        }
        egl.present(surface, timestamp)
    }

    /**
     * Desenha o quadro da câmera no alvo atual.
     * @param tools realce de foco e zebra, que só existem no visor.
     * @param file como vai para o arquivo: com o FG Flat, se ligado.
     */
    private fun drawFrame(
        input: Input,
        matrix: FloatArray,
        tools: Boolean,
        file: Boolean,
        softBackground: Boolean = false,
        grade: Boolean = true,
        viewAsFile: Boolean = !file && flatFile && !flatViewCorrected,
        matched: Boolean = true,
        rehearsal: Boolean = false,
    ) {
        val balance = if (rehearsal) PLAIN else matching(gains, if (matched && handover.covering) handover.colorNow(System.nanoTime()) else null)
        val features = featuresFor(tools, file, softBackground, grade, viewAsFile, balance != null)
        val withLut = Feature.LUT in features
        val program = frameProgram(features).use()
        program.set("uTransform", matrix)
        program.texture("uTex", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input.textureId)
        if (Feature.PEAKING in features) program.set("uTexel", 1f / input.width.coerceAtLeast(1), 1f / input.height.coerceAtLeast(1))
        if (balance != null) program.set("uGain", balance[0], balance[1], balance[2])
        if (withLut) {
            program.texture("uLut", 1, GLES30.GL_TEXTURE_3D, lutTexture)
            program.set("uLutStrength", strengthFor(tools).coerceIn(0f, 1f))
            program.set("uLutSize", lutSize.toFloat())
        }
        if (softBackground) {
            portrait.give(program, 2)
        }
        screen.draw()
    }

    /** O branco escolhido e a cor da passagem entre lentes, numa conta só. */
    private fun strengthFor(tools: Boolean): Float = (if (tools) viewLutStrength else null) ?: lutStrength

    private fun featuresFor(tools: Boolean, file: Boolean, softBackground: Boolean, grade: Boolean, viewAsFile: Boolean, balanced: Boolean): EnumSet<Feature> {
        val features = EnumSet.of(Feature.CAMERA)
        if (balanced) features += Feature.BALANCE
        // Com o FG Flat ligado o arquivo sai sem look, e o visor também: o look é escolha para depois, na edição.
        if (grade && !flatFile && lutSize > 1 && strengthFor(tools) > 0.001f) features += Feature.LUT
        if (grade && flatFile && (file || viewAsFile)) features += Feature.FLAT
        if (tools && peaking) features += Feature.PEAKING
        if (tools && zebra) features += Feature.ZEBRA
        if (softBackground) features += Feature.SOFT_BACKGROUND
        return features
    }

    private fun frameProgram(features: EnumSet<Feature>): GlProgram = programs.getOrPut(features) { GlProgram(Shaders.VERTEX, Shaders.frame(features)) }

    /**
     * Ensaia a próxima troca de lente num alvo escondido, um passo por vez e com a imagem parada. A primeira vez que a GPU usa um
     * programa leva dezenas de milésimos de segundo: no meio da troca, seria um tranco bem na hora em que ela tem de ser invisível.
     */
    private fun warmUp(input: Input) {
        if (book == null || input.frames % WARM_EVERY != 0L || glide.moving || handover.covering) return
        if (handover.rehearse()) return
        val soft = portrait.active
        val ready = !soft || portrait.readyFor(lastFrameNs, softness)
        fun step(tools: Boolean, file: Boolean, softBackground: Boolean, grade: Boolean, balanced: Boolean): Boolean {
            val features = featuresFor(tools, file, softBackground, grade, viewAsFile = !file && flatFile && !flatViewCorrected, balanced)
            if (softBackground && !ready || !rehearsed.add(features)) return false
            pool.get("ensaio", 16, 16).bind()
            drawFrame(input, previewMatrix, tools, file, softBackground, grade, matched = false, rehearsal = balanced)
            // Só a leitura garante que a GPU desenhou mesmo.
            pool.get("ensaio", 16, 16).read()
            return true
        }
        val tinted = gains != null
        val busy = step(tools = true, file = false, softBackground = soft, grade = true, balanced = true) ||
            step(tools = false, file = false, softBackground = false, grade = false, balanced = tinted) ||
            step(tools = false, file = false, softBackground = soft, grade = true, balanced = tinted) ||
            step(tools = false, file = true, softBackground = false, grade = true, balanced = true)
        lensReady = !busy && ready && handover.practiced
    }

    private val rehearsed = HashSet<Set<Feature>>()

    /** Tudo o que a próxima troca de lente usa já foi ensaiado. */
    @Volatile var lensReady = false
        private set

    /** Os momentos em que a imagem do visor travou, com o que estava sendo feito: para o diagnóstico. */
    val stalls = ConcurrentLinkedQueue<String>()

    private inline fun timed(what: String, block: () -> Unit) {
        val since = System.nanoTime()
        block()
        val ms = (System.nanoTime() - since) / 1_000_000
        if (ms < STALL_MS) return
        stalls += "$what $ms ms"
        while (stalls.size > 40) stalls.poll()
    }

    private fun matching(a: FloatArray?, b: FloatArray?): FloatArray? = when {
        a == null -> b
        b == null -> a
        else -> FloatArray(3) { a[it] * b[it] }
    }

    /** Uma imagem já pronta, com o mesmo look do visor. */
    private fun drawTexture(texture: Int, matrix: FloatArray) {
        val features = EnumSet.noneOf(Feature::class.java)
        val withLut = !flatFile && lutSize > 1 && lutStrength > 0.001f
        if (withLut) features += Feature.LUT
        val program = programs.getOrPut(features) { GlProgram(Shaders.VERTEX, Shaders.frame(features)) }.use()
        program.set("uTransform", matrix)
        program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, texture)
        if (withLut) {
            program.texture("uLut", 1, GLES30.GL_TEXTURE_3D, lutTexture)
            program.set("uLutStrength", lutStrength.coerceIn(0f, 1f))
            program.set("uLutSize", lutSize.toFloat())
        }
        screen.draw()
    }

    private fun effect(name: String, fragment: String): GlProgram = effects.getOrPut(name) { GlProgram(Shaders.VERTEX, fragment) }

    // ---------- medidas ----------

    /** Desenha o quadro num alvo pequeno e tira a média por blocos: uma miniatura sem serrilhado. */
    private fun answerThumbnails(input: Input, timestamp: Long) {
        val n = FrameSimilarity.SIZE
        val side = n * THUMB_BLOCK
        val target = pool.get("miniatura", side, side)
        target.bind()
        drawFrame(input, fileMatrix, tools = false, file = true)
        val pixels = target.read()
        val luma = FloatArray(n * n)
        for (y in 0 until side) for (x in 0 until side) luma[(y / THUMB_BLOCK) * n + x / THUMB_BLOCK] += luma(pixels, (y * side + x) * 4)
        val cell = (THUMB_BLOCK * THUMB_BLOCK).toFloat()
        for (i in luma.indices) luma[i] /= cell
        val thumbnail = Thumbnail(timestamp, n, luma)
        val waiting = thumbnailRequests.toList()
        thumbnailRequests.clear()
        waiting.forEach { runCatching { it(thumbnail) } }
    }

    private fun luma(pixels: ByteBuffer, at: Int): Float =
        0.2126f * (pixels.get(at).toInt() and 0xFF) + 0.7152f * (pixels.get(at + 1).toInt() and 0xFF) + 0.0722f * (pixels.get(at + 2).toInt() and 0xFF)

    private fun answerSnapshots(input: Input) {
        if (snapshotRequests.isEmpty()) return
        val waiting = snapshotRequests.toList()
        snapshotRequests.clear()
        for (request in waiting) {
            runCatching {
                val target = pool.get("amostra", request.width, request.height)
                target.bind()
                drawFrame(input, previewMatrix, tools = false, file = false, grade = false)
                val pixels = target.read()
                // A GPU lê de baixo para cima; a imagem sai de cima para baixo.
                val out = IntArray(request.width * request.height)
                for (y in 0 until request.height) {
                    val row = (request.height - 1 - y) * request.width
                    for (x in 0 until request.width) {
                        val i = (row + x) * 4
                        out[y * request.width + x] = (0xFF shl 24) or ((pixels.get(i).toInt() and 0xFF) shl 16) or
                            ((pixels.get(i + 1).toInt() and 0xFF) shl 8) or (pixels.get(i + 2).toInt() and 0xFF)
                    }
                }
                request.onReady(out)
            }
        }
    }

    /** Histograma e brilho médio. Ler pixels faz a GPU esperar: acontece poucas vezes por segundo, pelo relógio. */
    private fun measure(input: Input, timestamp: Long) {
        val histogram = onHistogram
        val brightness = onBrightness
        if (histogram == null && brightness == null) return
        val interval = if (brightness != null) BRIGHTNESS_INTERVAL_NS else HISTOGRAM_INTERVAL_NS
        if (timestamp - lastHistogramNs in 0 until interval) return
        lastHistogramNs = timestamp
        val side = HISTOGRAM_SIDE
        val target = pool.get("histograma", side, side)
        if (brightness != null) {
            target.bind()
            drawFrame(input, fileMatrix, tools = false, file = false, grade = false)
            val pixels = target.read()
            var sum = 0f
            for (i in 0 until side * side) sum += luma(pixels, i * 4)
            brightness(sum / (side * side) / 255f)
        }
        if (histogram != null) {
            target.bind()
            drawFrame(input, fileMatrix, tools = false, file = true)
            val pixels = target.read()
            val bins = IntArray(HISTOGRAM_BINS)
            for (i in 0 until side * side) bins[luma(pixels, i * 4).toInt().coerceIn(0, 255) * HISTOGRAM_BINS / 256]++
            histogram(bins)
        }
    }

    // ---------- retrato ----------

    private fun preparePortrait(input: Input, timestamp: Long) {
        val (width, height) = preview?.let { egl.size(it) } ?: (MONITOR_PORTRAIT_WIDTH to MONITOR_PORTRAIT_HEIGHT)
        portrait.frame(timestamp, width.toFloat() / height.coerceAtLeast(1), softness, portraitQuarters) {
            drawFrame(input, previewMatrix, tools = false, file = false, grade = false)
        }
    }

    // ---------- fotos da GPU ----------

    /** O tamanho da foto: o do arquivo, se está gravando; senão, o recorte do que a câmera entrega. */
    private fun stillSize(input: Input): Pair<Int, Int> =
        if (encoderWidth > 0 && encoder != null) encoderWidth to encoderHeight else croppedSize(input)

    private fun croppedSize(input: Input): Pair<Int, Int> =
        ((input.width * cropS * zoomCrop).toInt() / 2 * 2).coerceAtLeast(2) to ((input.height * cropT * zoomCrop).toInt() / 2 * 2).coerceAtLeast(2)

    private fun still(input: Input): StillFrame {
        val (width, height) = stillSize(input)
        val target = RenderTarget(width, height)
        try {
            target.bind()
            drawFrame(input, TextureMath.upsideDown(fileMatrix), tools = false, file = true)
            return StillFrame(width, height, target.read())
        } finally {
            target.release()
        }
    }

    private fun small(input: Input): GrayImage {
        val height = (STACK_SMALL_WIDTH * input.height / input.width.coerceAtLeast(1)) / 2 * 2
        val target = pool.get("pequena", STACK_SMALL_WIDTH, height)
        target.bind()
        val program = effect("reduzir", Shaders.SHRINK).use()
        program.set("uTransform", IDENTITY)
        program.texture("uTex", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input.textureId)
        program.set("uCell", 1f / STACK_SMALL_WIDTH, 1f / height)
        screen.draw()
        val pixels = target.read()
        return GrayImage(STACK_SMALL_WIDTH, height, FloatArray(STACK_SMALL_WIDTH * height) { (pixels.get(it * 4).toInt() and 0xFF).toFloat() })
    }

    private fun addToStack(active: Stack, input: Input, timestamp: Long) {
        // Só o fluxo grande serve; e uma câmera que não entregou a exposição pedida não segura a foto para sempre.
        if (input !== recordInput && viewInput != null) return
        if (!active.accepts(timestamp) && System.nanoTime() - active.startedAt < STACK_PATIENCE_NS) return
        val small = small(input)
        val pile = pool.get("pilha", input.width, input.height, GLES30.GL_RGBA16F)
        val reference = pool.get("referencia", input.width, input.height)
        val shift = if (active.taken == 0) {
            active.aligner = FrameAligner(small)
            pile.clear()
            reference.bind()
            drawFrame(input, IDENTITY, tools = false, file = false, grade = false)
            FrameShift.NONE
        } else {
            checkNotNull(active.aligner).shiftOf(small)
        }
        pile.bind()
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        val program = effect("empilhar", Shaders.STACK).use()
        program.set("uTransform", IDENTITY)
        program.texture("uTex", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input.textureId)
        program.texture("uReference", 1, GLES30.GL_TEXTURE_2D, reference.texture)
        program.set("uTexel", 1f / input.width, 1f / input.height)
        program.set("uMove", shift.dx, shift.dy, shift.turn, input.width.toFloat() / input.height)
        program.set("uFirst", if (active.taken == 0) 1f else 0f)
        screen.draw()
        GLES30.glDisable(GLES30.GL_BLEND)
        active.taken++
        active.onProgress(active.taken)
        if (active.taken < active.count) return
        stack = null
        val frame = runCatching { finishStack(input, pile, active.lift) }.onFailure { fail(it) }.getOrNull()
        pool.drop("pilha", "referencia")
        active.onDone(frame)
    }

    private fun finishStack(input: Input, pile: RenderTarget, lift: Float): StillFrame {
        val (width, height) = croppedSize(input)
        val target = RenderTarget(width, height)
        try {
            target.bind()
            val program = effect("revelar", Shaders.STACK_FINISH).use()
            program.set("uTransform", TextureMath.upsideDown(fileMatrix))
            program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, pile.texture)
            program.set("uTexel", 1f / pile.width, 1f / pile.height)
            program.set("uLift", lift)
            screen.draw()
            return StillFrame(width, height, target.read())
        } finally {
            target.release()
        }
    }

    private fun addLight(active: Light, input: Input) {
        if (input !== recordInput && viewInput != null) return
        val silk = active.mode == LightMode.SILK
        val pile = pool.get("luz", input.width, input.height, if (silk) GLES30.GL_RGBA16F else GLES30.GL_RGBA8)
        if (active.frames == 0) pile.clear()
        pile.bind()
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(if (silk) GLES30.GL_FUNC_ADD else GLES30.GL_MAX)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        drawFrame(input, IDENTITY, tools = false, file = false, grade = false)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        active.frames++
    }

    /** A luz somada até agora, pronta para mostrar. */
    private fun lightView(active: Light): Int {
        val pile = pool.get("luz", currentWidth(), currentHeight(), if (active.mode == LightMode.SILK) GLES30.GL_RGBA16F else GLES30.GL_RGBA8)
        if (active.mode == LightMode.TRAILS) return pile.texture
        val view = pool.get("luz_pronta", LIGHT_VIEW_WIDTH, LIGHT_VIEW_WIDTH * pile.height / pile.width)
        view.bind()
        val program = effect("media", Shaders.AVERAGE).use()
        program.set("uTransform", IDENTITY)
        program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, pile.texture)
        screen.draw()
        return view.texture
    }

    private fun currentWidth() = checkNotNull(recordInput).width

    private fun currentHeight() = checkNotNull(recordInput).height

    private fun lightFrame(active: Light): StillFrame {
        val input = checkNotNull(recordInput)
        egl.makeIdle()
        val pile = pool.get("luz", input.width, input.height, if (active.mode == LightMode.SILK) GLES30.GL_RGBA16F else GLES30.GL_RGBA8)
        val (width, height) = croppedSize(input)
        val target = RenderTarget(width, height)
        try {
            target.bind()
            val program = effect("media", Shaders.AVERAGE).use()
            program.set("uTransform", TextureMath.upsideDown(fileMatrix))
            program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, pile.texture)
            screen.draw()
            return StillFrame(width, height, target.read())
        } finally {
            target.release()
        }
    }

    // ---------- fim ----------

    fun release() {
        runCatching {
            onGlThread {
                released = true
                stack?.onDone?.invoke(null)
                stack = null
                stillRequest?.invoke(null)
                stillRequest = null
                egl.destroy(preview)
                egl.destroy(encoder)
                egl.destroy(monitor)
                egl.makeIdle()
                programs.values.forEach { it.release() }
                effects.values.forEach { it.release() }
                pool.release()
                GlTextures.delete(lutTexture)
                portrait.release()
                handover.release()
                closeRetired()
                listOfNotNull(plainInput, viewInput, recordInput.takeIf { it !== plainInput }).forEach { input ->
                    input.bridge?.close()
                    input.texture?.let { texture ->
                        texture.setOnFrameAvailableListener(null)
                        input.surface.release()
                        texture.release()
                    }
                    GlTextures.delete(input.textureId)
                }
                screen.release()
                egl.release()
            }
        }
        thread.quitSafely()
    }

    companion object {
        /** Do pedido à imagem, a câmera leva uns cinco quadros. */
        private const val CAMERA_LAG_S = 0.18f

        /** De quantos em quantos quadros um programa da GPU pode ser preparado. */
        private const val WARM_EVERY = 6L
        private const val STALL_MS = 60L
        private val PLAIN = floatArrayOf(1f, 1f, 1f)

        /** Um quadro da câmera que saiu há menos que isto ainda vale para esta passada da tela. */
        private const val REDRAW_AFTER_NS = 11_000_000L
        private const val FACTS_POLL_MS = 3L
        private const val FACTS_POLLS = 9
        private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        private const val THUMB_BLOCK = 8

        /** Quanto a gravação espera, no máximo, pelo primeiro quadro captado depois de o som começar. */
        private const val ENCODER_WAIT_NS = 2_500_000_000L
        private const val CLOCKS_APART_NS = 2_000_000_000L
        private const val HISTOGRAM_SIDE = 64
        private const val HISTOGRAM_BINS = 64
        private const val HISTOGRAM_INTERVAL_NS = 200_000_000L
        private const val BRIGHTNESS_INTERVAL_NS = 120_000_000L
        private const val STACK_SMALL_WIDTH = 320
        private const val STACK_PATIENCE_NS = 1_500_000_000L
        private const val LIGHT_VIEW_WIDTH = 1_440
        private const val VEIL_WIDTH = 72
        private const val VEIL_HEIGHT = 128
        private const val MONITOR_PORTRAIT_WIDTH = 1_080
        private const val MONITOR_PORTRAIT_HEIGHT = 1_440
        private const val FADE_NS = 220_000_000L
        private const val TIMEOUT_S = 4L
    }
}
