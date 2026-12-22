package com.fgcine.core.pipeline

import android.opengl.GLES30
import com.fgcine.core.pipeline.gl.GlProgram
import com.fgcine.core.pipeline.gl.RenderTarget
import com.fgcine.core.pipeline.gl.Screen
import com.fgcine.core.pipeline.gl.Shaders
import com.fgcine.core.pipeline.gl.TargetPool
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** O que a câmera disse de um quadro. @param zoom o zoom dele na régua do app. @param lens a lente que o captou, se ela disse. */
class FrameFacts(val zoom: Float, val lens: String?)

/** As anotações da câmera sobre os últimos quadros. Lidas na thread da GPU. */
interface FrameBook {
    /** @param timestamp o carimbo do quadro; se ele ainda não foi anotado, vale o último que foi. */
    fun of(timestamp: Long): FrameFacts?

    /** Já se sabe de um quadro posterior a este. */
    fun knowsAfter(timestamp: Long): Boolean
}

/**
 * A passagem de uma lente a outra sem salto. A última imagem da lente antiga fica na tela, ainda respondendo ao zoom, até a
 * nova entregar a dela. Aí a nova entra por baixo já encaixada na antiga (posição, tamanho e cor) e, com as duas se
 * misturando, vai aos poucos para o lugar certo.
 *
 * Tudo na thread da GPU, menos a conta do encaixe.
 */
internal class LensHandover(private val screen: Screen, private val post: (() -> Unit) -> Unit) {
    private enum class Phase {
        NONE,

        /** Só a imagem antiga: a câmera nova está abrindo. */
        WAITING,

        /** A nova já chega, mas o encaixe dela ainda está sendo calculado. */
        FITTING,
        JOINING,
    }

    private val pool = TargetPool()
    private var program: GlProgram? = null
    private val thinker = Executors.newSingleThreadExecutor { Thread(it, "fg-lentes").apply { isDaemon = true } }

    private var phase = Phase.NONE
    private var ghost: RenderTarget? = null
    private var ghostZoom = 1f
    private var ghostAtNs = 0L
    private var oldSmall: ByteBuffer? = null
    private var smallWidth = 0
    private var smallHeight = 0
    private var ticket = 0
    private var waitingSinceNs = 0L
    private var fittingFrames = 0
    private var joinedAtNs = 0L
    private var gains: FloatArray? = null
    private var fit = LensFit.NONE

    /** O recorte e o zoom com que o encaixe foi medido: ele vale para o lugar da imagem, e não para o da tela. */
    private var fitCropS = 1f
    private var fitCropT = 1f
    private var fitZoom = 1f

    /** Avisa um encaixe confiável entre duas câmeras: a medida real entre as lentes, para a próxima troca já sair certa. */
    var onFit: ((LensFit) -> Unit)? = null

    /** Há uma imagem antiga na tela. */
    val covering: Boolean get() = phase != Phase.NONE && ghost != null

    /** Só a imagem antiga existe: a tela precisa ser redesenhada mesmo sem quadros. */
    val waiting: Boolean get() = phase == Phase.WAITING && ghost != null

    /** O encaixe ou a cor da lente nova ainda estão voltando ao normal. */
    val settling: Boolean get() = phase == Phase.JOINING

    /**
     * Guarda a imagem que está na tela.
     * @param zoom o que ela mostra. @param drawView desenha a imagem pronta; [drawRaw] a mesma, pura e na posição do sensor.
     */
    fun keep(width: Int, height: Int, rawAspect: Float, zoom: Float, nowNs: Long, drawView: () -> Unit, drawRaw: () -> Unit) {
        val target = pool.get("antiga", width, height, reduced = true)
        target.bind()
        drawView()
        target.reduce()
        ghost = target
        ghostZoom = zoom
        ghostAtNs = nowNs
        smallWidth = SMALL
        smallHeight = (SMALL / rawAspect).toInt().coerceIn(SMALL / 3, SMALL) / 4 * 4
        pool.get("antiga_pequena", smallWidth, smallHeight).also {
            it.bind()
            drawRaw()
        }
        // A leitura faz a GPU esperar: só acontece quando a troca começa de verdade.
        oldSmall = null
    }

