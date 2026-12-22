package com.fgcine.core.pipeline

import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.fgcine.core.pipeline.gl.GlProgram
import com.fgcine.core.pipeline.gl.PortraitRenderer
import com.fgcine.core.pipeline.gl.PortraitShaders
import com.fgcine.core.pipeline.gl.RenderTarget
import com.fgcine.core.pipeline.gl.Screen
import com.fgcine.core.pipeline.gl.Shaders
import com.fgcine.core.pipeline.gl.TargetPool
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Quem olha a cena para o retrato. Cada função roda numa thread só dela, fora da GPU. */
interface PortraitEyes {
    /** O lado da imagem que o recorte quer receber. */
    val side: Int

    /** @param rgba [side]×[side] pontos, da linha de cima para a de baixo, com a cena em pé. */
    fun subject(rgba: ByteBuffer, side: Int): SubjectMask

    /** A distância de cada ponto, em [SubjectMask.DEPTH_SIDE] de lado, crescendo com a proximidade. Nulo se não dá para medir. */
    fun distance(rgba: ByteBuffer, side: Int): FloatArray?
}

/**
 * O retrato ao vivo. O modelo que acha a pessoa é mais lento que a câmera: ele trabalha à parte, e cada quadro usa o último
 * recorte levado até o lugar certo pelo movimento da imagem. Assim o visor não perde quadros e o recorte não fica para trás.
 *
 * Tudo na thread da GPU, menos o que as duas threads daqui fazem.
 */
internal class LivePortrait(private val gl: Handler, private val screen: Screen) {
    private val renderer = PortraitRenderer(screen)
    private val pool = TargetPool()
    private val programs = HashMap<String, GlProgram>()
    private val motion = MotionField(PortraitTracker.GRAY_SIDE, PortraitTracker.GRAY_SIDE)
    private val tracker = PortraitTracker()

    private var lookThread: HandlerThread? = null
    private var look: Handler? = null
    private var distanceThread: HandlerThread? = null
    private var distance: Handler? = null

    private var eyes: PortraitEyes? = null

    /** Muda a cada vez que o retrato liga: uma resposta atrasada de antes não vale mais. */
    private var generation = 0
    private var looking = false
    private var pixels: ByteBuffer? = null
    private var grayBytes: ByteBuffer? = null
    private var track: PortraitTracker.Track? = null
    @Volatile private var depth: FloatArray? = null
    @Volatile private var measuring = false
    @Volatile private var lastDistanceMs = 0L
    private var lastFrameNs = 0L
    private var preparedFor = Long.MIN_VALUE

    /** Quanto o desfoque aparece, de 0 a 1: ele entra e sai aos poucos quando a pessoa chega ou vai embora. */
    var presence = 0f
        private set

    /** Quantas vezes por segundo o recorte se renova, medido. */
    @Volatile var looksPerSecond = 0f
        private set
    private var lastLookMs = 0L

    val active: Boolean get() = eyes != null

