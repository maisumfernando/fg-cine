package com.fgcine.core.pipeline

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * O caminho dos quadros da seção 4.3: câmera → textura OES → GPU → saídas (visor e codificador).
 * Na Fase 1 a GPU só repassa a imagem. A cor entra na Fase 3, sem mudar este caminho.
 *
 * Tudo que toca em OpenGL roda em uma única thread. Quadros do visor e do arquivo nunca se misturam:
 * o que aparece sobre o visor é desenhado pela interface, fora daqui.
 */
class GlVideoPipeline {
    private val thread = HandlerThread("fg-gl").apply { start() }
    private val handler = Handler(thread.looper)

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var idleSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    /** Uma entrada da câmera: textura, superfície e o tamanho que a câmera entrega nela. */
    private class Input(val textureId: Int, val texture: SurfaceTexture, val surface: Surface) {
        var width = 0
        var height = 0
    }

    /** A entrada do tamanho do arquivo. Sem gravar, só recebe quadros se não houver a do visor. */
    private var recordInput: Input? = null

    /** Entrada pequena só para o visor: sem gravar, a câmera não precisa produzir 4K. */
    private var viewInput: Input? = null

    /** A entrada do quadro sendo desenhado agora. */
    private var current: Input? = null
    private var program = 0
    private var matrixLocation = 0
    private var lutLocation = 0
    private var lutOnLocation = 0
    private var lutStrengthLocation = 0
    private var lutSizeLocation = 0
    private var peakingLocation = 0
    private var zebraLocation = 0
    private var flatLocation = 0
    private var texelLocation = 0
    private var lutTexture = 0
    private var lutSize = 0
    private var histFbo = 0
    private var histTexture = 0
    private var frameCounter = 0
    private var lastHistogramNs = 0L

    /** Força do look (0 a 1). Vale para o visor e para o arquivo. */
    @Volatile var lutStrength = 1f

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

    private var inputWidth = 0
    private var inputHeight = 0
    private var expectedFps = 0
    private var previewMatrix = TextureMath.transform(0, false)
    private var encoderMatrix = TextureMath.transform(0, false)
    private var previewRotation = 0
    private var previewMirror = false
    private var cropS = 1f
    private var cropT = 1f
    private var encoderWidth = 0
    private var encoderHeight = 0
    private var onEncoderFrame: ((Long) -> Unit)? = null
    private var encoderNotBeforeNs = 0L
    private var previewCounter = 0
    private var thumbFbo = 0
    private var thumbTexture = 0
    private val thumbnailRequests = ArrayList<(Thumbnail) -> Unit>()
    private class SnapshotRequest(val width: Int, val height: Int, val onReady: (IntArray) -> Unit)
    private val snapshotRequests = ArrayList<SnapshotRequest>()
    private var snapFbo = 0
    private var snapTexture = 0
    private var snapWidth = 0
    private var snapHeight = 0

    /** Desenha 1 quadro do visor a cada N. O arquivo não muda: é só carga a menos na GPU. */
    @Volatile var previewDivisor = 1

    /** Com a tela apagada, o visor não é desenhado. */
    @Volatile var previewEnabled = true

    /** Taxa real entregue pela câmera, sempre medida. */
    val inputMeter = FrameRateMeter()

