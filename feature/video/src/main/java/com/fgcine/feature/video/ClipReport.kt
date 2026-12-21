package com.fgcine.feature.video

import java.util.Locale
import kotlin.math.roundToInt

/** Tempo escrito para gente. */
object Clocks {
    /** O contador da gravação: "0:07", "12:34", "1:02:03". */
    fun counter(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1_000
        val hours = total / 3_600
        val minutes = total / 60 % 60
        val seconds = "%02d".format(Locale.ROOT, total % 60)
        return if (hours > 0) "$hours:${"%02d".format(Locale.ROOT, minutes)}:$seconds" else "$minutes:$seconds"
    }

    /** Uma duração numa frase: "8 segundos", "2 min 5 s", "1 h 20 min". */
    fun spoken(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 500) / 1_000
        return when {
            total < 60 -> if (total == 1L) "1 segundo" else "$total segundos"
            total < 3_600 -> "${total / 60} min" + if (total % 60 > 0) " ${total % 60} s" else ""
            else -> "${total / 3_600} h" + if (total % 3_600 / 60 > 0) " ${total % 3_600 / 60} min" else ""
        }
    }

    /** Quanto ainda cabe no celular: "2 h 35 min", "48 min", "menos de 1 min". */
    fun remaining(seconds: Long): String = when {
        seconds < 60 -> "menos de 1 min"
        seconds < 3_600 -> "${seconds / 60} min"
        seconds < 36_000 -> "${seconds / 3_600} h ${seconds % 3_600 / 60} min"
        else -> "${seconds / 3_600} h"
    }
}

/** O que dizer de um vídeo pronto: o que importa primeiro, e um problema só se houver. */
class ClipReport(val text: String, val hasProblem: Boolean) {
    companion object {
        fun of(result: ClipResult, target: Int): ClipReport {
            val plan = result.plan
            val head = when {
                plan.lapse -> "Time-lapse salvo: ${Clocks.spoken((result.durationSeconds * 1_000).toLong())} de vídeo."
                plan.slow -> "Câmera lenta salva: ${Clocks.spoken((result.durationSeconds * 1_000).toLong())} de vídeo."
                else -> "Vídeo salvo: ${Clocks.spoken((result.durationSeconds * 1_000).toLong())}."
            }
            if (plan.lapse) return ClipReport(head, false)
            val expected = if (plan.slow) plan.fps else target
            val problems = ArrayList<String>()
            result.rateChanges.lastOrNull()?.let { last ->
                val first = result.rateChanges.first()
                problems += "A câmera reduziu de ${first.fromFps} para ${last.toFps} quadros por segundo a partir de ${Clocks.counter(first.atSeconds * 1_000L)}, por causa do calor."
            } ?: run {
                if (result.averageFps > 0 && result.averageFps < expected * LOW_SHARE) problems += "A câmera ficou em ${result.averageFps.roundToInt()} quadros por segundo, abaixo dos $expected pedidos."
            }
            if (result.lostFrames > 0) problems += "${result.lostFrames} de ${result.frames} quadros não entraram no arquivo: o codificador não acompanhou. Use uma resolução ou taxa menor."
            // Um salto isolado não se vê; vários, sim.
            if (result.gaps > maxOf(2, result.frames / 500)) problems += "${result.gaps} saltos de quadro no meio do vídeo."
            result.syncProblem?.let { problems += it }
            result.problem?.let { problems += it }
            return ClipReport((listOf(head) + problems).joinToString(" "), problems.isNotEmpty())
        }

        private const val LOW_SHARE = 0.97
    }
}