    /** Ensaia a primeira troca num alvo escondido. @return verdadeiro se havia o que ensaiar, e foi feito agora. */
    fun rehearse(): Boolean {
        if (program != null) return false
        val source = pool.get("ensaio_a", 16, 16, reduced = true).also { it.reduce() }
        val target = pool.get("ensaio_b", 16, 16)
        for (alpha in listOf(1f, 0.5f)) {
            target.bind()
            blend(source, alpha, 1f)
        }
        target.read()
        // A conta do encaixe também fica muito mais rápida depois de feita algumas vezes: o Android só a compila com o uso.
        val random = java.util.Random(1)
        val drill = GrayImage(SMALL, SMALL * 3 / 4, FloatArray(SMALL * SMALL * 3 / 4) { random.nextInt(255).toFloat() }).half().let { half ->
            GrayImage(SMALL, SMALL * 3 / 4, FloatArray(SMALL * SMALL * 3 / 4) { half.luma[(it / SMALL / 2) * half.width + it % SMALL / 2] })
        }
        thinker.execute {
            runCatching { repeat(DRILLS) { LensMatch.fit(drill, drill) } }
            practiced = true
        }
        return true
    }

    /** O encaixe já foi ensaiado. */
    @Volatile var practiced = false
        private set

    /** A câmera vai fechar para outra abrir. */
    fun begin(nowNs: Long) {
        if (ghost == null) return
        ticket++
        phase = Phase.WAITING
        waitingSinceNs = nowNs
        gains = null
        fit = LensFit.NONE
    }

    /** A câmera é a mesma, mas a lente por trás dela mudou neste quadro. */
    fun changed(nowNs: Long) {
        if (ghost == null || nowNs - ghostAtNs > STALE_NS) return
        ticket++
        phase = Phase.FITTING
        fittingFrames = 0
        waitingSinceNs = nowNs
        gains = null
        fit = LensFit.NONE
    }

    fun cancel() {
        ticket++
        leash.reset()
        phase = Phase.NONE
        gains = null
        fit = LensFit.NONE
    }

    private fun gray(bytes: ByteBuffer) = GrayImage(smallWidth, smallHeight, FloatArray(smallWidth * smallHeight) {
        val i = it * 4
        0.2126f * (bytes.get(i).toInt() and 0xFF) + 0.7152f * (bytes.get(i + 1).toInt() and 0xFF) + 0.0722f * (bytes.get(i + 2).toInt() and 0xFF)
    })

    /** A média das cores do meio da imagem, que as duas lentes veem. */
    private fun tint(bytes: ByteBuffer): FloatArray {
        val sum = FloatArray(3)
        var n = 0
        for (y in smallHeight / 6 until smallHeight * 5 / 6 step 2) for (x in smallWidth / 6 until smallWidth * 5 / 6 step 2) {
            for (c in 0..2) sum[c] += (bytes.get((y * smallWidth + x) * 4 + c).toInt() and 0xFF).toFloat()
            n++
        }
        return FloatArray(3) { sum[it] / n }
    }

    /** @return o zoom em que a lente nova precisa ser desenhada para ser comparada com a imagem guardada. */
    val compareZoom: Float get() = ghostZoom

    /**
     * Um quadro da lente nova chegou, antes de ser desenhado.
     * @param zoom o zoom dele; [cropS] e [cropT] o recorte da proporção, sem o zoom.
     * @param ready falso enquanto falta algo para a imagem nova aparecer como deve (o recorte do retrato, por exemplo).
     * @param drawRaw desenha o quadro novo, puro, como no zoom [compareZoom].
     */
    fun arrived(zoom: Float, cropS: Float, cropT: Float, ready: Boolean, nowNs: Long, drawRaw: () -> Unit) {
        when (phase) {
            Phase.NONE -> return
            Phase.WAITING -> {
                phase = Phase.FITTING
                fittingFrames = 0
                waitingSinceNs = nowNs
            }
            else -> Unit
        }
        if (phase == Phase.JOINING && nowNs - joinedAtNs > SETTLE_NS) {
            cancel()
            return
        }
        val target = pool.get("nova_pequena", smallWidth, smallHeight)
        target.bind()
        drawRaw()
        val new = target.read()
        val old = oldSmall ?: pool.get("antiga_pequena", smallWidth, smallHeight).read().also { oldSmall = it }
        // A exposição da câmera nova ainda está se acertando: a cor é comparada a cada quadro.
        val wanted = LensMatch.gains(tint(old), tint(new))
        gains = gains?.let { g -> FloatArray(3) { g[it] + (wanted[it] - g[it]) * 0.5f } } ?: wanted
        if (phase != Phase.FITTING) return
        if (fittingFrames++ == 0) {
            val mine = ticket
            val a = gray(old)
            val b = gray(new)
            val k = zoom / ghostZoom
            thinker.execute {
                val found = runCatching { LensMatch.fit(a, b) }.getOrDefault(LensFit.NONE)
                post {
                    if (mine == ticket && phase == Phase.FITTING) {
                        if (found.trusted) {
                            fit = found
                            fitCropS = cropS * minOf(k, 1f)
                            fitCropT = cropT * minOf(k, 1f)
                            fitZoom = zoom
                            onFit?.invoke(found)
                        }
                        fitted = true
                    }
                }
            }
            fitted = false
        }
        if (fitted && ready || nowNs - waitingSinceNs > PATIENCE_NS && fittingFrames > 2) {
            phase = Phase.JOINING
            joinedAtNs = nowNs
        }
    }

