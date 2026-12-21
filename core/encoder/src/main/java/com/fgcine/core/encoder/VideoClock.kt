package com.fgcine.core.encoder

import kotlin.math.abs

/**
 * Som e imagem só ficam juntos se os carimbos dos dois estiverem no mesmo relógio. O som é carimbado no
 * relógio do sensor da câmera. A imagem que passa pela GPU também. Mas quando a câmera entrega os quadros
 * direto ao codificador, o Android pode converter o carimbo para o outro relógio do sistema (o que para
 * enquanto o aparelho dorme), e aí o som entraria atrasado pelo tempo que o aparelho já dormiu desde que
 * foi ligado. Aqui se descobre, pelo primeiro quadro de cada gravação, em que relógio a imagem chegou.
 */
object VideoClock {
    /** Dois carimbos do mesmo quadro diferem menos que isto (quadros vizinhos ficam a 8 ms ou mais). */
    private const val SAME_FRAME_US = 500L
    private const val MAX_ARRIVAL_LAG_US = 5_000_000L

    /**
     * @param firstVideoPtsUs o carimbo do primeiro quadro que saiu do codificador.
     * @param sensorTimestampsNs carimbos dos últimos quadros como a câmera informou, no relógio do sensor.
     * @param bootMinusMonoNs quanto o relógio que conta o sono está à frente do que não conta, agora.
     * @param nowBootNs o instante atual no relógio que conta o sono.
     * @param sensorIsBootTime o relógio do sensor (e do som) é o que conta o sono.
     * @return quanto somar aos carimbos do som para ficarem no relógio da imagem, em microssegundos.
     */
    fun audioShiftUs(
        firstVideoPtsUs: Long,
        sensorTimestampsNs: LongArray,
        bootMinusMonoNs: Long,
        nowBootNs: Long,
        sensorIsBootTime: Boolean,
    ): Long {
        // Só existe conversão quando o sensor usa o relógio que conta o sono, e só importa se os dois diferem.
        if (!sensorIsBootTime || bootMinusMonoNs < 1_000_000L) return 0L
        val shiftUs = -(bootMinusMonoNs / 1_000)
        var same = Long.MAX_VALUE
        var converted = Long.MAX_VALUE
        for (stamp in sensorTimestampsNs) {
            if (stamp <= 0L) continue
            same = minOf(same, abs(stamp / 1_000 - firstVideoPtsUs))
            converted = minOf(converted, abs((stamp - bootMinusMonoNs) / 1_000 - firstVideoPtsUs))
        }
        if (same <= SAME_FRAME_US && same <= converted) return 0L
        if (converted <= SAME_FRAME_US) return shiftUs
        // Sem o carimbo do próprio quadro para comparar: um quadro não chega antes de ser captado, então
        // vale o relógio em que ele chegou há pouco tempo, e não no futuro.
        val lagConverted = (nowBootNs - bootMinusMonoNs) / 1_000 - firstVideoPtsUs
        return if (lagConverted in -SAME_FRAME_US..MAX_ARRIVAL_LAG_US) shiftUs else 0L
    }

    /**
     * Em que relógio os carimbos da câmera estão de verdade: no que conta o sono do aparelho ou no que não conta. Há
     * câmeras que declaram um e usam o outro. Acreditar na declaração faria a gravação esperar quadros que parecem do
     * passado, ou deixaria o som longe da imagem pelo tempo que o aparelho dormiu.
     * @param latestNs o carimbo do último quadro que a câmera entregou; zero se ainda não houve nenhum.
     * @return verdadeiro para o relógio que conta o sono.
     */
    fun isBootTime(latestNs: Long, nowBootNs: Long, nowMonoNs: Long, declared: Boolean): Boolean {
        // Aparelho que quase não dormiu: os dois relógios marcam o mesmo, e tanto faz.
        if (latestNs <= 0L || nowBootNs - nowMonoNs < CLOCKS_APART_NS) return declared
        // Um quadro acabou de chegar: no relógio dele, ele é de há pouco.
        val boot = nowBootNs - latestNs in -FUTURE_SLACK_NS..RECENT_NS
        val mono = nowMonoNs - latestNs in -FUTURE_SLACK_NS..RECENT_NS
        return if (boot == mono) declared else boot
    }

    private const val CLOCKS_APART_NS = 100_000_000L
    private const val FUTURE_SLACK_NS = 50_000_000L
    private const val RECENT_NS = 2_000_000_000L

    /**
     * O que se mediu de um clipe pronto, em microssegundos. -1 = não medido.
     * @param videoUs do primeiro ao último quadro no arquivo.
     * @param stampUs do primeiro ao último quadro mandado ao codificador, pelos carimbos da câmera.
     * @param wallUs o tempo que de fato passou entre esses mesmos dois quadros.
     */
    data class Spans(
        val videoUs: Long,
        val stampUs: Long,
        val wallUs: Long,
        val audioFirstUs: Long,
        val audioEndUs: Long,
        val hasAudio: Boolean,
    )

    private const val MIN_CLIP_US = 2_000_000L
    private const val SYNC_LIMIT_US = 400_000L
    private const val SPEED_LIMIT = 0.02

    /**
     * Confere um clipe pronto: a duração da imagem bate com o tempo que a gravação levou de verdade, e o som
     * começa e termina junto com ela. @return o aviso para a tela, ou nulo se está tudo certo.
     */
    fun problem(spans: Spans): String? {
        if (spans.videoUs < MIN_CLIP_US) return null
        if (spans.wallUs > 0 && spans.stampUs > 0) {
            val drift = spans.stampUs - spans.wallUs
            if (abs(drift) > maxOf(SYNC_LIMIT_US, (spans.wallUs * SPEED_LIMIT).toLong())) {
                val percent = "%.1f".format(java.util.Locale.ROOT, abs(drift) * 100.0 / spans.wallUs).replace('.', ',')
                val how = if (drift < 0) "mais rápida" else "mais lenta"
                return "A imagem deste vídeo ficou $percent% $how que o tempo real " +
                    "(${seconds(spans.stampUs)} de imagem para ${seconds(spans.wallUs)} de gravação). O som pode não acompanhar."
            }
        }
        if (!spans.hasAudio) return null
        if (spans.audioFirstUs < 0) return "Este vídeo ficou sem som no arquivo."
        if (spans.audioFirstUs > SYNC_LIMIT_US) {
            return "O som deste vídeo começa ${seconds(spans.audioFirstUs)} depois da imagem. Confira a sincronia antes de usar."
        }
        val end = spans.audioEndUs - spans.videoUs
        if (abs(end) > SYNC_LIMIT_US) {
            val how = if (end > 0) "depois" else "antes"
            return "O som deste vídeo termina ${seconds(abs(end))} $how da imagem. Confira a sincronia antes de usar."
        }
        return null
    }

    private fun seconds(us: Long): String = "%.1f s".format(java.util.Locale.ROOT, us / 1_000_000.0).replace('.', ',')
}
