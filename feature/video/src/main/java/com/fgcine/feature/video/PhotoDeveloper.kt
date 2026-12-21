package com.fgcine.feature.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import com.fgcine.core.ml.PersonMask
import com.fgcine.core.pipeline.LookTable
import com.fgcine.core.pipeline.PhotoLab
import com.fgcine.core.pipeline.PhotoRecipe
import com.fgcine.core.pipeline.SubjectMask
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.storage.PhotoExif
import com.fgcine.core.storage.PrivateStore
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Como a foto deve ficar.
 * @param aspect largura sobre altura, com o celular deitado; em pé, a foto sai em pé.
 * @param softness o desfoque do retrato; nulo não é retrato.
 * @param stamp o texto do carimbo; nulo não tem.
 */
class PhotoFinish(
    val baseName: String,
    val project: String,
    val private: Boolean,
    val aspect: Float = 4f / 3f,
    val look: LookTable? = null,
    val softness: Float? = null,
    val mirror: Boolean = false,
    val stamp: String? = null,
)

/**
 * O que aconteceu com a foto.
 * @param note o que a pessoa precisa saber, se a foto não saiu como ela pediu.
 */
class DevelopedPhoto(val uri: Uri?, val note: String? = null)

/** Do que a câmera entregou à foto salva: recorte, look, retrato, carimbo e dados. Roda fora do disparo. */
class PhotoDeveloper(private val context: Context) {
    private val lab = PhotoLab()
    private val store = ClipStore(context)
    private val privates = PrivateStore(context)
    private var people: PersonMask? = null

    /** Uma por vez: duas fotos de dezenas de megapixels juntas não cabem na memória. */
    @Synchronized
    fun develop(raw: RawPhoto, finish: PhotoFinish): DevelopedPhoto {
        var note: String? = null
        val bytes = try {
            val made = if (raw.jpeg != null) fromJpeg(raw, raw.jpeg, finish) else fromFrame(raw, finish)
            note = made.second
            made.first
        } catch (t: Throwable) {
            Log.w(LOG_TAG, "acabamento da foto", t)
            // Sem o acabamento, a foto ainda existe: vale mais guardá-la crua do que perdê-la.
            note = "A foto foi salva sem o acabamento: ${if (t is OutOfMemoryError) "faltou memória" else "a GPU não respondeu"}."
            raw.jpeg ?: return DevelopedPhoto(null, "A foto não pôde ser montada.")
        }
        val uri = runCatching {
            if (finish.private) Uri.fromFile(privates.savePhoto(finish.project, "${finish.baseName}.jpg", bytes)) else store.savePhoto(finish.baseName, bytes, 0, finish.project)
        }.onFailure { Log.w(LOG_TAG, "foto nao salva", it) }.getOrNull()
        return DevelopedPhoto(uri, if (uri == null) "A foto não foi salva. Confira o espaço livre." else note)
    }

