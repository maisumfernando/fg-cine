package com.fgcine.core.pipeline.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** O ambiente do OpenGL de uma thread: contexto e uma superfície mínima para quando não se desenha em nenhuma janela. */
internal class EglScope {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val idle: EGLSurface
    private var current: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "A GPU não iniciou." }
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) { "A GPU não oferece a configuração necessária." }
        config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "A GPU não criou o contexto." }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        makeIdle()
    }

    /**
     * @param keepsAll nenhum quadro é trocado por outro mais novo: se quem recebe se atrasa, quem desenha espera. É o que o
     * arquivo precisa. O visor é o contrário: vale o quadro mais novo, e ele nunca pode fazer a GPU esperar.
     * @return a janela para desenhar na superfície, ou nulo se ela não serve.
     */
    fun window(surface: Surface, keepsAll: Boolean = false): EGLSurface? {
        val created = runCatching { EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0) }.getOrNull()
        if (created == null || created == EGL14.EGL_NO_SURFACE) return null
        makeCurrent(created)
        EGL14.eglSwapInterval(display, if (keepsAll) 1 else 0)
        makeIdle()
        return created
    }

    /** Trocar de alvo obriga a GPU a terminar o que estava fazendo: só se troca quando muda mesmo. */
    fun makeCurrent(surface: EGLSurface) {
        if (surface == current) return
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "A GPU não trocou de alvo (0x${EGL14.eglGetError().toString(16)})." }
        current = surface
    }

    fun makeIdle() = makeCurrent(idle)

    fun size(surface: EGLSurface): Pair<Int, Int> {
        val value = IntArray(2)
        EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, value, 0)
        EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, value, 1)
        return value[0] to value[1]
    }

    fun present(surface: EGLSurface, timestampNs: Long? = null): Boolean {
        if (timestampNs != null) EGLExt.eglPresentationTimeANDROID(display, surface, timestampNs)
        return EGL14.eglSwapBuffers(display, surface)
    }

    fun destroy(surface: EGLSurface?) {
        if (surface == null) return
        if (surface == current) makeIdle()
        EGL14.eglDestroySurface(display, surface)
    }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}

/**
 * Uma textura onde se pode desenhar.
 * @param reduced guarda também versões cada vez menores da imagem (ver [reduce]): ler dali é ler a média de uma área.
 */
internal class RenderTarget(val width: Int, val height: Int, val format: Int = GLES30.GL_RGBA8, val reduced: Boolean = false) {
    val texture: Int
    val framebuffer: Int

    init {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, if (reduced) levels(width, height) else 1, format, width, height)
        smooth(GLES30.GL_TEXTURE_2D)
        if (reduced) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glGenFramebuffers(1, ids, 0)
        framebuffer = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "A GPU não aceitou uma imagem de ${width}x$height (0x${status.toString(16)})." }
    }

    fun bind() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glViewport(0, 0, width, height)
    }

    /** Refaz as versões menores a partir do que acabou de ser desenhado. */
    fun reduce() {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
    }

    fun clear(r: Float = 0f, g: Float = 0f, b: Float = 0f, a: Float = 0f) {
        bind()
        GLES30.glClearColor(r, g, b, a)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    /** Lê os pixels em RGBA, de baixo para cima. Faz a GPU parar e esperar: só para imagens pequenas ou fotos. */
    fun read(into: ByteBuffer? = null): ByteBuffer {
        val pixels = into ?: ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        pixels.position(0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        pixels.position(0)
        return pixels
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    companion object {
        /** Quantas vezes dá para dividir a imagem ao meio. */
        fun levels(width: Int, height: Int): Int = 32 - Integer.numberOfLeadingZeros(maxOf(width, height))

        fun smooth(target: Int) {
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
    }
}

/** Quatro texturas desenhadas de uma vez, para contas com mais de quatro números por ponto. */
internal class QuadTarget(val width: Int, val height: Int) {
    val textures = IntArray(4)
    private val framebuffer: Int

    init {
        val ids = IntArray(1)
        GLES30.glGenTextures(4, textures, 0)
        for (texture in textures) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA16F, width, height)
            RenderTarget.smooth(GLES30.GL_TEXTURE_2D)
        }
        GLES30.glGenFramebuffers(1, ids, 0)
        framebuffer = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        val places = IntArray(4) { GLES30.GL_COLOR_ATTACHMENT0 + it }
        textures.forEachIndexed { i, texture -> GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, places[i], GLES30.GL_TEXTURE_2D, texture, 0) }
        GLES30.glDrawBuffers(4, places, 0)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            release()
            error("A GPU não desenha em quatro imagens de uma vez (0x${status.toString(16)}).")
        }
    }

    fun bind() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glViewport(0, 0, width, height)
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        GLES30.glDeleteTextures(4, textures, 0)
    }
}

