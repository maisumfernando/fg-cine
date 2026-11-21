package com.fgcine.core.capabilities.probe

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.view.Surface

/**
 * Gera quadros na GPU para a entrada dos codificadores: gradiente em movimento com ruído,
 * o pior caso para a compressão, para que a taxa de bits pedida seja usada de verdade.
 */
internal class GpuNoiseSource(tenBit: Boolean, outputs: List<Surface>) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val surfaces: List<EGLSurface>
    private val pbuffer: EGLSurface
    private val program: Int
    private val timeLocation: Int
    private val vertexArray = IntArray(1)

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize falhou" }
        config = chooseConfig(tenBit) ?: throw ProbeFailure(
            if (tenBit) "a GPU não oferece superfície RGBA1010102 para o codificador" else "a GPU não oferece superfície RGBA8888",
        )
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext falhou: 0x${EGL14.eglGetError().toString(16)}" }
        surfaces = outputs.map { surface ->
            val created = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (created == EGL14.EGL_NO_SURFACE) {
                throw ProbeFailure("a superfície do codificador não aceita este formato (erro 0x${EGL14.eglGetError().toString(16)})")
            }
            created
        }
        pbuffer = EGL14.eglCreatePbufferSurface(
            display, config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        makeCurrent(surfaces.first())
        EGL14.eglSwapInterval(display, 0)
        program = buildProgram()
        timeLocation = GLES30.glGetUniformLocation(program, "uT")
        GLES30.glGenVertexArrays(1, vertexArray, 0)
        GLES30.glBindVertexArray(vertexArray[0])
    }

    private fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent falhou" }
    }

    private fun chooseConfig(tenBit: Boolean): EGLConfig? {
        val bits = if (tenBit) 10 else 8
        val alpha = if (tenBit) 2 else 8
        val base = intArrayOf(
            EGL14.EGL_RED_SIZE, bits, EGL14.EGL_GREEN_SIZE, bits, EGL14.EGL_BLUE_SIZE, bits, EGL14.EGL_ALPHA_SIZE, alpha,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
        )
        val recordable = base + intArrayOf(EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        val plain = base + intArrayOf(EGL14.EGL_NONE)
        for (attributes in listOf(recordable, plain)) {
            val configs = arrayOfNulls<EGLConfig>(8)
            val count = IntArray(1)
            if (EGL14.eglChooseConfig(display, attributes, 0, configs, 0, configs.size, count, 0) && count[0] > 0) {
                // eglChooseConfig pode devolver mais bits do que o pedido: confere o tamanho exato.
                for (i in 0 until count[0]) {
                    val candidate = configs[i] ?: continue
                    val red = IntArray(1)
                    EGL14.eglGetConfigAttrib(display, candidate, EGL14.EGL_RED_SIZE, red, 0)
                    if (red[0] == bits) return candidate
                }
            }
        }
        return null
    }

    fun draw(index: Int, timeSeconds: Float, presentationNs: Long, width: Int, height: Int) {
        val surface = surfaces[index]
        makeCurrent(surface)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glUseProgram(program)
        GLES30.glUniform1f(timeLocation, timeSeconds)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        EGLExt.eglPresentationTimeANDROID(display, surface, presentationNs)
        EGL14.eglSwapBuffers(display, surface)
    }

    fun release() {
        runCatching {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            surfaces.forEach { EGL14.eglDestroySurface(display, it) }
            EGL14.eglDestroySurface(display, pbuffer)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }

    private fun buildProgram(): Int {
        val vertex = compile(
            GLES30.GL_VERTEX_SHADER,
            """#version 300 es
            out vec2 vUv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                vUv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }""",
        )
        val fragment = compile(
            GLES30.GL_FRAGMENT_SHADER,
            """#version 300 es
            precision highp float;
            uniform float uT;
            in vec2 vUv;
            out vec4 color;
            float noise(vec2 p) {
                return fract(sin(dot(p, vec2(12.9898, 78.233)) + uT * 37.0) * 43758.5453);
            }
            void main() {
                vec3 gradient = vec3(fract(vUv.x + uT * 0.07), fract(vUv.y - uT * 0.11), fract((vUv.x + vUv.y) * 0.5 + uT * 0.05));
                color = vec4(mix(gradient, vec3(noise(gl_FragCoord.xy)), 0.22), 1.0);
            }""",
        )
        val id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, vertex)
        GLES30.glAttachShader(id, fragment)
        GLES30.glLinkProgram(id)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) throw ProbeFailure("shader: ${GLES30.glGetProgramInfoLog(id)}")
        return id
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

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