    private var fitted = false

    /** Quanto do encaixe e da correção de cor ainda vale, de 1 a 0. */
    private fun hold(nowNs: Long): Float = when (phase) {
        Phase.FITTING -> 1f
        Phase.JOINING -> 1f - Fields.smooth(0f, 1f, (nowNs - joinedAtNs) / SETTLE_NS.toFloat())
        else -> 0f
    }

    /** O ganho de cor para a lente nova agora, em luz linear, ou nulo. */
    fun colorNow(nowNs: Long): FloatArray? {
        val g = gains ?: return null
        val w = hold(nowNs)
        return if (w <= 0.001f) null else FloatArray(3) { 1f + (g[it] - 1f) * w }
    }

    /** A matriz da imagem nova, com o que resta do encaixe. @param zoom o zoom do quadro. */
    fun place(matrix: FloatArray, bufferAspect: Float, zoom: Float, nowNs: Long): FloatArray {
        val w = hold(nowNs)
        if (w <= 0.001f || fit === LensFit.NONE) return matrix
        val scale = 1f + (fit.scale - 1f) * w
        // O deslocamento foi medido no que se via; na imagem inteira ele é menor, na proporção do recorte.
        val k = zoom / fitZoom
        return TextureMath.adjusted(matrix, scale, fit.turn * w, bufferAspect, fit.dx * scale * fitCropS * k * w, fit.dy * scale * fitCropT * k * w)
    }

    private val leash = ZoomLeash()

    /** O zoom em que a imagem deve aparecer agora. @param zoom o pedido. */
    fun visible(zoom: Float, nowNs: Long): Float = when {
        ghost == null || phase == Phase.NONE -> zoom
        phase == Phase.JOINING -> leash.free(zoom, nowNs)
        else -> leash.held(zoom, ghostZoom)
    }

    /** Desenha a imagem antiga por cima da que está no alvo, com o que falta da passagem. */
    fun cover(zoom: Float, nowNs: Long) {
        val image = ghost ?: return
        val alpha = when (phase) {
            Phase.NONE -> return
            Phase.WAITING, Phase.FITTING -> 1f
            Phase.JOINING -> 1f - Fields.smooth(0f, 1f, (nowNs - joinedAtNs) / BLEND_NS.toFloat())
        }
        if (alpha > 0.002f) blend(image, alpha, ghostZoom / zoom)
    }

    private fun blend(image: RenderTarget, alpha: Float, span: Float) {
        val p = (program ?: GlProgram(Shaders.VERTEX, Shaders.GHOST).also { program = it }).use()
        p.set("uTransform", IDENTITY)
        p.texture("uTex", 0, GLES30.GL_TEXTURE_2D, image.texture)
        p.set("uAlpha", alpha)
        p.set("uSpan", span)
        if (alpha < 1f) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        }
        screen.draw()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Ninguém troca de lente agora: devolve a memória. */
    fun rest() {
        cancel()
        ghost = null
        pool.release()
    }

    fun release() {
        rest()
        program?.release()
        program = null
        thinker.shutdown()
    }

    private companion object {
        const val SMALL = 160
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

        /** Uma imagem guardada há mais tempo que isto já não é a que estava na tela. */
        const val STALE_NS = 260_000_000L
        const val DRILLS = 8
        const val BLEND_NS = 240_000_000L
        const val SETTLE_NS = 620_000_000L

        /**
         * Passado este tempo desde a chegada da lente nova, a imagem dela entra mesmo sem encaixe: melhor um degrau que uma imagem
         * parada. O encaixe leva poucas dezenas de milésimos; o resto é folga para o recorte do retrato.
         */
        const val PATIENCE_NS = 900_000_000L
    }
}
