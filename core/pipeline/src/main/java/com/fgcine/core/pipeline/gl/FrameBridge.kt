package com.fgcine.core.pipeline.gl

import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.opengl.EGLDisplay
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import androidx.opengl.EGLExt
import com.fgcine.core.pipeline.FrameClock

/**
 * Outra porta para a imagem da câmera chegar à GPU.
 *
 * A porta comum é uma textura, e para ela o Android só repassa à câmera os tamanhos que ela anuncia: um pedido de 4K a
 * uma frontal que anuncia 1080p chega lá como 1080p. Para um codificador de vídeo, o pedido passa como veio. Esta porta se
 * apresenta como um codificador, recebe os quadros e os mostra à GPU sem copiá-los.
 *
 * Tudo aqui roda na thread da GPU.
 * @param sensorClock o carimbo do último quadro como a câmera o informou; zero se ainda não houve nenhum.
 */
internal class FrameBridge(private val display: EGLDisplay, width: Int, height: Int, handler: Handler, private val sensorClock: () -> Long, onFrame: () -> Unit) {
    private class Held(val image: Image, var fence: Long)

    private val reader = ImageReader.newInstance(width, height, ImageFormat.PRIVATE, MAX_IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_VIDEO_ENCODE)

    /** Os quadros que a GPU ainda pode estar lendo: só voltam para a câmera depois disso. */
    private val held = ArrayDeque<Held>()
    private var shiftNs = 0L
    private var clockKnown = false

    val surface: Surface = reader.surface

    init {
        reader.setOnImageAvailableListener({ onFrame() }, handler)
    }

    /** Põe o próximo quadro na textura. @return o carimbo dele no relógio da câmera, ou nulo se não havia quadro. */
    fun next(textureId: Int): Long? {
        val image = reader.acquireNextImage() ?: return null
        held.addLast(Held(image, 0L))
        val buffer = checkNotNull(image.hardwareBuffer) { "A imagem da câmera veio sem conteúdo." }
        val shown = try {
            EGLExt.eglCreateImageFromHardwareBuffer(display, buffer)
        } finally {
            buffer.close()
        }
        checkNotNull(shown) { "A GPU não leu a imagem da câmera." }
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        EGLExt.glEGLImageTargetTexture2DOES(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, shown)
        // A textura guarda a própria referência: o nome já pode ir embora.
        EGLExt.eglDestroyImageKHR(display, shown)
        return image.timestamp + shift(image.timestamp)
    }

    /** Quem se apresenta como codificador recebe os carimbos no relógio dos codificadores, que nem sempre é o da câmera. */
    private fun shift(frameNs: Long): Long {
        if (!clockKnown) {
            val sensor = sensorClock()
            shiftNs = FrameClock.shiftNs(frameNs, sensor, SystemClock.elapsedRealtimeNanos() - System.nanoTime())
            clockKnown = sensor > 0L
        }
        return shiftNs
    }

    /** O quadro já foi desenhado em tudo: os anteriores voltam para a câmera. O último fica, porque ainda pode ser redesenhado. */
    fun drawn() {
        held.lastOrNull()?.let { if (it.fence == 0L) it.fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0) }
        while (held.size > 1) giveBack(held.removeFirst())
    }

    private fun giveBack(done: Held) {
        if (done.fence != 0L) {
            GLES30.glClientWaitSync(done.fence, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, FENCE_WAIT_NS)
            GLES30.glDeleteSync(done.fence)
        }
        runCatching { done.image.close() }
    }

    fun close() {
        reader.setOnImageAvailableListener(null, null)
        while (held.isNotEmpty()) giveBack(held.removeFirst())
        reader.close()
    }

    private companion object {
        const val MAX_IMAGES = 5
        const val FENCE_WAIT_NS = 30_000_000L
    }
}
