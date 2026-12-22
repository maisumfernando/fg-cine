package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.core.pipeline.FrameBook
import com.fgcine.core.pipeline.FrameFacts
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.LensFit
import com.fgcine.core.pipeline.ZoomMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.math.abs
import kotlin.math.log2

/**
 * O zoom e a troca de lentes com câmeras de mentira, que demoram a obedecer como as de verdade. Um disco no meio da cena diz, em
 * cada quadro do visor, de que tamanho e em que lugar as coisas estão aparecendo.
 */
@RunWith(AndroidJUnit4::class)
class LentesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder by lazy { File(context.getExternalFilesDir(null), "telas").apply { mkdirs() } }

    /** Uma cena bem maior que o quadro, com desenho em toda parte e um disco claro no centro. */
    private val scene: Bitmap by lazy {
        Bitmap.createBitmap(SCENE, SCENE, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val random = java.util.Random(5)
            canvas.drawColor(0xFF3A4048.toInt())
            repeat(1_400) {
                paint.color = Color.rgb(30 + random.nextInt(110), 30 + random.nextInt(110), 30 + random.nextInt(110))
                val x = random.nextInt(SCENE).toFloat()
                val y = random.nextInt(SCENE).toFloat()
                val r = 8f + random.nextInt(46)
                if (it % 2 == 0) canvas.drawCircle(x, y, r, paint) else canvas.drawRect(x - r, y - r * 0.6f, x + r, y + r * 0.6f, paint)
            }
            paint.color = Color.WHITE
            canvas.drawCircle(SCENE / 2f, SCENE / 2f, DISC, paint)
        }
    }

    /**
     * @param view quanto da cena a câmera vê sem zoom: 1 é a principal, menos é mais aberto.
     * @param dx deslocamento da lente, em frações da largura; [light] o brilho dela.
     */
    private inner class Camera(val surface: Surface, private val view: Float, private val factor: Float, private val dx: Float = 0f, private val light: Float = 1f, private val teleFrom: Float? = null) : FrameBook {
        private val thread = HandlerThread("camera").apply { start() }
        private val handler = Handler(thread.looper)
        private val asked = ArrayDeque<Float>()
        private val notes = ConcurrentLinkedDeque<Triple<Long, Float, String>>()
        @Volatile private var going = true
        @Volatile var ratio = 1f

        private val next = object : Runnable {
            override fun run() {
                if (!going) return
                // O pedido só vale alguns quadros depois.
                asked.addLast(ratio)
                val now = if (asked.size > LAG) asked.removeFirst() else asked.first()
                val tele = teleFrom != null && now >= teleFrom
                runCatching {
                    // Sem a GPU: com ela, o quadro sai um pouco depois, e o carimbo dele pode cair na anotação do seguinte.
                    val canvas = surface.lockCanvas(null)
                    // Um quadro só é anotado com a hora de antes de ele sair: o carimbo dele vem logo depois.
                    notes.addLast(Triple(System.nanoTime(), now * factor, if (tele) "5" else "2"))
                    while (notes.size > 40) notes.removeFirst()
                    paint(canvas, view * now * (if (tele) 1.03f else 1f), dx + if (tele) 0.03f else 0f, if (tele) 0.8f else light)
                    surface.unlockCanvasAndPost(canvas)
                }
                handler.postDelayed(this, 33)
            }
        }

        private fun paint(canvas: Canvas, zoom: Float, dx: Float, light: Float) {
            canvas.save()
            canvas.translate(WIDTH / 2f + dx * WIDTH, HEIGHT / 2f)
            canvas.scale(zoom, zoom)
            canvas.drawBitmap(scene, -SCENE / 2f, -SCENE / 2f, Paint().apply { if (light != 1f) colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(light, light, light, 1f) }) })
            canvas.restore()
        }

        override fun of(timestamp: Long): FrameFacts? = (notes.lastOrNull { it.first <= timestamp } ?: notes.lastOrNull())?.let { FrameFacts(it.second, it.third) }
        override fun knowsAfter(timestamp: Long): Boolean = notes.isNotEmpty()

        fun start() = apply { handler.post(next) }

        fun stop() {
            going = false
            thread.quitSafely()
            thread.join(1_000)
        }
    }

    private class Medida(val atMs: Long, val size: Float, val x: Float, val light: Float)

    /** O disco neste quadro: o tamanho dele na régua do zoom e o centro, em frações da largura; e o brilho do resto. */
    private fun measure(frame: Tela.Quadro, since: Long): Medida? {
        val y = SHOWN_H / 2
        val middle = SHOWN_W / 2
        fun white(x: Int, limit: Int) = frame.luma(x, y) > limit
        // O branco do disco muda de brilho com a lente: vale metade do caminho até ele.
        val limit = (frame.luma(middle, y) + 90) / 2
        if (frame.luma(middle, y) < 150) return null
        var left = middle
        while (left > 0 && white(left - 1, limit)) left--
        var right = middle
        while (right < SHOWN_W - 1 && white(right + 1, limit)) right++
        // A borda fica entre dois pontos: a mistura deles diz onde.
        fun part(inside: Int, outside: Int): Float {
            if (outside !in 0 until SHOWN_W) return 0f
            val a = frame.luma(inside, y)
            val b = frame.luma(outside, y)
            return if (a <= b) 0f else ((a - limit).toFloat() / (a - b)).coerceIn(0f, 1f)
        }
        val start = left - part(left, left - 1)
        val end = right + part(right, right + 1)
        var sum = 0L
        var n = 0
        for (v in 0 until SHOWN_H step 16) for (u in 0 until SHOWN_W step 16) if (abs(u - middle) > SHOWN_W / 3) {
            sum += frame.luma(u, v)
            n++
        }
        return Medida((frame.atNs - since) / 1_000_000, (end - start) / (2 * DISC) * WIDTH / SHOWN_W, ((start + end) / 2f - middle) / SHOWN_W, sum.toFloat() / n)
    }

    private fun keep(name: String, frames: List<Tela.Quadro>) {
        val picked = List(12) { frames[it * (frames.size - 1) / 11] }
        val sheet = Bitmap.createBitmap(SHOWN_W * 4, SHOWN_H * 3, Bitmap.Config.ARGB_8888)
        picked.forEachIndexed { i, f -> Canvas(sheet).drawBitmap(f.bitmap(), (i % 4 * SHOWN_W).toFloat(), (i / 4 * SHOWN_H).toFloat(), null) }
        File(folder, "lentes_$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun report(name: String, list: List<Medida>): String {
        val steps = list.zipWithNext { a, b -> abs(log2(b.size / a.size)) }
        val slides = list.zipWithNext { a, b -> abs(b.x - a.x) }
        val lights = list.zipWithNext { a, b -> abs(b.light - a.light) / a.light }
        val text = "$name: ${list.size} quadros, maior degrau de tamanho ${"%.3f".format(steps.max())} oitava, de lugar ${"%.3f".format(slides.max())}, de brilho ${"%.0f".format(lights.max() * 100)}%; " +
            "tamanhos ${list.map { "%.2f".format(it.size) }}; lugares ${list.map { "%.3f".format(it.x) }}; tempos ${list.map { it.atMs }}"
        Log.i(TAG, text)
        return text
    }

    private fun <T> stage(block: (GlVideoPipeline, Tela) -> T): T {
        val pipeline = GlVideoPipeline()
        val screen = Tela(SHOWN_W, SHOWN_H)
        try {
            pipeline.start()
            pipeline.setPreview(screen.surface)
            return block(pipeline, screen)
        } finally {
            Log.i(TAG, "última falha da GPU: ${pipeline.lastError}; travadas ${pipeline.stalls}")
            pipeline.release()
            screen.close()
        }
    }

    /** O emulador leva segundos para montar cada programa da GPU. O app faz isso com a imagem parada, antes da primeira troca. */
    private fun GlVideoPipeline.awaitReady() {
        val until = System.currentTimeMillis() + 40_000
        while (!lensReady && System.currentTimeMillis() < until) Thread.sleep(100)
        assertTrue("a troca não ficou pronta: $stalls", lensReady)
        Thread.sleep(600)
        stalls.clear()
    }

    private fun GlVideoPipeline.follow(camera: Camera, factor: Float) {
        book = camera
        fillsZoom = true
        onZoom = { shown, soon, moving -> camera.ratio = ((if (moving) soon else shown) / factor).coerceIn(1f, 10f) }
    }

    @Test
    fun oZoomVaiEVoltaSemDegraus() = stage { pipeline, screen ->
        val camera = Camera(pipeline.configureInput(WIDTH, HEIGHT, 30), view = 1f, factor = 1f).start()
        try {
            pipeline.follow(camera, 1f)
            pipeline.awaitReady()
            for ((name, to) in listOf("fecha" to 3f, "abre" to 1f)) {
                val since = System.nanoTime()
                screen.recording = true
                pipeline.zoomTo(to, ZoomMove.GLIDE)
                Thread.sleep(2_200)
                screen.recording = false
                val frames = screen.take()
                keep("zoom_$name", frames)
                val list = frames.mapNotNull { measure(it, since) }
                val text = report("zoom $name", list)
                assertEquals(text, to, list.last().size, to * 0.03f)
                val steps = list.zipWithNext { a, b -> log2(b.size / a.size) * if (to > 1f) 1 else -1 }
                assertTrue("andou para trás. $text", steps.min() > -0.03f)
                // O emulador desenha poucos quadros por segundo: o degrau é comparado com o tempo que passou.
                val speed = list.zipWithNext { a, b -> abs(log2(b.size / a.size)) / ((b.atMs - a.atMs).coerceAtLeast(12) / 1000f) }.sorted()
                assertTrue("um salto no meio. $text", speed[speed.size * 95 / 100] < 7f && steps.max() < 0.9f)
            }
        } finally {
            camera.stop()
        }
    }

    @Test
    fun aLenteMaisAbertaEntraEncaixada() = stage { pipeline, screen ->
        val main = Camera(pipeline.configureInput(WIDTH, HEIGHT, 30), view = 1f, factor = 1f).start()
        var wide: Camera? = null
        val fits = ArrayList<LensFit>()
        try {
            pipeline.follow(main, 1f)
            pipeline.onLensFit = { fits += it }
            pipeline.awaitReady()
            val since = System.nanoTime()
            screen.recording = true
            pipeline.zoomTo(0.65f, ZoomMove.GLIDE)
            assertTrue("não havia imagem para segurar", pipeline.holdForLens())
            main.stop()
            // A câmera nova leva meio segundo para abrir. A lente dela é 4% diferente do que o aparelho diz, fica ao lado e é mais escura.
            Thread.sleep(500)
            wide = Camera(pipeline.configureInput(WIDTH, HEIGHT, 30), view = 0.65f * 1.04f, factor = 0.65f, dx = 0.025f, light = 0.75f)
            pipeline.follow(wide, 0.65f)
            wide.start()
            Thread.sleep(3_000)
            screen.recording = false
            val frames = screen.take()
            keep("abre", frames)
            val list = frames.mapNotNull { measure(it, since) }
            val text = report("para a mais aberta, encaixe $fits, travadas ${pipeline.stalls}", list)
            assertEquals("um quadro sem a cena. $text", frames.size, list.size)
            assertEquals(text, 0.65f * 1.04f, list.last().size, 0.02f)
            // Até a lente chegar, a imagem não abre além da borda dela: uma moldura em volta denunciaria a troca.
            val opened = list.filter { it.atMs < 480 }.minOfOrNull { it.size } ?: 1f
            assertTrue("abriu antes da hora ($opened). $text", opened > 0.94f)
            assertTrue("andou para trás. $text", list.zipWithNext { a, b -> log2(b.size / a.size) }.max() < 0.04f)
            assertTrue("o encaixe não foi achado. $text", fits.any { abs(it.scale - 1.04f) < 0.015f })
            assertTrue("pulou de lugar. $text", list.zipWithNext { a, b -> abs(b.x - a.x) }.max() < 0.016f)
            assertTrue("pulou de brilho. $text", list.zipWithNext { a, b -> abs(b.light - a.light) / a.light }.max() < 0.16f)
        } finally {
            main.stop()
            wide?.stop()
        }
    }

    @Test
    fun aCameraTrocaDeLenteSozinhaENaoSeVe() = stage { pipeline, screen ->
        // A partir de 2,5×, a câmera passa para a tele, que está 3% ao lado, 3% maior e mais escura.
        val camera = Camera(pipeline.configureInput(WIDTH, HEIGHT, 30), view = 1f, factor = 1f, teleFrom = 2.5f).start()
        try {
            pipeline.follow(camera, 1f)
            pipeline.watchLensFrom = 1.6f
            val fits = ArrayList<LensFit>()
            pipeline.onLensFit = { fits += it }
            pipeline.awaitReady()
            val since = System.nanoTime()
            screen.recording = true
            pipeline.zoomTo(3.2f, ZoomMove.GLIDE)
            Thread.sleep(3_200)
            screen.recording = false
            val frames = screen.take()
            keep("tele", frames)
            val list = frames.mapNotNull { measure(it, since) }
            val text = report("para a tele, encaixe $fits, travadas ${pipeline.stalls}", list)
            assertEquals(text, 3.2f * 1.03f, list.last().size, 0.12f)
            assertEquals("o lugar de verdade da lente. $text", 0.03f, list.last().x, 0.008f)
            assertTrue("pulou de lugar. $text", list.zipWithNext { a, b -> abs(b.x - a.x) }.max() < 0.018f)
            assertTrue("andou para trás. $text", list.zipWithNext { a, b -> log2(b.size / a.size) }.min() > -0.04f)
        } finally {
            camera.stop()
        }
    }

    private companion object {
        const val TAG = "FGCineTeste"
        const val WIDTH = 640
        const val HEIGHT = 480
        const val SHOWN_W = 480
        const val SHOWN_H = 360
        const val SCENE = 1_600
        const val DISC = 60f
        const val LAG = 4
    }
}
