package com.fgcine.core.storage

import android.media.ExifInterface
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Os dados que acompanham uma foto: data, ISO, obturador, lente e a posição em que ela deve ser vista. */
object PhotoExif {
    /** Quanto girar os pontos do arquivo para a direita até a foto ficar em pé. */
    fun turnDegrees(jpeg: ByteArray): Int = runCatching {
        when (ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }
    }.getOrDefault(0)

    /**
     * Passa os dados da foto da câmera para a que saiu do acabamento.
     * @param upright os pontos já foram girados: a foto nova não precisa mais ser virada.
     */
    fun copy(from: ByteArray, to: ByteArray, workDir: File, upright: Boolean): ByteArray = edit(to, workDir) { target ->
        val source = ExifInterface(ByteArrayInputStream(from))
        for (tag in KEPT_TAGS) source.getAttribute(tag)?.let { target.setAttribute(tag, it) }
        val orientation = if (upright) ExifInterface.ORIENTATION_NORMAL else source.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        target.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
    }

    /** Uma foto feita pelo app (noite, luz longa, durante o vídeo) não traz dado nenhum: escreve os que se sabe. */
    fun write(to: ByteArray, workDir: File, takenAtMs: Long, iso: Int?, exposureNs: Long?, focalLengthMm: Float?, apertureF: Float?): ByteArray = edit(to, workDir) { target ->
        val time = Instant.ofEpochMilli(takenAtMs).atZone(ZoneId.systemDefault())
        val date = time.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT))
        for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED)) target.setAttribute(tag, date)
        val offset = time.format(DateTimeFormatter.ofPattern("xxx", Locale.ROOT))
        target.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
        target.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        target.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        target.setAttribute(ExifInterface.TAG_SOFTWARE, "FG Cine")
        target.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        iso?.let { target.setAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS, it.toString()) }
        exposureNs?.let { target.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1e9).toString()) }
        focalLengthMm?.let { target.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 100).toInt()}/100") }
        apertureF?.let { target.setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
    }

    /** O sistema só grava estes dados num arquivo. Se algo falhar, a foto vale mais que os dados dela. */
    private fun edit(jpeg: ByteArray, workDir: File, change: (ExifInterface) -> Unit): ByteArray {
        val file = File(workDir, "foto_${UUID.randomUUID()}.jpg")
        return try {
            file.writeBytes(jpeg)
            val exif = ExifInterface(file.absolutePath)
            change(exif)
            exif.saveAttributes()
            file.readBytes()
        } catch (_: Exception) {
            jpeg
        } finally {
            file.delete()
        }
    }

    private val KEPT_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
    )
}
