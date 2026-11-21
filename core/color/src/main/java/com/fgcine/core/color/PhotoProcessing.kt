package com.fgcine.core.color

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/**
 * O acabamento da foto depois que a câmera entrega o JPEG: recorte na proporção escolhida, look e
 * desvirar a imagem (a rotação passa a valer nos pixels). Sem recorte nem look, o JPEG fica intacto,
 * sem recompressão. Os dados da foto (data, ISO, obturador, lente, local) são mantidos.
 */
object PhotoProcessing {
    /**
     * @param aspectRatio a proporção pedida, na forma deitada (16:9 = 1,78); nula não recorta. Com o
     * celular em pé a foto sai em pé, na proporção invertida, igual ao visor.
     * @param workDir pasta para os arquivos temporários de copiar os dados da foto.
     */
    fun process(jpeg: ByteArray, lut: Lut?, strength: Float, aspectRatio: Float?, workDir: File, quality: Int = JPEG_QUALITY): ByteArray {
        if (lut == null && aspectRatio == null) return jpeg
        val original = File(workDir, "foto_${UUID.randomUUID()}.jpg")
        val result = File(workDir, "foto_${UUID.randomUUID()}_final.jpg")
        try {
            original.writeBytes(jpeg)
            val exif = runCatching { ExifInterface(original.absolutePath) }.getOrNull()
            val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) ?: ExifInterface.ORIENTATION_NORMAL
            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            var bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true }) ?: return jpeg
            // O recorte vem antes do look e do giro: menos pixels para processar e menos memória.
            if (aspectRatio != null) bitmap = cropCenter(bitmap, rawAspect(bitmap.width, bitmap.height, degrees, aspectRatio))
            if (lut != null) grade(bitmap, lut, strength)
            if (degrees != 0f) {
                val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
                if (turned !== bitmap) bitmap.recycle()
                bitmap = turned
            }
            val width = bitmap.width
            val height = bitmap.height
            result.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            bitmap.recycle()
            if (exif != null) copyExif(exif, result, width, height)
            return result.readBytes()
        } finally {
            original.delete()
            result.delete()
        }
    }

    /**
     * A proporção do recorte nos pixels como vieram da câmera. A foto final fica na orientação do
     * visor: em pé, a proporção pedida (deitada) se inverte; e girar 90° troca largura e altura.
     */
    private fun rawAspect(width: Int, height: Int, degrees: Float, aspectRatio: Float): Float {
        val turned = degrees == 90f || degrees == 270f
        val finalWidth = if (turned) height else width
        val finalHeight = if (turned) width else height
        val finalAspect = if (finalHeight > finalWidth) 1f / aspectRatio else aspectRatio
        return if (turned) 1f / finalAspect else finalAspect
    }

    private fun cropCenter(bitmap: Bitmap, aspect: Float): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val current = w.toFloat() / h
        if (kotlin.math.abs(current - aspect) < 0.005f) return bitmap
        val (cw, ch) = if (aspect > current) w to (w / aspect).roundToInt() else (h * aspect).roundToInt() to h
        val cropped = Bitmap.createBitmap(bitmap, (w - cw) / 2, (h - ch) / 2, cw.coerceIn(1, w), ch.coerceIn(1, h))
        // A cópia recortada precisa ser editável para o look.
        val mutable = if (cropped.isMutable) cropped else cropped.copy(Bitmap.Config.ARGB_8888, true).also { if (it !== cropped) cropped.recycle() }
        if (mutable !== bitmap) bitmap.recycle()
        return mutable
    }

    private fun grade(bitmap: Bitmap, lut: Lut, strength: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        val rgb = FloatArray(3)
        val s = strength.coerceIn(0f, 1f)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = row[x]
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                lut.sample(r, g, b, rgb)
                val nr = ((r + (rgb[0] - r) * s) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val ng = ((g + (rgb[1] - g) * s) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val nb = ((b + (rgb[2] - b) * s) * 255f + 0.5f).toInt().coerceIn(0, 255)
                row[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    /** Os dados da foto original vão para a nova; a orientação passa a ser "normal", porque os pixels já giraram. */
    private fun copyExif(source: ExifInterface, target: File, width: Int, height: Int) {
        runCatching {
            val out = ExifInterface(target.absolutePath)
            for (tag in KEPT_TAGS) source.getAttribute(tag)?.let { out.setAttribute(tag, it) }
            out.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            out.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            out.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            out.saveAttributes()
        }
    }

    private const val JPEG_QUALITY = 95

    private val KEPT_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    )
}
