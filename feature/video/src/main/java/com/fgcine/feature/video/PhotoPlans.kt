package com.fgcine.feature.video

import com.fgcine.core.camera.ManualControls
import kotlin.math.abs
import kotlin.math.roundToInt

/** Que tamanho de foto pedir. Sempre 4:3, que é o sensor inteiro; a proporção escolhida é recortada depois. */
internal object PhotoSizes {
    /** O maior até este tanto: é o que o sensor entrega misturando pontos vizinhos, com menos ruído e rápido. */
    private const val STANDARD_PIXELS = 13_000_000L

    /** Menos que isto não é alta resolução. */
    const val HIGH_RES_PIXELS = 24_000_000L

    private fun fourThree(sizes: List<Pair<Int, Int>>) = sizes.filter { abs(it.first.toFloat() / it.second - 4f / 3f) < 0.02f }

    private fun area(size: Pair<Int, Int>) = size.first.toLong() * size.second

    fun standard(sizes: List<Pair<Int, Int>>): Pair<Int, Int>? {
        val good = fourThree(sizes)
        return good.filter { area(it) <= STANDARD_PIXELS }.maxByOrNull(::area) ?: good.minByOrNull(::area) ?: sizes.maxByOrNull(::area)
    }

    fun largest(sizes: List<Pair<Int, Int>>): Pair<Int, Int>? = fourThree(sizes).maxByOrNull(::area) ?: sizes.maxByOrNull(::area)

    /** Quantos megapixels a mais a câmera tem guardados, ou nulo se a foto comum já é tudo. */
    fun highResMegapixels(sizes: List<Pair<Int, Int>>): Int? = largest(sizes)?.let(::area)?.takeIf { it >= HIGH_RES_PIXELS }?.let { (it / 1e6).roundToInt() }
}

/**
 * Como fazer uma foto noturna.
 * @param lift quanto levantar as sombras.
 */
data class NightPlan(val frames: Int, val iso: Int, val exposureNs: Long, val lift: Float) {
    companion object {
        /**
         * @param light a luz que a câmera usa no automático: ISO vezes obturador em milissegundos. Quanto mais, mais escuro.
         * @param steady o celular está apoiado.
         */
        fun of(light: Double, steady: Boolean, isoTop: Int, isoBottom: Int): NightPlan {
            val dark = light >= VERY_DARK
            // Na mão, um quadro mais longo que isto já sai tremido; apoiado, a luz pode entrar por mais tempo.
            val longest = if (steady) 400.0 else if (dark) 100.0 else 66.0
            val wanted = light.coerceAtLeast(1_000.0) * if (dark) 2.0 else 1.4
            val iso = (wanted / longest).coerceIn(isoBottom.toDouble(), isoTop.toDouble())
            val exposureMs = (wanted / iso).coerceIn(4.0, longest)
            val frames = if (steady) 8 else if (dark) 12 else 9
            return NightPlan(frames, iso.roundToInt(), (exposureMs * 1e6).toLong(), if (dark) 1.1f else 0.7f)
        }

        /** ISO 3200 a 1/30 s no automático. */
        private const val VERY_DARK = 100_000.0
    }
}

/** A exposição de cada quadro da luz longa. */
internal object LightPlan {
    /** @return nulo quando o automático já serve. */
    fun exposure(scene: LightScene, light: Double, iso: IntRange): ManualControls? {
        val (longestMs, share, isoTop) = when (scene) {
            LightScene.CARROS -> Triple(250.0, 0.8, 800)
            LightScene.PINTURA -> Triple(125.0, 0.5, 400)
            LightScene.AGUA -> return null
            LightScene.ESTRELAS -> Triple(1_000.0, 1.6, 3_200)
        }
        val wanted = light.coerceAtLeast(200.0) * share
        val value = (wanted / longestMs).coerceIn(iso.first.toDouble(), minOf(iso.last, isoTop).toDouble())
        val exposureMs = (wanted / value).coerceIn(4.0, longestMs)
        return ManualControls(iso = value.roundToInt(), exposureNs = (exposureMs * 1e6).toLong())
    }
}