    private fun fromJpeg(raw: RawPhoto, jpeg: ByteArray, finish: PhotoFinish): Pair<ByteArray, String?> {
        val turn = PhotoExif.turnDegrees(jpeg)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        check(bounds.outWidth > 0) { "A foto da câmera não abriu." }
        val recipe = recipe(raw, finish, turn, bounds.outWidth, bounds.outHeight)
        if (!recipe.changesPixels) return jpeg to null
        if (bounds.outWidth.toLong() * bounds.outHeight > LARGE_PIXELS) {
            // Uma foto enorme vai em pedaços e fica na posição em que a câmera a entregou; o arquivo diz como virar.
            val turned = turn % 180 != 0
            val aspect = recipe.aspect?.let { if (turned) 1f / it else it }
            val large = PhotoRecipe(look = recipe.look, gains = recipe.gains, zoom = recipe.zoom)
            if (aspect == null && !large.changesPixels && finish.stamp == null) return jpeg to null
            val bitmap = lab.finishLarge(jpeg, aspect, large)
            finish.stamp?.let { drawStamp(bitmap, stamp(it), turn) }
            return PhotoExif.copy(jpeg, compress(bitmap), context.cacheDir, upright = false) to null
        }
        val source = checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) { "A foto da câmera não abriu." }
        val finished = lab.finish(source, recipe, ::findPerson)
        source.recycle()
        return PhotoExif.copy(jpeg, compress(finished.bitmap), context.cacheDir, upright = true) to noteFor(finish, finished.foundPerson)
    }

    private fun fromFrame(raw: RawPhoto, finish: PhotoFinish): Pair<ByteArray, String?> {
        val frame = checkNotNull(raw.frame)
        val source = frame.toBitmap()
        // O recorte e o zoom já foram feitos quando os quadros se juntaram.
        val recipe = PhotoRecipe(raw.turnDegrees, mirror = raw.front && finish.mirror, look = finish.look, gains = raw.gains, softness = finish.softness, stamp = finish.stamp?.let(::stamp))
        val finished = lab.finish(source, recipe, ::findPerson)
        source.recycle()
        val info = raw.info
        return PhotoExif.write(compress(finished.bitmap), context.cacheDir, raw.takenAtMs, info.iso, info.exposureNs, info.focalLengthMm, info.apertureF) to noteFor(finish, finished.foundPerson)
    }

    private fun recipe(raw: RawPhoto, finish: PhotoFinish, turn: Int, width: Int, height: Int): PhotoRecipe {
        val standing = if (turn % 180 == 0) height > width else width > height
        val wanted = if (standing) 1f / finish.aspect else finish.aspect
        val now = if (turn % 180 == 0) width.toFloat() / height else height.toFloat() / width
        return PhotoRecipe(
            turnDegrees = turn,
            mirror = raw.front && finish.mirror,
            aspect = wanted.takeIf { kotlin.math.abs(it - now) > 0.01f },
            zoom = raw.crop,
            look = finish.look,
            gains = raw.gains,
            softness = finish.softness,
            stamp = finish.stamp?.let(::stamp),
        )
    }

    private fun noteFor(finish: PhotoFinish, foundPerson: Boolean): String? =
        if (finish.softness != null && !foundPerson) "Não encontrei uma pessoa na cena: a foto saiu sem desfoque." else null

    /** Se o reconhecimento falhar, a foto sai nítida e com o resto do acabamento, em vez de sair sem nada. */
    private fun findPerson(rgba: ByteBuffer): SubjectMask = try {
        val result = (people ?: PersonMask(context).also { people = it }).find(rgba, live = false)
        SubjectMask(result.values, result.hasPerson)
    } catch (t: Throwable) {
        Log.w(LOG_TAG, "a pessoa da foto nao foi procurada", t)
        SubjectMask(ByteBuffer.allocateDirect(PersonMask.SIDE * PersonMask.SIDE), false)
    }

    private fun compress(bitmap: Bitmap): ByteArray = ByteArrayOutputStream(bitmap.width * bitmap.height / 2).also {
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)
        bitmap.recycle()
    }.toByteArray()

    /** O carimbo: letras claras com uma sombra leve, para ler em qualquer fundo. */
    private fun stamp(text: String): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 96f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.02f
            setShadowLayer(10f, 0f, 3f, 0x99000000.toInt())
        }
        val width = (paint.measureText(text) + 40).toInt().coerceIn(200, 3_000)
        // A largura do carimbo é fixa em relação à foto: um texto curto não pode ficar gigante.
        val canvasWidth = maxOf(width, STAMP_MIN_WIDTH)
        return Bitmap.createBitmap(canvasWidth, 150, Bitmap.Config.ARGB_8888).also { Canvas(it).drawText(text, 16f, 106f, paint) }
    }

    /** O carimbo numa foto que continua deitada no arquivo: desenhado virado, ele abre em pé junto com ela. */
    private fun drawStamp(photo: Bitmap, figure: Bitmap, turnDegrees: Int) {
        val turned = turnDegrees % 180 != 0
        val width = if (turned) photo.height else photo.width
        val height = if (turned) photo.width else photo.height
        val across = width * PhotoRecipe().stampWidth
        val tall = across * figure.height / figure.width
        val margin = minOf(width, height) * PhotoLab.STAMP_MARGIN
        Canvas(photo).apply {
            when (turnDegrees) {
                90 -> translate(0f, photo.height.toFloat())
                180 -> translate(photo.width.toFloat(), photo.height.toFloat())
                270 -> translate(photo.width.toFloat(), 0f)
            }
            rotate(-turnDegrees.toFloat())
            drawBitmap(figure, null, RectF(margin, height - margin - tall, margin + across, height - margin), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        figure.recycle()
    }

    fun release() {
        lab.release()
        people?.close()
    }

    private companion object {
        const val LOG_TAG = "FGCine"
        const val JPEG_QUALITY = 95
        const val LARGE_PIXELS = 20_000_000L
        const val STAMP_MIN_WIDTH = 1_000
    }
}
