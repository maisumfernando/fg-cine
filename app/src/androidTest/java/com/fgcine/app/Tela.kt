package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface

/** Uma tela de mentira: guarda cada quadro que o visor mostraria, com a hora em que ele apareceu. */
internal class Tela(val width: Int, val height: Int) : AutoCloseable {
    class Quadro(val atNs: Long, val pixels: IntArray, val width: Int) {
        fun at(x: Int, y: Int) = pixels[y * width + x]
        fun luma(x: Int, y: Int): Int = at(x, y).let { (Color.red(it) * 2 + Color.green(it) * 7 + Color.blue(it)) / 10 }
        fun bitmap(): Bitmap = Bitmap.createBitmap(pixels, width, pixels.size / width, Bitmap.Config.ARGB_8888)
    }

    private val thread = HandlerThread("tela").apply { start() }
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 6)
    private val shown = ArrayList<Quadro>()
    @Volatile var recording = false
    val surface: Surface get() = reader.surface

    init {
        reader.setOnImageAvailableListener({ r ->
            r.acquireNextImage()?.use { image ->
                if (!recording) return@use
                val now = System.nanoTime()
                val plane = image.planes[0]
                val row = IntArray(plane.rowStride / 4)
                val out = IntArray(width * height)
                val buffer = plane.buffer.asIntBuffer()
                for (y in 0 until height) {
                    buffer.position(y * plane.rowStride / 4)
                    buffer.get(row, 0, width)
                    for (x in 0 until width) row[x].let { p -> out[y * width + x] = (0xFF shl 24) or ((p and 0xFF) shl 16) or (p and 0xFF00) or ((p shr 16) and 0xFF) }
                }
                synchronized(shown) { shown += Quadro(now, out, width) }
            }
        }, Handler(thread.looper))
    }

    fun take(): List<Quadro> = synchronized(shown) { shown.toList().also { shown.clear() } }

    override fun close() {
        reader.close()
        thread.quitSafely()
    }
}

/** Uma pessoa desenhada, com um fundo quadriculado: sabe-se exatamente onde ela está. */
internal object Boneco {
    const val WIDTH = 720
    const val HEIGHT = 960
    private const val WALL_A = 0xFF78AA96.toInt()
    private const val WALL_B = 0xFFA06E5A.toInt()

    /** Metade da largura do corpo na altura em que os testes medem. */
    const val HALF_BODY = 219f
    const val BODY_Y = 700

    fun draw(canvas: Canvas, dx: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (y in 0 until HEIGHT step 40) for (x in 0 until WIDTH step 40) {
            p.color = if ((x + y) / 40 % 2 == 0) WALL_A else WALL_B
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 40f, y + 40f, p)
        }
        val cx = WIDTH / 2f + dx
        fun oval(x: Float, y: Float, rx: Float, ry: Float, color: Int) {
            p.color = color
            canvas.drawOval(RectF(x - rx, y - ry, x + rx, y + ry), p)
        }
        oval(cx, 330f, 105f, 140f, 0xFF3C281E.toInt())
        val body = Path().apply {
            moveTo(cx - 230, HEIGHT.toFloat())
            lineTo(cx - 215, 620f)
            lineTo(cx - 130, 545f)
            lineTo(cx - 45, 520f)
            lineTo(cx + 45, 520f)
            lineTo(cx + 130, 545f)
            lineTo(cx + 215, 620f)
            lineTo(cx + 230, HEIGHT.toFloat())
            close()
        }
        p.shader = LinearGradient(cx - 230, 0f, cx + 230, 0f, 0xFF2A40A0.toInt(), 0xFF1E3078.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPath(body, p)
        p.shader = null
        p.color = 0xFFCDA078.toInt()
        canvas.drawRect(cx - 42, 430f, cx + 42, 540f, p)
        oval(cx, 535f, 48f, 28f, 0xFFCDA078.toInt())
        oval(cx, 355f, 82f, 112f, 0xFFE1B48C.toInt())
        for (side in listOf(-34f, 34f)) {
            oval(cx + side, 340f, 14f, 8f, 0xFFF5F5F5.toInt())
            oval(cx + side, 340f, 7f, 7f, 0xFF463228.toInt())
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = 0xFF3C281E.toInt()
        for (side in listOf(-34f, 34f)) canvas.drawArc(RectF(cx + side - 19, 313f, cx + side + 19, 323f), 180f, 180f, false, p)
        p.color = 0xFFBE916E.toInt()
        canvas.drawArc(RectF(cx - 9, 352f, cx + 9, 392f), 20f, 140f, false, p)
        p.style = Paint.Style.FILL
        oval(cx, 412f, 26f, 6f, 0xFFBE505A.toInt())
    }
}