    fun use(next: PortraitEyes?) {
        if (next === eyes) return
        generation++
        looking = false
        track = null
        depth = null
        presence = 0f
        preparedFor = Long.MIN_VALUE
        if (next == null) {
            renderer.rest()
            pool.release()
        } else if (lookThread == null) {
            // Abaixo da prioridade normal: a interface e a câmera passam na frente.
            lookThread = HandlerThread("fg-retrato", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }.also { look = Handler(it.looper) }
            distanceThread = HandlerThread("fg-distancia", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.also { distance = Handler(it.looper) }
        }
        val before = generation
        look?.post { if (before == generation) tracker.reset() }
        eyes = next
    }

    /** A câmera trocou: o que se sabia da cena de antes não serve mais. Se o fundo já estava desfocado, volta desfocado. */
    fun forget() {
        val seer = eyes ?: return
        val visible = presence > 0.5f
        eyes = null
        use(seer)
        hurry = visible
    }

    /** O primeiro recorte desta câmera entra de uma vez, sem aparecer aos poucos. */
    private var hurry = false

    /** O retrato já está como vai ficar: há um recorte, e o desfoque dele apareceu por inteiro. */
    val settled: Boolean get() = track?.let { !it.hasPerson || presence >= 0.99f } ?: false

    private fun program(name: String, source: String): GlProgram = programs.getOrPut(name) { GlProgram(Shaders.VERTEX, source) }

    /**
     * Um quadro da câmera.
     * @param aspect largura sobre altura da imagem no visor.
     * @param quarters quantos quartos de volta para a direita deixam a cena em pé (o celular pode estar deitado).
     * @param draw desenha o quadro, como aparece no visor e sem look, no alvo atual.
     */
    fun frame(timestamp: Long, aspect: Float, softness: Float, quarters: Int, draw: () -> Unit) {
        val seer = eyes ?: return
        if (preparedFor == timestamp) return
        preparedFor = timestamp
        val width = if (aspect >= 1f) LONG_SIDE else (LONG_SIDE * aspect).toInt() / 2 * 2
        val height = if (aspect >= 1f) (LONG_SIDE / aspect).toInt() / 2 * 2 else LONG_SIDE
        val image = pool.get("inteiro", width, height, reduced = true)
        image.bind()
        draw()
        image.reduce()
        val gray = gray(image)
        if (!looking) ask(seer, image, gray, quarters)
        val now = track
        val elapsed = ((timestamp - lastFrameNs) / 1e9f).coerceIn(0f, 0.2f)
        lastFrameNs = timestamp
        val wanted = if (now?.hasPerson == true) 1f else 0f
        presence += (wanted - presence).coerceIn(-elapsed / FADE_S, elapsed / FADE_S)
        if (hurry && now != null) {
            presence = wanted
            hurry = false
        }
        if (now == null || presence <= 0f || softness <= 0.01f) return
        renderer.prepare(image, motion.between(gray, now.gray), PortraitRenderer.MAX_BLUR * softness.coerceIn(0f, 1f), QUALITY)
    }

    /** Há um fundo desfocado pronto para este quadro. */
    fun readyFor(timestamp: Long, softness: Float): Boolean = active && preparedFor == timestamp && track != null && presence > 0f && softness > 0.01f

    fun give(program: GlProgram, firstUnit: Int) = renderer.give(program, firstUnit, presence)

    private fun gray(image: RenderTarget): IntArray {
        val side = PortraitTracker.GRAY_SIDE
        val target = pool.get("cinza", side, side)
        target.bind()
        program("cinza", PortraitShaders.GRAY).use().apply {
            set("uTransform", UPSIDE_DOWN)
            texture("uTex", 0, GLES30.GL_TEXTURE_2D, image.texture)
        }
        screen.draw()
        val bytes = target.read(grayBytes ?: ByteBuffer.allocateDirect(side * side * 4).order(ByteOrder.nativeOrder()).also { grayBytes = it })
        return IntArray(side * side) { bytes.get(it * 4).toInt() and 0xFF }
    }

    private fun ask(seer: PortraitEyes, image: RenderTarget, gray: IntArray, quarters: Int) {
        val side = seer.side
        val target = pool.get("olhar", side, side)
        target.bind()
        program("copia", PortraitShaders.COPY).use().apply {
            // De cabeça para baixo: a leitura, que vem de baixo para cima, sai com a primeira linha no topo.
            set("uTransform", UPSIDE_DOWN)
            texture("uTex", 0, GLES30.GL_TEXTURE_2D, image.texture)
        }
        screen.draw()
        val buffer = pixels?.takeIf { it.capacity() == side * side * 4 } ?: ByteBuffer.allocateDirect(side * side * 4).order(ByteOrder.nativeOrder()).also { pixels = it }
        target.read(buffer)
        looking = true
        val ticket = generation
        look?.post {
            val result = runCatching { examine(seer, buffer, side, gray, quarters) }.onFailure { Log.w(LOG_TAG, "a pessoa do retrato não foi procurada", it) }.getOrNull()
            gl.post {
                if (ticket != generation) return@post
                looking = false
                if (result != null) {
                    track = result
                    renderer.load(result.side, result.texture, result.spread)
                }
            }
        }
    }

    private fun examine(seer: PortraitEyes, buffer: ByteBuffer, side: Int, gray: IntArray, quarters: Int): PortraitTracker.Track {
        val upright = turnPixels(buffer, side, quarters)
        val now = SystemClock.elapsedRealtime()
        if (!measuring && now - lastDistanceMs > DISTANCE_EVERY_MS) {
            measuring = true
            // Uma cópia: a imagem do recorte vai ser reaproveitada antes de esta conta acabar.
            val copy = ByteBuffer.allocateDirect(side * side * 4).order(ByteOrder.nativeOrder())
            upright.position(0)
            copy.put(upright).position(0)
            upright.position(0)
            distance?.post {
                val found = runCatching { seer.distance(copy, side) }.onFailure { Log.w(LOG_TAG, "a distância do retrato não foi medida", it) }.getOrNull()
                if (found != null) depth = Fields.turn(found, SubjectMask.DEPTH_SIDE, -quarters)
                lastDistanceMs = SystemClock.elapsedRealtime()
                measuring = false
            }
        }
        val seen = seer.subject(upright, side)
        val mask = SubjectMask(side, Fields.turn(seen.values, side, -quarters), seen.hasPerson, depth)
        return tracker.add(mask, gray).also {
            val done = SystemClock.elapsedRealtime()
            if (lastLookMs > 0) looksPerSecond += (1000f / (done - lastLookMs).coerceAtLeast(1) - looksPerSecond) * 0.1f
            lastLookMs = done
        }
    }

    fun release() {
        generation++
        eyes = null
        lookThread?.quitSafely()
        distanceThread?.quitSafely()
        renderer.release()
        pool.release()
        programs.values.forEach { it.release() }
        programs.clear()
    }

    companion object {
        private const val LOG_TAG = "FGCine"
        private const val LONG_SIDE = 960
        private const val FADE_S = 0.25f
        private const val DISTANCE_EVERY_MS = 450L
        private val QUALITY = PortraitRenderer.Quality(guide = 480, layer = 640, taps = 64)
        private val UPSIDE_DOWN = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)

        /** Vira uma imagem quadrada em RGBA [quarters] quartos de volta para a direita. */
        internal fun turnPixels(from: ByteBuffer, side: Int, quarters: Int): ByteBuffer {
            val q = ((quarters % 4) + 4) % 4
            from.position(0)
            if (q == 0) return from
            val source = IntArray(side * side)
            from.asIntBuffer().get(source)
            val out = IntArray(side * side)
            val last = side - 1
            for (y in 0 until side) for (x in 0 until side) {
                val to = when (q) {
                    1 -> x * side + (last - y)
                    2 -> (last - y) * side + (last - x)
                    else -> (last - x) * side + y
                }
                out[to] = source[y * side + x]
            }
            val result = ByteBuffer.allocateDirect(side * side * 4).order(ByteOrder.nativeOrder())
            result.asIntBuffer().put(out)
            return result
        }
    }
}
