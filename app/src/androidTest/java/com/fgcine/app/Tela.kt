package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Uma tela de mentira: guarda cada quadro que o visor mostraria, com a hora em que ele apareceu. Recebe os quadros como a tela de
 * verdade, numa textura, e lê os pontos com a GPU: ler direto da memória do quadro dava imagens pretas no emulador.
 */
internal class Tela(val width: Int, val height: Int) : AutoCloseable {
    class Quadro(val atNs: Long, val pixels: IntArray, val width: Int) {
        fun at(x: Int, y: Int) = pixels[y * width + x]
        fun luma(x: Int, y: Int): Int = at(x, y).let { (Color.red(it) * 2 + Color.green(it) * 7 + Color.blue(it)) / 10 }
        fun bitmap(): Bitmap = Bitmap.createBitmap(pixels, width, pixels.size / width, Bitmap.Config.ARGB_8888)
    }

    private val thread = HandlerThread("tela").apply { start() }
    private val handler = Handler(thread.looper)
    private val shown = ArrayList<Quadro>()
    private lateinit var texture: SurfaceTexture
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var room = EGL14.EGL_NO_SURFACE
    private var program = 0

    @Volatile var recording = false
    lateinit var surface: Surface
        private set

    private val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0) }
    private val points = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())

    init {
        onThread {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)
            val configs = arrayOfNulls<EGLConfig>(1)
            val wanted = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
            EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            room = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(display, room, room, context)
            program = GLES20.glCreateProgram()
            for ((kind, code) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
                val shader = GLES20.glCreateShader(kind)
                GLES20.glShaderSource(shader, code)
                GLES20.glCompileShader(shader)
                GLES20.glAttachShader(program, shader)
            }
            GLES20.glLinkProgram(program)
            val id = IntArray(1)
            GLES20.glGenTextures(1, id, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0])
            for (what in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, what, GLES20.GL_NEAREST)
            texture = SurfaceTexture(id[0]).apply {
                setDefaultBufferSize(width, height)
                setOnFrameAvailableListener({ read() }, handler)
            }
            surface = Surface(texture)
        }
    }

    private fun onThread(block: () -> Unit) {
        val done = CountDownLatch(1)
        handler.post {
            block()
            done.countDown()
        }
        check(done.await(10, TimeUnit.SECONDS)) { "a tela de mentira travou" }
    }

    private fun read() {
        texture.updateTexImage()
        if (!recording) return
        val now = System.nanoTime()
        val turn = FloatArray(16).also(texture::getTransformMatrix)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "turn"), 1, false, turn, 0)
        val place = GLES20.glGetAttribLocation(program, "place")
        GLES20.glEnableVertexAttribArray(place)
        GLES20.glVertexAttribPointer(place, 2, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        points.position(0)
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, points)
        points.position(0)
        val raw = IntArray(width * height).also { points.asIntBuffer().get(it) }
        // Vem de baixo para cima, em RGBA.
        val out = IntArray(width * height) { i -> raw[(height - 1 - i / width) * width + i % width].let { p -> (0xFF shl 24) or ((p and 0xFF) shl 16) or (p and 0xFF00) or ((p shr 16) and 0xFF) } }
        synchronized(shown) { shown += Quadro(now, out, width) }
    }

    fun take(): List<Quadro> = synchronized(shown) { shown.toList().also { shown.clear() } }

    override fun close() {
        onThread {
            surface.release()
            texture.release()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, room)
            EGL14.eglDestroyContext(display, context)
        }
        thread.quitSafely()
    }

    private companion object {
        const val VERTEX = "attribute vec2 place; uniform mat4 turn; varying vec2 at; void main() { gl_Position = vec4(place, 0.0, 1.0); at = (turn * vec4(place * 0.5 + 0.5, 0.0, 1.0)).xy; }"
        const val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision highp float; varying vec2 at; uniform samplerExternalOES seen; void main() { gl_FragColor = vec4(texture2D(seen, at).rgb, 1.0); }"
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
