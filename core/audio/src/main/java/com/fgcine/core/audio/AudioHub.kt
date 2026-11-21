package com.fgcine.core.audio

/**
 * A captura única de microfone (seção 17.4): o Android não deixa dois gravadores usarem o microfone ao
 * mesmo tempo com segurança, então uma só captura alimenta todos os que precisam de som (o codificador
 * do vídeo, o reconhecedor do teleprompter). Liga quando o primeiro precisa e desliga quando o último sai.
 */
class AudioHub {
    private val lock = Any()
    private val sinks = LinkedHashMap<String, AudioCapture.Sink>()
    private var capture: AudioCapture? = null
    private var bootTime = true

    /** O microfone a usar quando a captura começar. Durante a captura, use [switchTo]. */
    @Volatile var route: MicRoute? = null

    val running: Boolean get() = synchronized(lock) { capture != null }
    val peakLeft: Float get() = capture?.peakLeft ?: 0f
    val peakRight: Float get() = capture?.peakRight ?: 0f
    val error: String? get() = capture?.error
    val routedDevice get() = capture?.routedDevice

    /**
     * Começa a mandar som para [sink]. @throws o erro do microfone, se ele não abrir.
     * @param clockIsBootTime o relógio dos carimbos: precisa ser o mesmo da câmera para o som ficar em sincronia.
     */
    fun attach(key: String, clockIsBootTime: Boolean, sink: AudioCapture.Sink) {
        synchronized(lock) {
            sinks[key] = sink
            val current = capture
            if (current != null && bootTime != clockIsBootTime) {
                // Outro relógio: reabre a captura, senão o som do vídeo sai fora de sincronia.
                current.stop()
                capture = null
            }
            bootTime = clockIsBootTime
            if (capture == null) {
                val created = AudioCapture(clockIsBootTime)
                try {
                    created.start(route) { samples, count, pts -> dispatch(samples, count, pts) }
                } catch (t: Throwable) {
                    sinks.remove(key)
                    runCatching { created.stop() }
                    throw t
                }
                capture = created
            }
        }
    }

    fun detach(key: String) {
        synchronized(lock) {
            sinks.remove(key)
            if (sinks.isEmpty()) {
                capture?.stop()
                capture = null
            }
        }
    }

    fun has(key: String): Boolean = synchronized(lock) { key in sinks }

    /** Troca de microfone sem parar ninguém. */
    fun switchTo(next: MicRoute) {
        route = next
        capture?.switchTo(next)
    }

    private fun dispatch(samples: ShortArray, count: Int, ptsUs: Long) {
        val targets = synchronized(lock) { sinks.values.toList() }
        for (sink in targets) runCatching { sink.onPcm(samples, count, ptsUs) }
    }
}
