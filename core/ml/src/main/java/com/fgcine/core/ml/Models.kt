package com.fgcine.core.ml

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object Models {
    /** Abre um modelo guardado no APK. */
    fun open(context: Context, name: String): Interpreter {
        val bytes = context.assets.open("modelos/$name").use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes).position(0)
        return Interpreter(buffer, Interpreter.Options().setNumThreads(THREADS))
    }

    /** Dois processadores bastam: usar todos esquenta o celular e disputa com a gravação. */
    private const val THREADS = 2
}
