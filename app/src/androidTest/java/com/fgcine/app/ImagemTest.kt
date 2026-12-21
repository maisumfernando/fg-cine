package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.LightMode
import com.fgcine.core.pipeline.LookTable
import com.fgcine.core.pipeline.PhotoLab
import com.fgcine.core.pipeline.PhotoRecipe
import com.fgcine.core.pipeline.StillFrame
import com.fgcine.core.pipeline.SubjectMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * As contas da GPU com uma imagem conhecida: quatro quadrantes, cada um de uma cor. Assim dá para saber se a foto saiu
 * no lugar certo, com a cor certa, sem depender do que a câmera está vendo.
 */
@RunWith(AndroidJUnit4::class)
class ImagemTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder by lazy { File(context.getExternalFilesDir(null), "telas").apply { mkdirs() } }

    private fun keep(name: String, bitmap: Bitmap) = File(folder, "gpu_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }

    /** Vermelho e verde em cima, azul e amarelo embaixo. */
    private fun chart(width: Int, height: Int): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { paint(Canvas(it), width, height) }

    private fun paint(canvas: Canvas, width: Int, height: Int) {
        val paint = Paint()
        val w = width / 2f
        val h = height / 2f
        listOf(Triple(0f, 0f, RED), Triple(w, 0f, GREEN), Triple(0f, h, BLUE), Triple(w, h, YELLOW)).forEach { (x, y, color) ->
            paint.color = color
            canvas.drawRect(x, y, x + w, y + h, paint)
        }
    }

    private fun name(color: Int): String {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return COLORS.minByOrNull { (_, c) -> abs(Color.red(c) - r) + abs(Color.green(c) - g) + abs(Color.blue(c) - b) }!!.first
    }

    /** As cores dos quatro quadrantes, da esquerda para a direita e de cima para baixo. */
    private fun quarters(bitmap: Bitmap): List<String> = listOf(1 to 1, 3 to 1, 1 to 3, 3 to 3).map { (x, y) -> name(bitmap.getPixel(bitmap.width * x / 4, bitmap.height * y / 4)) }

    private fun expected(turn: Int, mirror: Boolean): List<String> {
        val turned = when (turn) {
            90 -> listOf("azul", "vermelho", "amarelo", "verde")
            180 -> listOf("amarelo", "azul", "verde", "vermelho")
            270 -> listOf("verde", "amarelo", "vermelho", "azul")
            else -> listOf("vermelho", "verde", "azul", "amarelo")
        }
        return if (mirror) listOf(turned[1], turned[0], turned[3], turned[2]) else turned
    }

    private val lab by lazy { PhotoLab() }

    @Test
    fun aFotoGiraEEspelha() {
        val problems = ArrayList<String>()
        for (turn in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            val done = lab.finish(chart(1_280, 960), PhotoRecipe(turnDegrees = turn, mirror = mirror)).bitmap
            keep("lab_${turn}_$mirror", done)
            val found = quarters(done)
            Log.i(TAG, "laboratório $turn $mirror: ${done.width}x${done.height} $found")
            if (found != expected(turn, mirror)) problems += "$turn graus, espelho $mirror: saiu $found, era ${expected(turn, mirror)}"
            val size = if (turn % 180 == 0) 1_280 to 960 else 960 to 1_280
            if (done.width to done.height != size) problems += "$turn graus: tamanho ${done.width}x${done.height}"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** Um look que troca o vermelho pelo azul: dá para saber se a tabela foi lida no eixo certo. */
    private fun swapped(): LookTable {
        val n = 17
        val table = ByteArray(n * n * n * 4)
        var i = 0
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            table[i++] = (b * 255 / (n - 1)).toByte()
            table[i++] = (g * 255 / (n - 1)).toByte()
            table[i++] = (r * 255 / (n - 1)).toByte()
            table[i++] = 255.toByte()
        }
        return LookTable(n, table, 1f)
    }

    @Test
    fun aFotoRecebeOLookORecorteEOCarimbo() {
        val stamp = Bitmap.createBitmap(1_000, 150, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        val done = lab.finish(chart(1_280, 960), PhotoRecipe(turnDegrees = 90, aspect = 1f, look = swapped(), stamp = stamp)).bitmap
        keep("lab_look", done)
        assertEquals(960, done.width)
        assertEquals(960, done.height)
        // Girada, a foto era azul e vermelho em cima; com o look, os dois trocam.
        assertEquals(listOf("vermelho", "azul"), quarters(done).take(2))
        assertEquals("o carimbo fica no canto de baixo, à esquerda", "branco", name(done.getPixel(done.width / 5, done.height - done.height / 14)))
        assertTrue("e não no resto", name(done.getPixel(done.width * 3 / 4, done.height - done.height / 14)) != "branco")
    }

    @Test
    fun aFotoGrandeSaiEmPedacosSemEmendas() {
        val jpeg = ByteArrayOutputStream().also { chart(4_400, 3_300).compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val done = lab.finishLarge(jpeg, aspect = 1f, PhotoRecipe(look = swapped()))
        keep("lab_grande", Bitmap.createScaledBitmap(done, 600, 600, true))
        assertEquals(3_300 to 3_300, done.width to done.height)
        assertEquals(listOf("azul", "verde", "vermelho", "ciano"), quarters(done))
    }

    @Test
    fun oRetratoDesfocaSoOFundo() {
        val side = 1_024
        val source = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        val paint = Paint()
        for (y in 0 until side step 32) for (x in 0 until side step 32) {
            paint.color = if ((x + y) / 32 % 2 == 0) Color.WHITE else Color.BLACK
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 32f, y + 32f, paint)
        }
        val mask = ByteBuffer.allocateDirect(GlVideoPipeline.MASK_SIDE * GlVideoPipeline.MASK_SIDE)
        for (y in 0 until GlVideoPipeline.MASK_SIDE) for (x in 0 until GlVideoPipeline.MASK_SIDE) mask.put(if (x < GlVideoPipeline.MASK_SIDE / 2) 255.toByte() else 0)
        mask.position(0)
        val done = lab.finish(source, PhotoRecipe(softness = 0.8f)) { SubjectMask(mask, true) }
        keep("lab_retrato", done.bitmap)
        assertTrue(done.foundPerson)
        fun contrast(fromX: Int): Int {
            val values = (0 until 200).map { Color.green(done.bitmap.getPixel(fromX + it, side / 2 + 8)) }
            return values.max() - values.min()
        }
        val subject = contrast(120)
        val background = contrast(700)
        Log.i(TAG, "retrato: contraste na pessoa $subject, no fundo $background")
        assertTrue("a pessoa perdeu o contraste ($subject)", subject > 200)
        assertTrue("o fundo não desfocou ($background)", background < 90)
    }

    // ---------- o caminho ao vivo ----------

    private class Feed(val surface: Surface, val draw: (Canvas, Int) -> Unit, val hardware: Boolean = false) {
        private val thread = HandlerThread("desenho").apply { start() }
        private val handler = Handler(thread.looper)
        @Volatile private var going = true
        private var n = 0
        private val next = object : Runnable {
            override fun run() {
                if (!going) return
                runCatching {
                    val canvas = if (hardware) surface.lockHardwareCanvas() else surface.lockCanvas(null)
                    draw(canvas, n++)
                    surface.unlockCanvasAndPost(canvas)
                }.onFailure { Log.w(TAG, "quadro", it) }
                handler.postDelayed(this, 40)
            }
        }

        fun start() = apply { handler.post(next) }

        fun stop() {
            going = false
            thread.quitSafely()
            thread.join(1_000)
        }
    }

    private fun <T> live(width: Int, height: Int, draw: (Canvas, Int) -> Unit, block: (GlVideoPipeline) -> T): T {
        val pipeline = GlVideoPipeline()
        pipeline.start()
        val surface = pipeline.configureInput(width, height, 30)
        val feed = Feed(surface, draw).start()
        try {
            Thread.sleep(500)
            return block(pipeline)
        } finally {
            Log.i(TAG, "última falha da GPU: ${pipeline.lastError}")
            feed.stop()
            pipeline.release()
        }
    }

    private fun answer(ask: ((StillFrame?) -> Unit) -> Unit): Bitmap {
        val got = AtomicReference<StillFrame?>()
        val done = CountDownLatch(1)
        ask {
            got.set(it)
            done.countDown()
        }
        assertTrue("a foto não veio", done.await(20, TimeUnit.SECONDS))
        return checkNotNull(got.get()) { "a foto veio vazia" }.toBitmap()
    }

    @Test
    fun aFotoDoFluxoSaiComoOQuadro() = live(1_280, 720, { canvas, _ -> paint(canvas, 1_280, 720) }) { pipeline ->
        val still = answer { pipeline.requestStill(it) }
        keep("fluxo", still)
        Log.i(TAG, "fluxo: ${quarters(still)}")
        assertEquals(1_280 to 720, still.width to still.height)
        assertEquals(expected(0, false), quarters(still))
        // Com recorte e look, como no arquivo.
        pipeline.setCrop(0.5f, 1f)
        pipeline.setLut(swapped().size, swapped().rgba)
        Thread.sleep(200)
        val graded = answer { pipeline.requestStill(it) }
        keep("fluxo_look", graded)
        assertEquals(640 to 720, graded.width to graded.height)
        assertEquals(listOf("azul", "verde", "vermelho", "ciano"), quarters(graded))
    }

    /** A outra porta da GPU: a que se apresenta à câmera como um codificador, para alcançar o que ela não anuncia. */
    @Test
    fun aPonteEntregaOsQuadrosEDevolveALugarAEntradaComum() {
        val pipeline = GlVideoPipeline()
        pipeline.start()
        var feed = Feed(pipeline.configureInput(1_280, 720, 30, sensorClock = { 0L }), { canvas, _ -> paint(canvas, 1_280, 720) }, hardware = true).start()
        try {
            Thread.sleep(900)
            val still = answer { pipeline.requestStill(it) }
            keep("ponte", still)
            Log.i(TAG, "ponte: ${quarters(still)}, falha: ${pipeline.lastError}, quadros por segundo: ${pipeline.inputMeter.recentFps()}")
            assertEquals(expected(0, false), quarters(still))
            assertTrue("a ponte entregou um quadro só", pipeline.inputMeter.recentFps() > 3.0)
            feed.stop()
            val plain = pipeline.configureInput(640, 480, 30)
            pipeline.closeOldBridge()
            feed = Feed(plain, { canvas, _ -> paint(canvas, 640, 480) }).start()
            Thread.sleep(600)
            val again = answer { pipeline.requestStill(it) }
            assertEquals(640 to 480, again.width to again.height)
            assertEquals(expected(0, false), quarters(again))
        } finally {
            Log.i(TAG, "última falha da GPU: ${pipeline.lastError}")
            feed.stop()
            pipeline.release()
        }
    }

    @Test
    fun oVisorGiraComoOSensorPede() = live(1_280, 720, { canvas, _ -> paint(canvas, 1_280, 720) }) { pipeline ->
        val problems = ArrayList<String>()
        for ((turn, mirror) in listOf(90 to false, 270 to true)) {
            pipeline.setPreviewTransform(turn, mirror)
            Thread.sleep(300)
            // A amostra do visor é desenhada com a mesma conta dele.
            val pixels = AtomicReference<IntArray?>()
            val done = CountDownLatch(1)
            pipeline.requestSnapshot(360, 640) {
                pixels.set(it)
                done.countDown()
            }
            assertTrue("o visor não mostrou nada", done.await(5, TimeUnit.SECONDS))
            val shown = Bitmap.createBitmap(checkNotNull(pixels.get()), 360, 640, Bitmap.Config.ARGB_8888)
            keep("visor_${turn}_$mirror", shown)
            val found = quarters(shown)
            Log.i(TAG, "visor $turn $mirror: $found")
            if (found != expected(turn, mirror)) problems += "visor $turn, espelho $mirror: $found, era ${expected(turn, mirror)}"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun aFotoNoturnaJuntaOsQuadros() {
        val random = java.util.Random(7)
        live(1_280, 960, { canvas, n ->
            canvas.save()
            // A mão treme uns pontos entre um quadro e outro.
            canvas.translate((n % 3 - 1) * 4f, (n % 5 - 2) * 3f)
            paint(canvas, 1_280, 960)
            canvas.restore()
            val noise = Paint()
            repeat(600) {
                noise.color = Color.argb(70, random.nextInt(256), random.nextInt(256), random.nextInt(256))
                canvas.drawCircle(random.nextInt(1_280).toFloat(), random.nextInt(960).toFloat(), 3f, noise)
            }
        }) { pipeline ->
            var steps = 0
            val night = answer { onDone -> pipeline.stack(6, 1.2f, accepts = { true }, onProgress = { steps = it }, onDone = onDone) }
            keep("noturna", night)
            Log.i(TAG, "noturna: ${quarters(night)} em $steps quadros")
            assertEquals(6, steps)
            assertEquals(1_280 to 960, night.width to night.height)
            assertEquals(expected(0, false), quarters(night))
        }
    }

    @Test
    fun aLuzLongaGuardaOsRastros() {
        val dots = 12
        for (mode in LightMode.entries) {
            live(1_280, 960, { canvas, n ->
                canvas.drawColor(Color.BLACK)
                canvas.drawCircle(100f + (n % dots) * 98f, 480f, 40f, Paint().apply { color = Color.WHITE })
            }) { pipeline ->
                pipeline.startLight(mode)
                Thread.sleep(2_500)
                val photo = answer { pipeline.finishLight(it) }
                keep("luz_${mode.name.lowercase()}", photo)
                val light = (0 until dots).map { Color.green(photo.getPixel(100 + it * 98, 480)) }
                Log.i(TAG, "luz $mode: $light")
                if (mode == LightMode.TRAILS) {
                    assertTrue("algum ponto do rastro sumiu: $light", light.all { it > 220 })
                } else {
                    assertTrue("a média saiu errada: $light", light.all { it in 5..80 })
                }
                assertTrue("o preto não é preto", Color.green(photo.getPixel(640, 100)) < 10)
            }
        }
    }

    private companion object {
        const val TAG = "FGCineTeste"
        const val RED = 0xFFE02020.toInt()
        const val GREEN = 0xFF20C020.toInt()
        const val BLUE = 0xFF2030E0.toInt()
        const val YELLOW = 0xFFE0D020.toInt()
        val COLORS = listOf(
            "vermelho" to RED, "verde" to GREEN, "azul" to BLUE, "amarelo" to YELLOW, "ciano" to 0xFF20D0E0.toInt(),
            "branco" to 0xFFFFFFFF.toInt(), "preto" to 0xFF000000.toInt(), "cinza" to 0xFF808080.toInt(),
        )
    }
}
