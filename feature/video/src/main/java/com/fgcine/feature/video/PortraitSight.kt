package com.fgcine.feature.video

import android.content.Context
import android.util.Log
import com.fgcine.core.ml.DistanceMap
import com.fgcine.core.ml.PersonMask
import com.fgcine.core.pipeline.PortraitEyes
import com.fgcine.core.pipeline.SubjectMask
import java.nio.ByteBuffer

/**
 * Os olhos do retrato: acha a pessoa e mede a distância das coisas, com os modelos que vão no APK. No visor, começa pelo
 * recorte rápido e passa ao fino se o celular dá conta dele.
 */
internal class PortraitSight(private val context: Context, private val onPerson: (Boolean) -> Unit = {}) : PortraitEyes, AutoCloseable {
    private val people = Lazy { PersonMask(context) }
    private val distances = Lazy { DistanceMap(context) }

    /** Um modelo que só se abre quando é usado, e que não insiste se não abriu. */
    private class Lazy<T : AutoCloseable>(private val make: () -> T) {
        private var made: T? = null
        private var failed = false

        @Synchronized
        fun get(): T? {
            if (made == null && !failed) made = runCatching(make).onFailure { Log.w(LOG_TAG, "um modelo do retrato não abriu", it) }.getOrNull().also { failed = it == null }
            return made
        }

        @Synchronized
        fun close() {
            made?.close()
            made = null
            failed = true
        }
    }

    private var pace = SightPace()

    @Volatile override var side = PersonMask.QUICK
        private set

    override fun subject(rgba: ByteBuffer, side: Int): SubjectMask {
        val model = people.get()
        val found = model?.find(rgba, side)
        if (model != null) this.side = pace.after(side, model.lastMs)
        // Só depois de olhar: quem mostra o aviso não pisca entre uma cena e outra.
        onPerson(found?.hasPerson == true)
        return if (found == null) SubjectMask.nobody(side) else SubjectMask(side, found.values, found.hasPerson)
    }

    override fun distance(rgba: ByteBuffer, side: Int): FloatArray? = distances.get()?.measure(rgba, side)

    /** Uma foto pronta: sempre o recorte fino, com a distância. */
    fun study(rgba: ByteBuffer, side: Int): SubjectMask {
        val found = people.get()?.find(rgba, side) ?: return SubjectMask.nobody(side)
        // Sem a distância, a foto ainda sai: o fundo todo desfoca igual.
        val depth = if (found.hasPerson) runCatching { distance(rgba, side) }.onFailure { Log.w(LOG_TAG, "a distância da foto não foi medida", it) }.getOrNull() else null
        return SubjectMask(side, found.values, found.hasPerson, depth)
    }

    override fun close() {
        people.close()
        distances.close()
    }

    private companion object {
        const val LOG_TAG = "FGCine"
    }
}

/** Escolhe o tamanho do recorte ao vivo pelo tempo que ele leva neste celular. */
internal class SightPace {
    private var runs = 0
    private var average = 0f
    private var fineFailed = false

    /** @return o tamanho para a próxima imagem. */
    fun after(side: Int, ms: Long): Int {
        runs++
        // As primeiras de cada tamanho incluem a abertura do modelo.
        if (runs <= WARM_UP) return side
        average = if (runs == WARM_UP + 1) ms.toFloat() else average + (ms - average) * 0.15f
        if (runs < WARM_UP + SAMPLE) return side
        val next = when {
            side == PersonMask.QUICK && !fineFailed && average <= ROOM_FOR_FINE_MS -> PersonMask.FINE
            side == PersonMask.FINE && average > TOO_SLOW_MS -> PersonMask.QUICK.also { fineFailed = true }
            else -> side
        }
        if (next != side) runs = 0
        return next
    }

    private companion object {
        const val WARM_UP = 3
        const val SAMPLE = 12

        /** O fino leva pouco mais que o dobro. Acima disto, ele passaria dos 60 ms, e o recorte ficaria para trás. */
        const val ROOM_FOR_FINE_MS = 26f
        const val TOO_SLOW_MS = 66f
    }
}
