package com.fgcine.core.pipeline.gl

import android.opengl.GLES30
import com.fgcine.core.pipeline.MotionField
import com.fgcine.core.pipeline.PortraitTracker
import com.fgcine.core.pipeline.SpreadMap
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.log2
import kotlin.math.sqrt

/**
 * Prepara o fundo desfocado e as camadas do retrato, para o programa do quadro juntar. Serve ao visor e à foto pronta, com
 * tamanhos diferentes. Tudo na thread do OpenGL de quem o criou.
 */
internal class PortraitRenderer(private val screen: Screen) {
    /**
     * @param guide o lado maior da imagem em que a borda do recorte é afinada.
     * @param layer o lado maior das camadas e do desfoque.
     * @param taps quantas amostras fazem o disco da lente.
     */
    class Quality(val guide: Int, val layer: Int, val taps: Int)

    private val pool = TargetPool()
    private val quads = HashMap<String, QuadTarget>()
    private val programs = HashMap<String, GlProgram>()
    private var rawMask = 0
    private var rawSpread = 0
    private var motion = 0
    private var maskSide = 0

    /** Uma GPU que não desenha em quatro imagens de uma vez fica com a borda do modelo, sem o ajuste fino. */
    private var canGuide = true
    private var soft = 0
    private var coefficients = 0
    private var subject = 0
    private var behind = 0
    private var mask = 0

    private fun program(name: String, source: String): GlProgram = programs.getOrPut(name) { GlProgram(Shaders.VERTEX, source) }

    /** Um recorte novo. @param values três valores por ponto; [spread] um. Os dois com a primeira linha em cima. */
    fun load(side: Int, values: ByteBuffer, spread: ByteBuffer) {
        rawMask = GlTextures.values(side, side, 3, values, rawMask)
        rawSpread = GlTextures.values(SpreadMap.SIDE, SpreadMap.SIDE, 1, spread, rawSpread)
        maskSide = side
    }

    /**
     * @param image o quadro em pé, com as versões menores prontas.
     * @param moved o movimento desde que o recorte foi feito, ou nulo se ele é deste mesmo quadro.
     * @param radius o raio do desfoque no máximo, em relação à largura da imagem.
     */
    fun prepare(image: RenderTarget, moved: FloatArray?, radius: Float, quality: Quality) {
        mask = if (moved == null) rawMask else {
            motion = GlTextures.pairs(MotionField.BLOCKS, MotionField.BLOCKS, moved, motion)
            carry("recorte", rawMask, maskSide)
        }
        val spread = if (moved == null) rawSpread else carry("distancia", rawSpread, SpreadMap.SIDE)
        val aspect = image.width.toFloat() / image.height
        val scale = quality.layer.toFloat() / maxOf(image.width, image.height)
        val width = (image.width * minOf(scale, 1f)).toInt().coerceAtLeast(2)
        val height = (image.height * minOf(scale, 1f)).toInt().coerceAtLeast(2)
        coefficients = guided(image, quality.guide)
        behind = layer("fundo", image, true, width, height)
        subject = layer("pessoa", image, false, width, height)

        val rough = pool.get("desfoque_bruto", width, height, GLES30.GL_RGBA16F, reduced = true)
        rough.bind()
        program("disco", PortraitShaders.BOKEH).use().apply {
            set("uTransform", IDENTITY)
            texture("uLayer", 0, GLES30.GL_TEXTURE_2D, behind)
            texture("uSpread", 1, GLES30.GL_TEXTURE_2D, spread)
            set("uRadius", radius, radius * aspect)
            set("uTaps", quality.taps.toFloat())
            // O tamanho do vão entre duas amostras diz de qual das versões menores ler.
            set("uDetail", (log2((radius * width * sqrt(PI.toFloat() / quality.taps)).coerceAtLeast(1f)) - 0.5f).coerceAtLeast(0f))
        }
        screen.draw()
        rough.reduce()
        val ready = pool.get("desfoque", width, height)
        ready.bind()
        program("vaos", PortraitShaders.FILL).use().apply {
            set("uTransform", IDENTITY)
            texture("uLayer", 0, GLES30.GL_TEXTURE_2D, rough.texture)
            texture("uSpread", 1, GLES30.GL_TEXTURE_2D, spread)
            set("uRadius", radius * GAP, radius * GAP * aspect)
        }
        screen.draw()
        soft = ready.texture
    }

    private fun carry(name: String, from: Int, side: Int): Int {
        val target = pool.get("${name}_agora", side, side)
        target.bind()
        program("levar", PortraitShaders.CARRY).use().apply {
            set("uTransform", IDENTITY)
            texture("uTex", 0, GLES30.GL_TEXTURE_2D, from)
            texture("uMotion", 1, GLES30.GL_TEXTURE_2D, motion)
            set("uEdge", 8f / PortraitTracker.GRAY_SIDE, MotionField.BLOCKS.toFloat())
        }
        screen.draw()
        return target.texture
    }

