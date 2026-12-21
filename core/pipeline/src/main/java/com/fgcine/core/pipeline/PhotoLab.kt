package com.fgcine.core.pipeline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Rect
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import com.fgcine.core.pipeline.gl.EglScope
import com.fgcine.core.pipeline.gl.GlProgram
import com.fgcine.core.pipeline.gl.GlTextures
import com.fgcine.core.pipeline.gl.RenderTarget
import com.fgcine.core.pipeline.gl.Screen
import com.fgcine.core.pipeline.gl.Shaders
import com.fgcine.core.pipeline.gl.Shaders.Feature
import java.nio.ByteBuffer
import java.util.EnumSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Um look pronto para a GPU. */
class LookTable(val size: Int, val rgba: ByteArray, val strength: Float)

/** Onde está a pessoa: 256×256 valores de 0 a 255, de cima para baixo. */
class SubjectMask(val values: ByteBuffer, val hasPerson: Boolean)

/**
 * O que fazer com uma foto depois que a câmera a entrega.
 * @param turnDegrees quanto girar para a direita até ela ficar em pé.
 * @param mirror espelha, como no visor da câmera frontal.
 * @param aspect largura sobre altura da foto final, já em pé; nulo mantém.
 * @param zoom recorte pelo centro além do zoom da câmera.
 * @param softness o desfoque do fundo, de 0 a 1; nulo não procura ninguém.
 * @param stamp uma figura para o canto de baixo (data, nome), e a largura dela em relação à da foto.
 */
class PhotoRecipe(
    val turnDegrees: Int = 0,
    val mirror: Boolean = false,
    val aspect: Float? = null,
    val zoom: Float = 1f,
    val look: LookTable? = null,
    val gains: FloatArray? = null,
    val softness: Float? = null,
    val stamp: Bitmap? = null,
    val stampWidth: Float = 0.4f,
) {
    /** Sem nada a fazer nos pixels, a foto da câmera segue intacta, sem perder qualidade. */
    val changesPixels: Boolean get() = mirror || aspect != null || zoom > 1.001f || look != null || gains != null || softness != null || stamp != null
}

/** Uma foto pronta e, no retrato, se havia alguém para destacar. */
class FinishedPhoto(val bitmap: Bitmap, val foundPerson: Boolean)

/**
 * O acabamento das fotos na GPU, com as mesmas contas do visor: o que se vê é o que sai. Tem a própria thread, para
 * não atrasar o visor nem a gravação.
 */
class PhotoLab {
    private val thread = HandlerThread("fg-revelacao").apply { start() }
    private val handler = Handler(thread.looper)
    private var egl: EglScope? = null
    private var screen: Screen? = null
    private val programs = HashMap<String, GlProgram>()
    private var maxTexture = 4_096

