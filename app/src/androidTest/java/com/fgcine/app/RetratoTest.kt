package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fgcine.core.ml.DistanceMap
import com.fgcine.core.ml.PersonMask
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.PhotoLab
import com.fgcine.core.pipeline.PhotoRecipe
import com.fgcine.core.pipeline.PortraitEyes
import com.fgcine.core.pipeline.SubjectMask
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sin

/** O retrato com os modelos de verdade, numa pessoa desenhada que se mexe: o fundo desfoca, ela não, e o contorno a acompanha. */
@RunWith(AndroidJUnit4::class)
class RetratoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder by lazy { File(context.getExternalFilesDir(null), "telas").apply { mkdirs() } }

    private fun keep(name: String, bitmap: Bitmap) = File(folder, "retrato_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }

    private inner class Olhos : PortraitEyes, AutoCloseable {
        private val people = PersonMask(context)
        private val distances = DistanceMap(context)
        override val side = PersonMask.QUICK
        val times = ArrayList<Long>()
        val far = ArrayList<Long>()

        override fun subject(rgba: ByteBuffer, side: Int): SubjectMask = people.find(rgba, side).let {
            times += people.lastMs
            SubjectMask(side, it.values, it.hasPerson)
        }

        override fun distance(rgba: ByteBuffer, side: Int): FloatArray {
            val since = SystemClock.elapsedRealtime()
            return distances.measure(rgba, side).also { far += SystemClock.elapsedRealtime() - since }
        }

        override fun close() {
            people.close()
            distances.close()
        }
    }

    /** O contraste do quadriculado numa faixa: alto se está nítido, baixo se desfocou. */
    private fun contrast(frame: Tela.Quadro, from: Int, to: Int, y: Int): Int {
        val values = (from.coerceIn(0, frame.width - 1)..to.coerceIn(0, frame.width - 1)).map { Color.red(frame.at(it, y)) }
        return values.max() - values.min()
    }

    @Test
    fun aFotoDesfocaOFundoESoOFundo() {
        val eyes = Olhos()
        val source = Bitmap.createBitmap(Boneco.WIDTH, Boneco.HEIGHT, Bitmap.Config.ARGB_8888).also { Boneco.draw(android.graphics.Canvas(it), 0f) }
        val lab = PhotoLab()
        try {
            val since = SystemClock.elapsedRealtime()
            val people = PersonMask(context)
            val distances = DistanceMap(context)
            val done = lab.finish(source, PhotoRecipe(softness = 0.6f)) { rgba ->
                val found = people.find(rgba, PhotoLab.SUBJECT_SIDE)
                SubjectMask(PhotoLab.SUBJECT_SIDE, found.values, found.hasPerson, distances.measure(rgba, PhotoLab.SUBJECT_SIDE))
            }
            Log.i(TAG, "foto de retrato em ${SystemClock.elapsedRealtime() - since} ms")
            people.close()
            distances.close()
            keep("foto", done.bitmap)
            assertTrue("não achou a pessoa", done.foundPerson)
            fun red(x: Int, y: Int) = Color.red(done.bitmap.getPixel(x, y))
            val wall = (60..130).map { red(it, 120) }.let { it.max() - it.min() }
            assertTrue("o fundo continua nítido ($wall)", wall < 24)
            // O olho e a boca ficam como estavam.
            for ((x, y) in listOf(326 to 340, 394 to 340, 360 to 412, 360 to 300, 360 to 220, 300 to 250, 360 to 700)) {
                val a = source.getPixel(x, y)
                val b = done.bitmap.getPixel(x, y)
                val off = abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
                assertTrue("a pessoa mudou em $x,$y ($off)", off < 18)
            }
        } finally {
            lab.release()
            eyes.close()
        }
    }

    @Test
    fun oContornoAcompanhaQuemSeMexe() {
        val eyes = Olhos()
        val pipeline = GlVideoPipeline()
        val screen = Tela(360, 480)
        val thread = HandlerThread("cena").apply { start() }
        val handler = Handler(thread.looper)
        var going = true
        try {
            pipeline.start()
            pipeline.setPreview(screen.surface)
            pipeline.softness = 0.6f
            pipeline.setPortrait(eyes)
            val input = pipeline.configureInput(Boneco.WIDTH, Boneco.HEIGHT, 30)
            val start = SystemClock.elapsedRealtime()
            // Um passo por quadro, e não pelo relógio: o emulador leva meio segundo em cada recorte, e a pessoa anda no ritmo dele.
            var n = 0
            handler.post(object : Runnable {
                override fun run() {
                    if (!going) return
                    runCatching {
                        val canvas = input.lockHardwareCanvas()
                        Boneco.draw(canvas, 90f * sin(n++ * 0.02f))
                        input.unlockCanvasAndPost(canvas)
                    }
                    handler.postDelayed(this, 120)
                }
            })
            Thread.sleep(9_000)
            screen.recording = true
            Thread.sleep(14_000)
            screen.recording = false
            val frames = screen.take()
            Log.i(TAG, "retrato ao vivo: ${frames.size} quadros em 14 s, recorte ${eyes.times.sorted().let { it[it.size / 2] }} ms (${pipeline.portraitRate} por segundo), distância ${eyes.far.sorted().let { it.getOrNull(it.size / 2) }} ms, falha ${pipeline.lastError}, desde ${SystemClock.elapsedRealtime() - start} ms")
            assertTrue("o visor parou: ${frames.size} quadros", frames.size > 10)
            val scale = screen.width.toFloat() / Boneco.WIDTH
            val y = (Boneco.BODY_Y * scale).toInt()
            val sharp = ArrayList<Int>()
            var eaten = 0
            for ((i, frame) in frames.withIndex()) {
                // O corpo é a parte azul: onde ela começa e acaba nesta linha.
                val blue = (0 until frame.width).filter { x -> frame.at(x, y).let { Color.blue(it) > Color.red(it) + 45 && Color.blue(it) > Color.green(it) + 25 } }
                assertTrue("sumiu o corpo no quadro $i", blue.size > 130)
                val left = blue.first()
                val right = blue.last()
                val width = (Boneco.HALF_BODY * 2 * scale)
                if (abs(right - left - width) > 10) eaten++
                // A parede colada ao corpo, dos dois lados: é onde um recorte atrasado deixaria o quadriculado aparecer.
                sharp += maxOf(contrast(frame, left - 35, left - 7, y - 40), contrast(frame, right + 7, right + 35, y - 40))
                if (i % maxOf(1, frames.size / 6) == 0) keep("vivo_${i.toString().padStart(3, '0')}", frame.bitmap())
            }
            val worst = sharp.sorted()
            Log.i(TAG, "retrato ao vivo: nitidez da parede junto ao corpo ${worst[worst.size / 2]} (nove em dez até ${worst[worst.size * 9 / 10]}, sem desfoque seria 40), corpo cortado em $eaten de ${frames.size}")
            assertTrue("a parede aparece nítida em volta da pessoa: $worst", worst[worst.size * 9 / 10] < 30)
            assertTrue("o corpo foi cortado em $eaten de ${frames.size}", eaten <= frames.size / 10)
        } finally {
            going = false
            thread.quitSafely()
            pipeline.release()
            screen.close()
            eyes.close()
        }
    }

    private companion object {
        const val TAG = "FGCineTeste"
    }
}