    /** Última falha na GPU, para a tela avisar. */
    @Volatile var lastError: String? = null
        private set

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
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize falhou" }
        config = chooseConfig()
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext falhou" }
        idleSurface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)) { "eglMakeCurrent falhou" }

        buildProgram()
        recordInput = createInput()
    }

    private fun createInput(): Input {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val st = SurfaceTexture(id)
        val input = Input(id, st, Surface(st))
        st.setOnFrameAvailableListener({ onFrame(input) }, handler)
        return input
    }

    /** Prepara a entrada do tamanho do arquivo e devolve a superfície que a câmera deve usar. */
    fun configureInput(width: Int, height: Int, fps: Int): Surface = onGlThread {
        inputWidth = width
        inputHeight = height
        expectedFps = fps
        inputMeter.reset()
        val input = checkNotNull(recordInput)
        input.width = width
        input.height = height
        input.texture.setDefaultBufferSize(width, height)
        input.surface
    }

    /**
     * Prepara a entrada pequena do visor, usada enquanto não grava. Zero desliga.
     * @return a superfície para a câmera, ou nulo se desligada.
     */
    fun configureViewInput(width: Int, height: Int): Surface? = onGlThread {
        if (width <= 0 || height <= 0) return@onGlThread null
        val input = viewInput ?: createInput().also { viewInput = it }
        input.width = width
        input.height = height
        input.texture.setDefaultBufferSize(width, height)
        input.surface
    }

    /** A câmera trocou de fluxo (visor ou gravação): a taxa medida recomeça para não contar a troca como salto. */
    fun onStreamSwitched() {
        handler.post { inputMeter.reset() }
    }

    fun setPreview(surface: Surface?) = onGlThread {
        destroy(previewSurface)
        previewSurface = EGL14.EGL_NO_SURFACE
        if (surface != null && surface.isValid) {
            val created = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (created == EGL14.EGL_NO_SURFACE) {
                lastError = "O visor não aceitou a superfície (0x${EGL14.eglGetError().toString(16)})."
            } else {
                previewSurface = created
                EGL14.eglMakeCurrent(display, created, created, context)
                EGL14.eglSwapInterval(display, 0)
            }
        }
        EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
    }

    fun setPreviewTransform(rotationDegrees: Int, mirror: Boolean) = onGlThread {
        previewRotation = rotationDegrees
        previewMirror = mirror
        rebuildMatrices()
    }

    /**
     * Recorte central da proporção escolhida, igual no visor, no arquivo, nas miniaturas e no histograma:
     * o que se vê é o que sai. 1 e 1 desligam.
     */
    fun setCrop(fractionS: Float, fractionT: Float) = onGlThread {
        cropS = fractionS.coerceIn(0.05f, 1f)
        cropT = fractionT.coerceIn(0.05f, 1f)
        rebuildMatrices()
    }

    private fun rebuildMatrices() {
        previewMatrix = TextureMath.transform(previewRotation, previewMirror, cropS, cropT)
        encoderMatrix = TextureMath.transform(0, false, cropS, cropT)
    }

    /**
     * Pede uma miniatura do próximo quadro, como a câmera entregou. É a referência para conferir depois
     * se o arquivo gravado mostra a mesma cena. A resposta chega na thread da GPU.
     */
    fun requestThumbnail(onReady: (Thumbnail) -> Unit) {
        handler.post { thumbnailRequests += onReady }
    }

    /**
     * Pede uma foto pequena do próximo quadro do visor, na orientação da tela e sem look: é dela que saem
     * as miniaturas dos looks. Chega como ARGB, linha a linha de cima para baixo, na thread da GPU.
     */
    fun requestSnapshot(width: Int, height: Int, onReady: (IntArray) -> Unit) {
        handler.post { snapshotRequests += SnapshotRequest(width, height, onReady) }
    }

    /**
     * Troca o look: uma tabela 3D de cores (LUT) com [size]³ pontos em RGBA, vermelho variando mais rápido,
     * como no formato .cube. Nulo desliga. Vale para o visor e para o arquivo.
     */
    fun setLut(size: Int, rgba: ByteArray?) = onGlThread {
        if (rgba == null || size < 2) {
            lutSize = 0
            return@onGlThread
        }
        check(rgba.size == size * size * size * 4) { "LUT com tamanho errado" }
        EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
        if (lutTexture == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            lutTexture = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        val buffer = ByteBuffer.allocateDirect(rgba.size).order(ByteOrder.nativeOrder())
        buffer.put(rgba).position(0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, size, size, size, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer)
        lutSize = size
    }

    /**
     * Liga ou desliga a saída para o codificador. Ao voltar, nenhum quadro novo vai mais para ele.
     * @param width e [height] o tamanho do arquivo, que pode ser um recorte do que a câmera entrega.
     * @param notBeforeNs só quadros captados a partir deste instante (relógio do sensor) vão para o arquivo:
     * os que já estavam a caminho quando a gravação foi pedida são de antes de o som começar.
     */
    fun setEncoder(surface: Surface?, width: Int, height: Int, notBeforeNs: Long = 0L, onFrame: ((Long) -> Unit)?) = onGlThread {
        destroy(encoderSurface)
        encoderSurface = EGL14.EGL_NO_SURFACE
        onEncoderFrame = onFrame
        encoderNotBeforeNs = notBeforeNs
        encoderWidth = width
        encoderHeight = height
        if (surface != null) {
            val created = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(created != EGL14.EGL_NO_SURFACE) { "O codificador não aceitou a superfície (0x${EGL14.eglGetError().toString(16)})." }
            encoderSurface = created
            EGL14.eglMakeCurrent(display, created, created, context)
            EGL14.eglSwapInterval(display, 0)
        }
        EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
    }

    private fun onFrame(input: Input) {
        try {
            input.texture.updateTexImage()
            current = input
            // O carimbo vem do quadro real e vai igual para o arquivo (regra da seção 4.3).
            val timestamp = input.texture.timestamp
            inputMeter.add(timestamp, expectedFps)
            if (thumbnailRequests.isNotEmpty()) {
                val thumbnail = takeThumbnail(timestamp)
                val waiting = thumbnailRequests.toList()
                thumbnailRequests.clear()
                waiting.forEach { runCatching { it(thumbnail) } }
            }
            // O arquivo vem primeiro: se o visor atrasar, a gravação não sente. Só quadros do fluxo grande vão para ele.
            if (encoderSurface != EGL14.EGL_NO_SURFACE && input === recordInput && timestamp >= encoderNotBeforeNs) {
                draw(encoderSurface, encoderMatrix, encoderWidth.takeIf { it > 0 } ?: inputWidth, encoderHeight.takeIf { it > 0 } ?: inputHeight, file = true)
                EGLExt.eglPresentationTimeANDROID(display, encoderSurface, timestamp)
                EGL14.eglSwapBuffers(display, encoderSurface)
                onEncoderFrame?.invoke(timestamp)
            }
            previewCounter++
            if (previewEnabled && previewCounter % previewDivisor.coerceAtLeast(1) == 0 && previewSurface != EGL14.EGL_NO_SURFACE) {
                val size = IntArray(2)
                EGL14.eglQuerySurface(display, previewSurface, EGL14.EGL_WIDTH, size, 0)
                EGL14.eglQuerySurface(display, previewSurface, EGL14.EGL_HEIGHT, size, 1)
                draw(previewSurface, previewMatrix, size[0], size[1], tools = true, file = flatFile && !flatViewCorrected)
                EGL14.eglSwapBuffers(display, previewSurface)
            }
            if (snapshotRequests.isNotEmpty()) {
                val waiting = snapshotRequests.toList()
                snapshotRequests.clear()
                waiting.forEach { request -> runCatching { request.onReady(snapshot(request.width, request.height)) } }
            }
            frameCounter++
            // Ler pixels faz a GPU parar e esperar: o histograma é lido poucas vezes por segundo, pelo relógio.
            onHistogram?.let { listener ->
                if (timestamp - lastHistogramNs >= HISTOGRAM_INTERVAL_NS) {
                    lastHistogramNs = timestamp
                    listener(histogram())
                }
            }
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** Desenha o quadro num alvo pequeno e tira a média por blocos: uma miniatura sem serrilhado. */
    private fun takeThumbnail(timestamp: Long): Thumbnail {
        val n = FrameSimilarity.SIZE
        val side = n * THUMB_BLOCK
        EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
        if (thumbFbo == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            thumbTexture = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, thumbTexture)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, side, side, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glGenFramebuffers(1, ids, 0)
            thumbFbo = ids[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, thumbTexture, 0)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFbo)
        GLES30.glViewport(0, 0, side, side)
        bindProgram(encoderMatrix, tools = false, flat = flatFile)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        val pixels = ByteBuffer.allocateDirect(side * side * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, side, side, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val luma = FloatArray(n * n)
        for (y in 0 until side) {
            for (x in 0 until side) {
                val i = (y * side + x) * 4
                val r = pixels.get(i).toInt() and 0xFF
                val g = pixels.get(i + 1).toInt() and 0xFF
                val b = pixels.get(i + 2).toInt() and 0xFF
                luma[(y / THUMB_BLOCK) * n + x / THUMB_BLOCK] += 0.2126f * r + 0.7152f * g + 0.0722f * b
            }
        }
        val cell = (THUMB_BLOCK * THUMB_BLOCK).toFloat()
        for (i in luma.indices) luma[i] /= cell
        return Thumbnail(timestamp, n, luma)
    }

    private fun snapshot(width: Int, height: Int): IntArray {
        EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
        if (snapFbo == 0 || snapWidth != width || snapHeight != height) {
            if (snapFbo != 0) {
                GLES30.glDeleteFramebuffers(1, intArrayOf(snapFbo), 0)
                GLES30.glDeleteTextures(1, intArrayOf(snapTexture), 0)
            }
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            snapTexture = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, snapTexture)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glGenFramebuffers(1, ids, 0)
            snapFbo = ids[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, snapFbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, snapTexture, 0)
            snapWidth = width
            snapHeight = height
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, snapFbo)
        GLES30.glViewport(0, 0, width, height)
        bindProgram(previewMatrix, tools = false, grade = false)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        // A GPU lê de baixo para cima; a imagem sai de cima para baixo.
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val row = (height - 1 - y) * width
            for (x in 0 until width) {
                val i = (row + x) * 4
                val r = pixels.get(i).toInt() and 0xFF
                val g = pixels.get(i + 1).toInt() and 0xFF
                val b = pixels.get(i + 2).toInt() and 0xFF
                out[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /** @param file desenha como vai para o arquivo (com o FG Flat, se ligado). */
    private fun draw(target: EGLSurface, matrix: FloatArray, width: Int, height: Int, tools: Boolean = false, file: Boolean = false) {
        EGL14.eglMakeCurrent(display, target, target, context)
        GLES30.glViewport(0, 0, width, height)
        bindProgram(matrix, tools, flat = file && flatFile)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    /** O mesmo programa para tudo: o look vale sempre (menos com [grade] falso); realce de foco e zebra só com [tools]. */
    private fun bindProgram(matrix: FloatArray, tools: Boolean, grade: Boolean = true, flat: Boolean = false) {
        val input = current ?: recordInput
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(matrixLocation, 1, false, matrix, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input?.textureId ?: 0)
        // Com o FG Flat ligado o arquivo sai sem look, e o visor também (o look é escolha para depois, na edição).
        val lutOn = grade && !flatFile && lutSize > 1 && lutTexture != 0
        GLES30.glUniform1f(flatLocation, if (flat) 1f else 0f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, if (lutOn) lutTexture else 0)
        GLES30.glUniform1i(lutLocation, 1)
        GLES30.glUniform1f(lutOnLocation, if (lutOn) 1f else 0f)
        GLES30.glUniform1f(lutStrengthLocation, lutStrength.coerceIn(0f, 1f))
        GLES30.glUniform1f(lutSizeLocation, lutSize.toFloat().coerceAtLeast(2f))
        GLES30.glUniform1f(peakingLocation, if (tools && peaking) 1f else 0f)
        GLES30.glUniform1f(zebraLocation, if (tools && zebra) 1f else 0f)
        GLES30.glUniform2f(texelLocation, 1f / (input?.width ?: inputWidth).coerceAtLeast(1), 1f / (input?.height ?: inputHeight).coerceAtLeast(1))
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    /** Histograma de brilho em 64 faixas, de uma versão pequena do quadro já com o look. */
    private fun histogram(): IntArray {
        val side = HISTOGRAM_SIDE
        EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
        if (histFbo == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            histTexture = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, histTexture)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, side, side, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glGenFramebuffers(1, ids, 0)
            histFbo = ids[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, histFbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, histTexture, 0)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, histFbo)
        GLES30.glViewport(0, 0, side, side)
        bindProgram(encoderMatrix, tools = false)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        val pixels = ByteBuffer.allocateDirect(side * side * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, side, side, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val bins = IntArray(HISTOGRAM_BINS)
        for (i in 0 until side * side) {
            val r = pixels.get(i * 4).toInt() and 0xFF
            val g = pixels.get(i * 4 + 1).toInt() and 0xFF
            val b = pixels.get(i * 4 + 2).toInt() and 0xFF
            val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).toInt().coerceIn(0, 255)
            bins[luma * HISTOGRAM_BINS / 256]++
        }
        return bins
    }

    private fun destroy(surface: EGLSurface) {
        if (surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, idleSurface, idleSurface, context)
            EGL14.eglDestroySurface(display, surface)
        }
    }

    private fun chooseConfig(): EGLConfig {
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) { "A GPU não oferece a configuração necessária." }
        return checkNotNull(configs[0])
    }

    private fun buildProgram() {
        val vertex = compile(
            GLES30.GL_VERTEX_SHADER,
            """#version 300 es
            uniform mat4 uTransform;
            out vec2 vTex;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                vTex = (uTransform * vec4(p, 0.0, 1.0)).xy;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }""",
        )
        val fragment = compile(
            GLES30.GL_FRAGMENT_SHADER,
            """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            precision highp sampler3D;
            uniform samplerExternalOES uTex;
            uniform sampler3D uLut;
            uniform float uLutOn;
            uniform float uLutStrength;
            uniform float uLutSize;
            uniform float uPeaking;
            uniform float uZebra;
            uniform float uFlat;
            uniform vec2 uTexel;
            in vec2 vTex;
            out vec4 color;
            float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
            vec3 grade(vec3 c) {
                vec3 coord = clamp(c, 0.0, 1.0) * ((uLutSize - 1.0) / uLutSize) + 0.5 / uLutSize;
                return mix(c, texture(uLut, coord).rgb, uLutStrength);
            }
            void main() {
                vec3 c = texture(uTex, vTex).rgb;
                if (uLutOn > 0.5) c = grade(c);
                if (uFlat > 0.5) {
                    // FG Flat: as mesmas contas de FlatLog (core:color).
                    vec3 f = 0.06 + 0.88 * (log(1.0 + 8.0 * clamp(c, 0.0, 1.0)) / log(9.0));
                    float y = dot(f, vec3(0.2126, 0.7152, 0.0722));
                    c = vec3(y) + (f - vec3(y)) * 0.85;
                }
                if (uPeaking > 0.5) {
                    float dx = luma(texture(uTex, vTex + vec2(uTexel.x, 0.0)).rgb) - luma(texture(uTex, vTex - vec2(uTexel.x, 0.0)).rgb);
                    float dy = luma(texture(uTex, vTex + vec2(0.0, uTexel.y)).rgb) - luma(texture(uTex, vTex - vec2(0.0, uTexel.y)).rgb);
                    float edge = sqrt(dx * dx + dy * dy);
                    c = mix(c, vec3(1.0, 0.22, 0.2), smoothstep(0.14, 0.24, edge) * 0.9);
                }
                if (uZebra > 0.5 && luma(c) > 0.95) {
                    float stripe = step(6.0, mod(gl_FragCoord.x + gl_FragCoord.y, 12.0));
                    c = mix(c, vec3(stripe), 0.75);
                }
                color = vec4(c, 1.0);
            }""",
        )
        program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertex)
        GLES30.glAttachShader(program, fragment)
        GLES30.glLinkProgram(program)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0)
        check(linked[0] != 0) { "shader: ${GLES30.glGetProgramInfoLog(program)}" }
        matrixLocation = GLES30.glGetUniformLocation(program, "uTransform")
        lutLocation = GLES30.glGetUniformLocation(program, "uLut")
        lutOnLocation = GLES30.glGetUniformLocation(program, "uLutOn")
        lutStrengthLocation = GLES30.glGetUniformLocation(program, "uLutStrength")
        lutSizeLocation = GLES30.glGetUniformLocation(program, "uLutSize")
        peakingLocation = GLES30.glGetUniformLocation(program, "uPeaking")
        zebraLocation = GLES30.glGetUniformLocation(program, "uZebra")
        flatLocation = GLES30.glGetUniformLocation(program, "uFlat")
        texelLocation = GLES30.glGetUniformLocation(program, "uTexel")
        GLES30.glUseProgram(program)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uTex"), 0)
        val vao = IntArray(1)
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glBindVertexArray(vao[0])
    }

    private fun compile(type: Int, source: String): Int {
        val id = GLES30.glCreateShader(type)
        GLES30.glShaderSource(id, source)
        GLES30.glCompileShader(id)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: ${GLES30.glGetShaderInfoLog(id)}" }
        return id
    }

    fun release() {
        runCatching {
            onGlThread {
                destroy(previewSurface)
                destroy(encoderSurface)
                if (thumbFbo != 0) {
                    GLES30.glDeleteFramebuffers(1, intArrayOf(thumbFbo), 0)
                    GLES30.glDeleteTextures(1, intArrayOf(thumbTexture), 0)
                }
                if (histFbo != 0) {
                    GLES30.glDeleteFramebuffers(1, intArrayOf(histFbo), 0)
                    GLES30.glDeleteTextures(1, intArrayOf(histTexture), 0)
                }
                if (snapFbo != 0) {
                    GLES30.glDeleteFramebuffers(1, intArrayOf(snapFbo), 0)
                    GLES30.glDeleteTextures(1, intArrayOf(snapTexture), 0)
                }
                if (lutTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(lutTexture), 0)
                listOfNotNull(recordInput, viewInput).forEach { input ->
                    input.texture.setOnFrameAvailableListener(null)
                    input.surface.release()
                    input.texture.release()
                    GLES30.glDeleteTextures(1, intArrayOf(input.textureId), 0)
                }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, idleSurface)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
            }
        }
        thread.quitSafely()
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val THUMB_BLOCK = 8
        const val HISTOGRAM_SIDE = 64
        const val HISTOGRAM_BINS = 64
        const val HISTOGRAM_INTERVAL_NS = 250_000_000L
        const val TIMEOUT_S = 4L
    }
}