    private fun <T> onLab(block: () -> T): T {
        val done = CountDownLatch(1)
        var value: Result<T>? = null
        handler.post {
            value = runCatching {
                if (egl == null) {
                    egl = EglScope()
                    screen = Screen()
                    maxTexture = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0].coerceAtLeast(2_048)
                }
                checkNotNull(egl).makeIdle()
                block()
            }
            done.countDown()
        }
        check(done.await(TIMEOUT_S, TimeUnit.SECONDS)) { "O acabamento da foto demorou demais." }
        return checkNotNull(value).getOrThrow()
    }

    /**
     * Faz a foto final.
     * @param findSubject recebe a foto em 256×256 (RGBA, de cima para baixo) e diz onde está a pessoa.
     */
    fun finish(source: Bitmap, recipe: PhotoRecipe, findSubject: ((ByteBuffer) -> SubjectMask)? = null): FinishedPhoto = onLab {
        check(source.width <= maxTexture && source.height <= maxTexture) { "A foto é maior do que a GPU aceita." }
        val turned = recipe.turnDegrees % 180 != 0
        val uprightAspect = if (turned) source.height.toFloat() / source.width else source.width.toFloat() / source.height
        val (fw, fh) = crop(uprightAspect, recipe.aspect ?: uprightAspect, recipe.zoom)
        val uprightWidth = if (turned) source.height else source.width
        val uprightHeight = if (turned) source.width else source.height
        val width = ((uprightWidth * fw) / 2).roundToInt().coerceAtLeast(1) * 2
        val height = ((uprightHeight * fh) / 2).roundToInt().coerceAtLeast(1) * 2
        val matrix = TextureMath.transform(recipe.turnDegrees, recipe.mirror, if (turned) fh else fw, if (turned) fw else fh)
        val photo = upload(source)
        val trash = ArrayList<RenderTarget>()
        var mask = 0
        try {
            var soft: RenderTarget? = null
            var edges: RenderTarget? = null
            val softness = recipe.softness
            if (softness != null && findSubject != null) {
                val sample = RenderTarget(GlVideoPipeline.MASK_SIDE, GlVideoPipeline.MASK_SIDE).also { trash += it }
                sample.bind()
                draw(photo, TextureMath.upsideDown(matrix), EnumSet.noneOf(Feature::class.java), recipe)
                val subject = findSubject(sample.read())
                if (subject.hasPerson) {
                    mask = GlTextures.mask(GlVideoPipeline.MASK_SIDE, GlVideoPipeline.MASK_SIDE, subject.values)
                    val scale = SOFT_LONG_SIDE / maxOf(width, height).toFloat()
                    val sw = (width * minOf(scale, 1f)).roundToInt().coerceAtLeast(2)
                    val sh = (height * minOf(scale, 1f)).roundToInt().coerceAtLeast(2)
                    val guide = RenderTarget(sw, sh).also { trash += it }
                    guide.bind()
                    draw(photo, matrix, EnumSet.noneOf(Feature::class.java), recipe)
                    val refined = RenderTarget(sw, sh).also { trash += it }
                    refined.bind()
                    program("borda", Shaders.REFINE_MASK).use().apply {
                        set("uTransform", IDENTITY)
                        texture("uMask", 0, GLES30.GL_TEXTURE_2D, mask)
                        texture("uGuide", 1, GLES30.GL_TEXTURE_2D, guide.texture)
                        set("uCell", 0.8f / GlVideoPipeline.MASK_SIDE, 0.8f / GlVideoPipeline.MASK_SIDE)
                    }
                    checkNotNull(screen).draw()
                    val rough = RenderTarget(sw, sh).also { trash += it }
                    val final = RenderTarget(sw, sh).also { trash += it }
                    val radius = GlVideoPipeline.MAX_BLUR * softness.coerceIn(0f, 1f)
                    val aspect = sw.toFloat() / sh
                    bokeh(guide, rough, refined, radius, aspect, taps = 96f, glow = 8f)
                    bokeh(rough, final, refined, radius * 0.22f, aspect, taps = 32f, glow = 0f)
                    soft = final
                    edges = refined
                }
            }
            val target = RenderTarget(width, height).also { trash += it }
            target.bind()
            val features = EnumSet.noneOf(Feature::class.java)
            if (soft != null) features += Feature.SOFT_BACKGROUND
            if (recipe.gains != null) features += Feature.BALANCE
            if (recipe.look != null) features += Feature.LUT
            draw(photo, TextureMath.upsideDown(matrix), features, recipe, soft, edges, flipped = true)
            recipe.stamp?.let { stamp(it, recipe.stampWidth, width, height) }
            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            result.copyPixelsFromBuffer(target.read())
            FinishedPhoto(result, foundPerson = soft != null)
        } finally {
            trash.forEach { it.release() }
            GlTextures.delete(photo, mask, lookTexture)
            lookTexture = 0
        }
    }

    /**
     * Uma foto de dezenas de megapixels não cabe de uma vez na GPU: vai em pedaços. Só o que se faz ponto a ponto
     * (cor e recorte) vale aqui; ela continua na orientação em que a câmera a entregou.
     * @param aspect largura sobre altura nessa orientação.
     */
    fun finishLarge(jpeg: ByteArray, aspect: Float?, recipe: PhotoRecipe): Bitmap = onLab {
        val decoder = if (android.os.Build.VERSION.SDK_INT >= 31) {
            BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size)
        } else {
            @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
        }
        val full = checkNotNull(decoder) { "A foto não abriu." }
        val (fw, fh) = crop(full.width.toFloat() / full.height, aspect ?: (full.width.toFloat() / full.height), recipe.zoom)
        val width = (full.width * fw).roundToInt() / 2 * 2
        val height = (full.height * fh).roundToInt() / 2 * 2
        val left = (full.width - width) / 2
        val top = (full.height - height) / 2
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val features = EnumSet.noneOf(Feature::class.java)
        if (recipe.gains != null) features += Feature.BALANCE
        if (recipe.look != null) features += Feature.LUT
        try {
            for (y in 0 until height step TILE) {
                for (x in 0 until width step TILE) {
                    val w = minOf(TILE, width - x)
                    val h = minOf(TILE, height - y)
                    val piece = full.decodeRegion(Rect(left + x, top + y, left + x + w, top + y + h), BitmapFactory.Options())
                    if (features.isEmpty()) {
                        canvas.drawBitmap(piece, x.toFloat(), y.toFloat(), null)
                        piece.recycle()
                        continue
                    }
                    val texture = upload(piece)
                    val target = RenderTarget(w, h)
                    try {
                        target.bind()
                        draw(texture, TextureMath.upsideDown(TextureMath.transform(0, false)), features, recipe)
                        val done = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        done.copyPixelsFromBuffer(target.read())
                        canvas.drawBitmap(done, x.toFloat(), y.toFloat(), null)
                        done.recycle()
                    } finally {
                        target.release()
                        GlTextures.delete(texture)
                        piece.recycle()
                    }
                }
            }
        } finally {
            GlTextures.delete(lookTexture)
            lookTexture = 0
            full.recycle()
        }
        result
    }

    private fun crop(aspect: Float, wanted: Float, zoom: Float): Pair<Float, Float> {
        val z = 1f / zoom.coerceAtLeast(1f)
        return when {
            abs(aspect - wanted) < 0.005f -> z to z
            wanted > aspect -> z to z * aspect / wanted
            else -> z * wanted / aspect to z
        }
    }

    private fun upload(bitmap: Bitmap): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        RenderTarget.smooth(GLES30.GL_TEXTURE_2D)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        return ids[0]
    }

    private var lookTexture = 0

    private fun program(name: String, fragment: String): GlProgram = programs.getOrPut(name) { GlProgram(Shaders.VERTEX, fragment) }

    /** @param flipped o alvo é lido de baixo para cima: o fundo e a máscara, que não são, precisam virar junto. */
    private fun draw(
        photo: Int,
        matrix: FloatArray,
        features: EnumSet<Feature>,
        recipe: PhotoRecipe,
        soft: RenderTarget? = null,
        mask: RenderTarget? = null,
        flipped: Boolean = false,
    ) {
        val name = "foto$features$flipped"
        val source = Shaders.frame(features).let { if (flipped) Shaders.flipOutput(it) else it }
        val program = program(name, source).use()
        program.set("uTransform", matrix)
        program.texture("uTex", 0, GLES30.GL_TEXTURE_2D, photo)
        recipe.gains?.takeIf { Feature.BALANCE in features }?.let { program.set("uGain", it[0], it[1], it[2]) }
        recipe.look?.takeIf { Feature.LUT in features }?.let { look ->
            if (lookTexture == 0) lookTexture = GlTextures.lut(look.size, look.rgba)
            program.texture("uLut", 1, GLES30.GL_TEXTURE_3D, lookTexture)
            program.set("uLutStrength", look.strength.coerceIn(0f, 1f))
            program.set("uLutSize", look.size.toFloat())
        }
        if (soft != null && mask != null) {
            program.texture("uSoft", 2, GLES30.GL_TEXTURE_2D, soft.texture)
            program.texture("uMask", 3, GLES30.GL_TEXTURE_2D, mask.texture)
        }
        checkNotNull(screen).draw()
    }

    private fun bokeh(from: RenderTarget, to: RenderTarget, mask: RenderTarget, radius: Float, aspect: Float, taps: Float, glow: Float) {
        to.bind()
        program("fundo", Shaders.BOKEH).use().apply {
            set("uTransform", IDENTITY)
            texture("uTex", 0, GLES30.GL_TEXTURE_2D, from.texture)
            texture("uMask", 1, GLES30.GL_TEXTURE_2D, mask.texture)
            set("uRadius", radius, radius * aspect)
            set("uTaps", taps)
            set("uGlow", glow)
        }
        checkNotNull(screen).draw()
    }

    private fun stamp(figure: Bitmap, share: Float, width: Int, height: Int) {
        val w = (width * share).roundToInt()
        val h = w * figure.height / figure.width.coerceAtLeast(1)
        val margin = (minOf(width, height) * STAMP_MARGIN).roundToInt()
        val texture = upload(figure)
        // A figura já vem com a cor multiplicada pela transparência. O alvo está de cabeça para baixo: a base da foto
        // é o alto dele, e a primeira linha da figura fica para o lado do começo.
        GLES30.glViewport(margin, height - margin - h, w, h)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        program("carimbo", Shaders.STAMP).use().apply {
            set("uTransform", IDENTITY)
            texture("uTex", 0, GLES30.GL_TEXTURE_2D, texture)
        }
        checkNotNull(screen).draw()
        GLES30.glDisable(GLES30.GL_BLEND)
        GlTextures.delete(texture)
    }

    fun release() {
        handler.post {
            runCatching {
                programs.values.forEach { it.release() }
                programs.clear()
                screen?.release()
                egl?.release()
                egl = null
            }
        }
        thread.quitSafely()
    }

    companion object {
        /** Do carimbo à borda da foto, em relação ao lado menor dela. */
        const val STAMP_MARGIN = 0.035f
        private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        private const val SOFT_LONG_SIDE = 1_280f
        private const val TILE = 2_048
        private const val TIMEOUT_S = 25L
    }
}
