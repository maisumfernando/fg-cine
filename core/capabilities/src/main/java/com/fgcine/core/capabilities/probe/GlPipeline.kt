package com.fgcine.core.capabilities.probe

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
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Entrada da câmera pela GPU, como na seção 4.3: câmera → textura OES → GPU → codificador.
 * Sem codificador, só consome os quadros, como uma prévia comum.
 */
internal class GlPipeline(
    private val width: Int,
    private val height: Int,
    private val encoderSurface: Surface?,
) {
    private val thread = HandlerThread("fg-sonda-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var textureId = 0
    private var program = 0
    private var matrixLocation = 0
    private val matrix = FloatArray(16)

    val frames = AtomicInteger()
    val drawTimesMs: MutableList<Double> = Collections.synchronizedList(ArrayList())
    @Volatile var error: String? = null

    lateinit var cameraSurface: Surface
        private set

    fun start() {
        val ready = CountDownLatch(1)
        var failure: Throwable? = null
        handler.post {
            try {
                setup()
            } catch (t: Throwable) {
                failure = t
            } finally {
                ready.countDown()
            }
        }
        if (!ready.await(SETUP_TIMEOUT_S, TimeUnit.SECONDS)) throw ProbeFailure("a GPU não respondeu ao preparar a entrada da câmera")
        failure?.let { throw it }
    }

    private fun setup() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize falhou" }
        val config = chooseConfig() ?: throw ProbeFailure("a GPU não oferece configuração para receber a câmera")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext falhou" }
        surface = if (encoderSurface != null) {
            EGL14.eglCreateWindowSurface(display, config, encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        } else {
            EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        }
        check(surface != EGL14.EGL_NO_SURFACE) { "a superfície de saída não foi criada (0x${EGL14.eglGetError().toString(16)})" }
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent falhou" }
        EGL14.eglSwapInterval(display, 0)

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        textureId = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        if (encoderSurface != null) buildProgram()

        val st = SurfaceTexture(textureId)
        st.setDefaultBufferSize(width, height)
        st.setOnFrameAvailableListener({ onFrame(it) }, handler)
        texture = st
        cameraSurface = Surface(st)
    }

    private fun chooseConfig(): EGLConfig? {
        val attributes = ArrayList<Int>()
        attributes += listOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8)
        attributes += listOf(EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR)
        attributes += listOf(EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT)
        if (encoderSurface != null) attributes += listOf(EGL_RECORDABLE_ANDROID, 1)
        attributes += EGL14.EGL_NONE
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val ok = EGL14.eglChooseConfig(display, attributes.toIntArray(), 0, configs, 0, 1, count, 0)
        return if (ok && count[0] > 0) configs[0] else null
    }

    private fun buildProgram() {
        val vertex = compile(
            GLES30.GL_VERTEX_SHADER,
            """#version 300 es
            uniform mat4 uSt;
            out vec2 vUv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                vUv = (uSt * vec4(p, 0.0, 1.0)).xy;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }""",
        )
        val fragment = compile(
            GLES30.GL_FRAGMENT_SHADER,
            """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            uniform samplerExternalOES uTex;
            in vec2 vUv;
            out vec4 color;
            void main() {
                color = texture(uTex, vUv);
            }""",
        )
        program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertex)
        GLES30.glAttachShader(program, fragment)
        GLES30.glLinkProgram(program)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) throw ProbeFailure("shader: ${GLES30.glGetProgramInfoLog(program)}")
        matrixLocation = GLES30.glGetUniformLocation(program, "uSt")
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
        if (ok[0] == 0) throw ProbeFailure("shader: ${GLES30.glGetShaderInfoLog(id)}")
        return id
    }

    private fun onFrame(st: SurfaceTexture) {
        runCatching {
            st.updateTexImage()
            frames.incrementAndGet()
            if (encoderSurface == null) return
            val start = System.nanoTime()
            st.getTransformMatrix(matrix)
            GLES30.glViewport(0, 0, width, height)
            GLES30.glUseProgram(program)
            GLES30.glUniformMatrix4fv(matrixLocation, 1, false, matrix, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            // O carimbo vem do quadro real, nunca é inventado (regra da seção 4.3).
            EGLExt.eglPresentationTimeANDROID(display, surface, st.timestamp)
            EGL14.eglSwapBuffers(display, surface)
            drawTimesMs.add((System.nanoTime() - start) / 1_000_000.0)
        }.onFailure { error = it.describe() }
    }

    fun release() {
        val done = CountDownLatch(1)
        handler.post {
            runCatching {
                texture?.setOnFrameAvailableListener(null)
                if (::cameraSurface.isInitialized) cameraSurface.release()
                texture?.release()
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
            }
            done.countDown()
        }
        done.await(SETUP_TIMEOUT_S, TimeUnit.SECONDS)
        thread.quitSafely()
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val SETUP_TIMEOUT_S = 3L
    }
}
