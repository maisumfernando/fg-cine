package com.fgcine.core.pipeline

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow

/** Como o zoom vai até onde se pediu. */
enum class ZoomMove {
    /** Já está lá: câmera nova, foto prestes a sair. */
    JUMP,

    /** Um dedo guia: o zoom anda junto, na velocidade dele. */
    FOLLOW,

    /** Um toque num botão: sai devagar, atravessa e chega devagar. */
    GLIDE,
}

/**
 * O zoom que se vê, em movimento contínuo. As contas são em oitavas (cada uma dobra o zoom): é como o olho sente, e de 1× a 2×
 * leva o mesmo que de 2× a 4×. Usar de uma thread só.
 */
class ZoomGlide(start: Float = 1f) {
    private var at = log2(start)
    private var speed = 0f
    private var goal = at
    private var following = false

    // A curva do toque: posição e velocidade de saída, duração e quanto já passou.
    private var fromAt = at
    private var fromSpeed = 0f
    private var length = 0f
    private var passed = 0f

    val zoom: Float get() = 2f.pow(at)
    val target: Float get() = 2f.pow(goal)
    var moving = false
        private set

    fun go(zoom: Float, how: ZoomMove) {
        val wanted = log2(zoom.coerceAtLeast(0.01f))
        if (how != ZoomMove.JUMP && moving && wanted == goal && following == (how == ZoomMove.FOLLOW)) return
        goal = wanted
        when (how) {
            ZoomMove.JUMP -> {
                at = goal
                speed = 0f
                moving = false
            }
            ZoomMove.FOLLOW -> {
                following = true
                moving = moving || abs(goal - at) > STILL
            }
            ZoomMove.GLIDE -> {
                following = false
                fromAt = at
                fromSpeed = speed
                length = (SHORTEST_S + SECONDS_PER_OCTAVE * abs(goal - at)).coerceAtMost(LONGEST_S)
                passed = 0f
                moving = abs(goal - at) > STILL || abs(speed) > STILL
            }
        }
    }

    /** Anda [seconds] e devolve o zoom de agora. */
    fun advance(seconds: Float): Float {
        if (!moving) return zoom
        val dt = seconds.coerceIn(0f, 0.1f)
        if (following) {
            // Uma mola sem balanço: tira os degraus do toque sem deixar o zoom para trás do dedo.
            val gap = at - goal
            val push = speed + FOLLOW_RATE * gap
            val fade = exp(-FOLLOW_RATE * dt)
            at = goal + (gap + push * dt) * fade
            speed = (speed - FOLLOW_RATE * push * dt) * fade
            if (abs(at - goal) < STILL && abs(speed) < STILL_SPEED) settle()
        } else {
            passed += dt
            if (passed >= length) settle() else {
                val (p, v) = curve(passed)
                at = p
                speed = v
            }
        }
        return zoom
    }

    private fun settle() {
        at = goal
        speed = 0f
        moving = false
    }

    /** A curva de quinto grau que sai da posição e da velocidade de agora e chega parada, sem tranco em nenhuma das pontas. */
    private fun curve(time: Float): Pair<Float, Float> {
        val t = (time / length).coerceIn(0f, 1f)
        val d = goal - fromAt
        val v = fromSpeed * length
        val c3 = 10 * d - 6 * v
        val c4 = -15 * d + 8 * v
        val c5 = 6 * d - 3 * v
        val p = fromAt + t * (v + t * t * (c3 + t * (c4 + t * c5)))
        return p to (v + t * t * (3 * c3 + t * (4 * c4 + t * 5 * c5))) / length
    }

    /**
     * O menor zoom por que se passa nos próximos [seconds]. A câmera leva alguns quadros para obedecer: abrindo a imagem, o
     * pedido precisa ir na frente, porque o que ela não captou não há como mostrar.
     */
    fun lowestWithin(seconds: Float): Float {
        if (!moving) return zoom
        if (following) {
            // Não se sabe para onde o dedo vai: sobra uma margem dos dois lados, e mais se ele já está abrindo.
            return 2f.pow(minOf(at, goal, at + speed * seconds) - FINGER_ROOM)
        }
        var lowest = at
        for (i in 1..4) lowest = minOf(lowest, curve(passed + seconds * i / 4).first)
        return 2f.pow(lowest)
    }

    private companion object {
        const val STILL = 0.0006f
        const val STILL_SPEED = 0.01f

        /** O zoom fica menos de um décimo de segundo atrás do dedo. */
        const val FOLLOW_RATE = 24f
        const val FINGER_ROOM = 0.09f
        const val SHORTEST_S = 0.42f
        const val SECONDS_PER_OCTAVE = 0.26f
        const val LONGEST_S = 1.25f
    }
}

/**
 * O zoom que se vê enquanto a lente mais aberta não chega. A imagem que se tem não mostra nada além da borda dela: abrir mais que
 * isso deixaria uma moldura em volta. Então a imagem abre só um pouco, cada vez mais devagar, e quando a lente chega ela alcança o
 * zoom pedido numa curva só.
 */
internal class ZoomLeash {
    /** Quanto o que se vê está atrás do pedido, em logaritmo. */
    private var behind = 0f
    private var releasedAtNs = 0L

    /** A lente ainda não chegou. @param edge o zoom em que a imagem que se tem enche a tela. */
    fun held(zoom: Float, edge: Float): Float {
        val beyond = ln(edge / zoom)
        behind = if (beyond <= 0f) 0f else beyond - GIVE * (1f - exp(-beyond / GIVE))
        releasedAtNs = 0L
        return zoom * exp(behind)
    }

    /** A lente chegou. */
    fun free(zoom: Float, nowNs: Long): Float {
        if (behind == 0f) return zoom
        if (releasedAtNs == 0L) releasedAtNs = nowNs
        val t = ((nowNs - releasedAtNs) / CATCH_UP_NS.toFloat()).coerceIn(0f, 1f)
        if (t >= 1f) behind = 0f
        return zoom * exp(behind * (1f - t * t * t * (t * (t * 6f - 15f) + 10f)))
    }

    fun reset() {
        behind = 0f
        releasedAtNs = 0L
    }

    companion object {
        /** O máximo que a imagem abre além da borda: 5%, que são 2,5% de cada lado. */
        private const val GIVE = 0.05f
        const val CATCH_UP_NS = 560_000_000L
    }
}

/**
 * A câmera leva alguns quadros para obedecer. Quando se começa a abrir a imagem, os primeiros quadros ainda vêm fechados, e não há
 * como mostrar o que eles não têm. O que se vê fica um pouco atrás do pedido e o alcança aos poucos, em vez de esperar e pular.
 */
internal class ZoomLag {
    /** Quanto o que se vê está atrás do pedido, em logaritmo. */
    private var behind = 0f
    private var atNs = 0L

    val catching: Boolean get() = behind > 0f

    /** @param zoom o pedido. @param available o zoom do quadro que está na mão: dá para fechar mais que ele, e não menos. */
    fun shown(zoom: Float, available: Float, nowNs: Long): Float {
        val missing = ln(available / zoom).coerceAtLeast(0f)
        val seconds = ((nowNs - atNs) / 1e9f).coerceIn(0f, 0.1f)
        atNs = nowNs
        behind = maxOf(missing, behind * exp(-seconds / EASE_S))
        if (behind < 0.0004f) behind = 0f
        return zoom * exp(behind)
    }

    fun reset() {
        behind = 0f
    }

    private companion object {
        const val EASE_S = 0.09f
    }
}
