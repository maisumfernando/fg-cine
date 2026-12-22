package com.fgcine.core.ml

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object Models {
    /**
     * Abre um modelo guardado no APK.
     * @param threads dois processadores bastam no uso contínuo: usar todos esquenta o celular e disputa com a gravação.
     */
    fun open(context: Context, name: String, threads: Int = 2): Interpreter {
        val bytes = context.assets.open("modelos/$name").use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes).position(0)
        return Interpreter(buffer, Interpreter.Options().setNumThreads(threads))
    }

    fun floats(count: Int): ByteBuffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
}