/** Guarda alvos por uso e só cria outro quando o tamanho muda. */
internal class TargetPool {
    private val targets = HashMap<String, RenderTarget>()

    fun get(name: String, width: Int, height: Int, format: Int = GLES30.GL_RGBA8, reduced: Boolean = false): RenderTarget {
        targets[name]?.let { if (it.width == width && it.height == height && it.format == format && it.reduced == reduced) return it else it.release() }
        return RenderTarget(width, height, format, reduced).also { targets[name] = it }
    }

    fun drop(vararg names: String) = names.forEach { targets.remove(it)?.release() }

    fun release() {
        targets.values.forEach { it.release() }
        targets.clear()
    }
}

/** Um programa da GPU, com os endereços das variáveis lembrados. */
internal class GlProgram(vertex: String, fragment: String) {
    val id: Int
    private val locations = HashMap<String, Int>()

    init {
        val v = compile(GLES30.GL_VERTEX_SHADER, vertex)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, fragment)
        id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, v)
        GLES30.glAttachShader(id, f)
        GLES30.glLinkProgram(id)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, linked, 0)
        val log = GLES30.glGetProgramInfoLog(id)
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)
        check(linked[0] != 0) { "Programa da GPU: $log" }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "Programa da GPU: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private fun at(name: String): Int = locations.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }

    fun use(): GlProgram = apply { GLES30.glUseProgram(id) }

    fun set(name: String, value: Float) = GLES30.glUniform1f(at(name), value)

    fun set(name: String, x: Float, y: Float) = GLES30.glUniform2f(at(name), x, y)

    fun set(name: String, x: Float, y: Float, z: Float) = GLES30.glUniform3f(at(name), x, y, z)

    fun set(name: String, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(at(name), x, y, z, w)

    fun set(name: String, matrix: FloatArray) = GLES30.glUniformMatrix4fv(at(name), 1, false, matrix, 0)

    fun texture(name: String, unit: Int, target: Int, texture: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(target, texture)
        GLES30.glUniform1i(at(name), unit)
    }

    fun release() = GLES30.glDeleteProgram(id)
}

/** A forma única de tudo que se desenha: um triângulo maior que a tela. */
internal class Screen {
    private val vao = IntArray(1)

    init {
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glBindVertexArray(vao[0])
    }

    fun draw() = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

    fun release() = GLES30.glDeleteVertexArrays(1, vao, 0)
}

internal object GlTextures {
    fun external(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        RenderTarget.smooth(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        return ids[0]
    }

    /** Uma tabela 3D de cores. @param reuse a textura de antes, se houver. */
    fun lut(size: Int, rgba: ByteArray, reuse: Int = 0): Int {
        check(rgba.size == size * size * size * 4) { "Tabela de cores com tamanho errado." }
        val texture = if (reuse != 0) reuse else IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, texture)
        RenderTarget.smooth(GLES30.GL_TEXTURE_3D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        val buffer = ByteBuffer.allocateDirect(rgba.size).order(ByteOrder.nativeOrder())
        buffer.put(rgba).position(0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, size, size, size, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer)
        return texture
    }

    /** Uma imagem de valores de 0 a 255, da linha de cima para a de baixo, com um ou três valores por ponto. */
    fun values(width: Int, height: Int, channels: Int, values: ByteBuffer, reuse: Int = 0): Int {
        val texture = if (reuse != 0) reuse else IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        RenderTarget.smooth(GLES30.GL_TEXTURE_2D)
        values.position(0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val (inside, layout) = if (channels == 3) GLES30.GL_RGB8 to GLES30.GL_RGB else GLES30.GL_R8 to GLES30.GL_RED
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, inside, width, height, 0, layout, GLES30.GL_UNSIGNED_BYTE, values)
        return texture
    }

    /** Pares de números, como os de um movimento: x e y por ponto. */
    fun pairs(width: Int, height: Int, values: FloatArray, reuse: Int = 0): Int {
        val texture = if (reuse != 0) reuse else IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        RenderTarget.smooth(GLES30.GL_TEXTURE_2D)
        val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(values).position(0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG16F, width, height, 0, GLES30.GL_RG, GLES30.GL_FLOAT, buffer)
        return texture
    }

    fun delete(vararg textures: Int) {
        textures.filter { it != 0 }.takeIf { it.isNotEmpty() }?.let { GLES30.glDeleteTextures(it.size, it.toIntArray(), 0) }
    }
}
