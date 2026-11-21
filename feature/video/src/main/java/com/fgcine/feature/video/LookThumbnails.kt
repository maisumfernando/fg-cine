package com.fgcine.feature.video

import android.graphics.Bitmap
import com.fgcine.core.color.Lut
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** As miniaturas dos looks: a mesma imagem passada por cada tabela de cor. */
object LookThumbnails {
    fun grade(pixels: IntArray, width: Int, height: Int, lut: Lut): Bitmap {
        val out = IntArray(pixels.size)
        val rgb = FloatArray(3)
        for (i in pixels.indices) {
            val c = pixels[i]
            lut.sample(((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f, rgb)
            out[i] = (0xFF shl 24) or (channel(rgb[0]) shl 16) or (channel(rgb[1]) shl 8) or channel(rgb[2])
        }
        return Bitmap.createBitmap(out, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun channel(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255)

    /**
     * Uma cena desenhada para quando a câmera não entrega imagem: céu em degradê, sol, morro com folhas,
     * um rosto (tom de pele) e sombra. Tem as cores que mais mostram a diferença entre os looks.
     */
    fun sampleScene(width: Int, height: Int): IntArray = IntArray(width * height) { i ->
        val x = (i % width) / width.toFloat()
        val y = (i / width) / height.toFloat()
        var r: Float
        var g: Float
        var b: Float
        if (y < 0.55f) {
            // Céu: azul em cima, quente perto do horizonte.
            val t = y / 0.55f
            r = 0.30f + 0.55f * t
            g = 0.52f + 0.30f * t
            b = 0.88f - 0.20f * t
            val sun = exp(-((x - 0.72f) * (x - 0.72f) + (y - 0.38f) * (y - 0.38f)) / 0.004f)
            r += sun * 0.6f
            g += sun * 0.5f
            b += sun * 0.2f
        } else {
            // Morro com folhas, mais escuro embaixo.
            val t = (y - 0.55f) / 0.45f
            r = 0.22f - 0.12f * t
            g = 0.48f - 0.28f * t
            b = 0.20f - 0.10f * t
        }
        // Rosto: tom de pele com luz lateral.
        val face = sqrt((x - 0.32f) * (x - 0.32f) * 1.6f + (y - 0.62f) * (y - 0.62f))
        if (face < 0.16f) {
            val light = 1f - (x - 0.2f).coerceIn(0f, 0.3f)
            r = 0.86f * light
            g = 0.62f * light
            b = 0.50f * light
        }
        (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }
}
