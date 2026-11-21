package com.fgcine.core.capabilities.probe

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLES30

/** Lê a GPU em um contexto fora da tela: versão, extensões e formatos de alta precisão. */
internal object GlProbe {
    data class Result(
        val renderer: String?,
        val vendor: String?,
        val version: String?,
        val majorVersion: Int,
        val minorVersion: Int,
        val extensions: Set<String>,
        val eglExtensions: Set<String>,
        val rgba1010102: Boolean,
        val rgba16f: Boolean,
        val floatColorBuffer: Boolean,
        val maxTextureSize: Int,
        val max3dTextureSize: Int,
    )

    fun probe(): Result {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize falhou" }
        val eglExtensions = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).orEmpty().split(' ').filter { it.isNotBlank() }.toSet()

        val config8 = chooseConfig(display, 8, 8, 8, 8, floatColor = false)
            ?: throw ProbeFailure("a GPU não oferece configuração RGBA8888 com OpenGL ES 3")
        val has1010102 = chooseConfig(display, 10, 10, 10, 2, floatColor = false) != null
        val hasFp16 = chooseConfig(display, 16, 16, 16, 16, floatColor = true) != null

        val context = EGL14.eglCreateContext(
            display, config8, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext falhou" }
        val surface = EGL14.eglCreatePbufferSurface(display, config8, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        try {
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent falhou" }
            val major = IntArray(1)
            val minor = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAJOR_VERSION, major, 0)
            GLES30.glGetIntegerv(GLES30.GL_MINOR_VERSION, minor, 0)
            val count = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_NUM_EXTENSIONS, count, 0)
            val extensions = (0 until count[0]).mapNotNull { GLES30.glGetStringi(GLES20.GL_EXTENSIONS, it) }.toSet()
            val texture = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, texture, 0)
            val texture3d = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_3D_TEXTURE_SIZE, texture3d, 0)
            return Result(
                renderer = GLES20.glGetString(GLES20.GL_RENDERER),
                vendor = GLES20.glGetString(GLES20.GL_VENDOR),
                version = GLES20.glGetString(GLES20.GL_VERSION),
                majorVersion = major[0],
                minorVersion = minor[0],
                extensions = extensions,
                eglExtensions = eglExtensions,
                rgba1010102 = has1010102,
                rgba16f = hasFp16,
                floatColorBuffer = "GL_EXT_color_buffer_float" in extensions || "GL_EXT_color_buffer_half_float" in extensions,
                maxTextureSize = texture[0],
                max3dTextureSize = texture3d[0],
            )
        } finally {
            runCatching {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
            }
        }
    }

    private fun chooseConfig(display: android.opengl.EGLDisplay, r: Int, g: Int, b: Int, a: Int, floatColor: Boolean): EGLConfig? {
        val attributes = ArrayList<Int>()
        attributes += listOf(EGL14.EGL_RED_SIZE, r, EGL14.EGL_GREEN_SIZE, g, EGL14.EGL_BLUE_SIZE, b, EGL14.EGL_ALPHA_SIZE, a)
        attributes += listOf(EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR)
        attributes += listOf(EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT)
        if (floatColor) attributes += listOf(EGL_COLOR_COMPONENT_TYPE_EXT, EGL_COLOR_COMPONENT_TYPE_FLOAT_EXT)
        attributes += EGL14.EGL_NONE
        val configs = arrayOfNulls<EGLConfig>(8)
        val found = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attributes.toIntArray(), 0, configs, 0, configs.size, found, 0)) return null
        for (i in 0 until found[0]) {
            val candidate = configs[i] ?: continue
            val red = IntArray(1)
            EGL14.eglGetConfigAttrib(display, candidate, EGL14.EGL_RED_SIZE, red, 0)
            if (red[0] == r) return candidate
        }
        return null
    }

    private const val EGL_COLOR_COMPONENT_TYPE_EXT = 0x3339
    private const val EGL_COLOR_COMPONENT_TYPE_FLOAT_EXT = 0x333B
}
