package com.fgcine.core.audio

/**
 * A captura única de microfone: o Android não deixa dois gravadores usarem o microfone ao mesmo tempo com segurança,
 * então uma só captura alimenta todos os que precisam de som (o codificador do vídeo, o reconhecedor do
 * teleprompter, o medidor). Liga quando o primeiro precisa e desliga quando o último sai.
 */
class AudioHub {
    /** Quem ouve. Só é segurado por um instante: a thread do microfone passa por aqui a cada bloco de som. */
    private val listeners = Any()
    private val sinks = LinkedHashMap<String, AudioCapture.Sink>()

    /** Ligar e desligar o microfone, uma vez por vez. Pode demorar, e por isso nunca segura [listeners]. */
    private val control = Any()

    @Volatile private var capture: AudioCapture? = null
    private var bootTime = true

    /** O microfone a usar quando a captura começar. Durante a captura, use [switchTo]. */
    @Volatile var route: MicRoute? = null

    /** Ganho e filtro de vento, aplicados a tudo que se ouve e se grava. */
    val shaper = SoundShaper(AudioCapture.SAMPLE_RATE, AudioCapture.CHANNELS)

    val running: Boolean get() = capture != null
    val peakLeft: Float get() = capture?.peakLeft ?: 0f
    val peakRight: Float get() = capture?.peakRight ?: 0f
    val error: String? get() = capture?.error
    val routedDevice get() = capture?.routedDevice

    /**
     * Começa a mandar som para [sink]. @throws o erro do microfone, se ele não abrir.
     * @param clockIsBootTime o relógio dos carimbos: precisa ser o mesmo da câmera para o som ficar em sincronia.
     */
    fun attach(key: String, clockIsBootTime: Boolean, sink: AudioCapture.Sink) {
        synchronized(control) {
            synchronized(listeners) { sinks[key] = sink }
            val current = capture
            if (current != null && bootTime == clockIsBootTime) return
            // Outro relógio: reabre a captura, senão o som do vídeo sai fora de sincronia.
            capture = null
            current?.stop()
            bootTime = clockIsBootTime
            val created = AudioCapture(clockIsBootTime, shaper)
            try {
                created.start(route) { samples, count, pts -> dispatch(samples, count, pts) }
            } catch (t: Throwable) {
                synchronized(listeners) { sinks.remove(key) }
                runCatching { created.stop() }
                throw t
            }
            capture = created
        }
    }

    fun detach(key: String) {
        synchronized(control) {
            val last = synchronized(listeners) {
                sinks.remove(key)
                sinks.isEmpty()
            }
            if (!last) return
            val current = capture
            capture = null
            // Parar espera a thread do microfone acabar o bloco em que está. Se ela estivesse esperando por nós, os
            // dois ficariam parados até o tempo acabar, e encerrar uma gravação travava por um segundo e meio.
            current?.stop()
        }
    }

    fun has(key: String): Boolean = synchronized(listeners) { key in sinks }

    /** Troca de microfone sem parar ninguém. */
    fun switchTo(next: MicRoute) {
        route = next
        capture?.switchTo(next)
    }

    private fun dispatch(samples: ShortArray, count: Int, ptsUs: Long) {
        val targets = synchronized(listeners) { sinks.values.toList() }
        for (sink in targets) runCatching { sink.onPcm(samples, count, ptsUs) }
    }
}