    private fun quad(name: String, width: Int, height: Int): QuadTarget {
        quads[name]?.let { if (it.width == width && it.height == height) return it else it.release() }
        return QuadTarget(width, height).also { quads[name] = it }
    }

    private fun guided(image: RenderTarget, side: Int): Int {
        val scale = side.toFloat() / maxOf(image.width, image.height)
        val width = (image.width * scale).toInt()
        val height = (image.height * scale).toInt()
        if (canGuide) {
            runCatching {
                val a = quad("a", width, height)
                val b = quad("b", width, height)
                a.bind()
                program("somas", PortraitShaders.STATS).use().apply {
                    set("uTransform", IDENTITY)
                    texture("uImage", 0, GLES30.GL_TEXTURE_2D, image.texture)
                    texture("uMask", 1, GLES30.GL_TEXTURE_2D, mask)
                }
                screen.draw()
                around(a, b, a, NEAR)
                val raw = pool.get("coeficientes_brutos", width, height, GLES30.GL_RGBA16F)
                raw.bind()
                program("coeficientes", PortraitShaders.COEFFICIENTS).use().apply {
                    set("uTransform", IDENTITY)
                    a.textures.forEachIndexed { i, t -> texture("u$i", i, GLES30.GL_TEXTURE_2D, t) }
                    set("uLoose", LOOSE)
                }
                screen.draw()
                // Só a primeira das quatro interessa daqui em diante.
                b.bind()
                average(IntArray(4) { raw.texture }, 1f / width, 0f, NEAR / 2 + 1)
                a.bind()
                average(b.textures, 0f, 1f / height, NEAR / 2 + 1)
                return a.textures[0]
            }.onFailure { canGuide = false }
        }
        return pool.get("coeficientes", 4, 4, GLES30.GL_RGBA16F).also { it.clear(0f, 0f, 0f, NO_GUIDE) }.texture
    }

    private fun around(from: QuadTarget, through: QuadTarget, to: QuadTarget, reach: Int) {
        through.bind()
        average(from.textures, 1f / from.width, 0f, reach)
        to.bind()
        average(through.textures, 0f, 1f / from.height, reach)
    }

    private fun average(from: IntArray, stepX: Float, stepY: Float, reach: Int) {
        program("media", PortraitShaders.AROUND).use().apply {
            set("uTransform", IDENTITY)
            from.forEachIndexed { i, t -> texture("u$i", i, GLES30.GL_TEXTURE_2D, t) }
            set("uStep", stepX, stepY)
            set("uReach", reach.toFloat())
        }
        screen.draw()
    }

    private fun layer(name: String, image: RenderTarget, background: Boolean, width: Int, height: Int): Int {
        val target = pool.get("camada_$name", width, height, GLES30.GL_RGBA16F, reduced = true)
        target.bind()
        program("camada_$name", PortraitShaders.layer(background)).use().apply {
            set("uTransform", IDENTITY)
            texture("uImage", 0, GLES30.GL_TEXTURE_2D, image.texture)
            texture("uMask", 1, GLES30.GL_TEXTURE_2D, mask)
            texture("uCoefficients", 2, GLES30.GL_TEXTURE_2D, coefficients)
            if (background) set("uWide", log2(maxOf(image.width, image.height) / WIDE_CELLS))
        }
        screen.draw()
        target.reduce()
        return target.texture
    }

    /** Entrega ao programa do quadro o que ele precisa para juntar. @param presence de 0 (imagem intacta) a 1. */
    fun give(program: GlProgram, firstUnit: Int, presence: Float) {
        program.texture("uSoft", firstUnit, GLES30.GL_TEXTURE_2D, soft)
        program.texture("uMask", firstUnit + 1, GLES30.GL_TEXTURE_2D, mask)
        program.texture("uCoefficients", firstUnit + 2, GLES30.GL_TEXTURE_2D, coefficients)
        program.texture("uSubject", firstUnit + 3, GLES30.GL_TEXTURE_2D, subject)
        program.texture("uBehind", firstUnit + 4, GLES30.GL_TEXTURE_2D, behind)
        program.set("uGrain", GRAIN)
        program.set("uPresence", presence)
    }

    /** Devolve a memória da GPU: o retrato não está mais na tela. */
    fun rest() {
        pool.release()
        quads.values.forEach { it.release() }
        quads.clear()
    }

    fun release() {
        rest()
        programs.values.forEach { it.release() }
        programs.clear()
        GlTextures.delete(rawMask, rawSpread, motion)
        rawMask = 0
        rawSpread = 0
        motion = 0
    }

    companion object {
        /** O raio do desfoque no máximo, em relação à largura da imagem. */
        const val MAX_BLUR = 0.058f
        private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        private const val GAP = 0.16f
        private const val NEAR = 5
        private const val LOOSE = 5e-4f
        private const val GRAIN = 0.012f
        private const val WIDE_CELLS = 28f
        private const val NO_GUIDE = 10f
    }
}
