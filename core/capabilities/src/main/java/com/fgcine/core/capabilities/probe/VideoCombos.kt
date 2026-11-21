package com.fgcine.core.capabilities.probe

import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.FeatureCatalog
import com.fgcine.core.capabilities.model.FpsRange

enum class SessionMode { NORMAL, ALTA_VELOCIDADE, DURACAO_MANUAL }

/** Por onde os quadros passam até o codificador. */
enum class VideoRoute {
    /** Câmera direto para o codificador. */
    DIRETO,

    /** Câmera → textura → GPU → codificador: o caminho real do app (seção 4.3). */
    GPU,

    /** Prévia e codificador juntos, como os apps de câmera comuns gravam em alta velocidade. */
    PREVIA_E_CODIFICADOR,
}

data class VideoCombo(
    val label: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val mode: SessionMode,
    val fpsRange: FpsRange,
    val route: VideoRoute = VideoRoute.DIRETO,
)

/** Decide quais gravações de 3 segundos fazem sentido para uma câmera, da mais importante para a menos. */
object VideoCombos {
    private const val UHD_W = 3840
    private const val UHD_H = 2160
    private const val QHD_W = 2720
    private const val QHD_H = 1536
    private const val FHD_W = 1920
    private const val FHD_H = 1080

    /** Gravações em sessão normal. @param includeGpu testa também o caminho real pela GPU. */
    fun plan(camera: CameraFacts, includeGpu: Boolean = false): List<VideoCombo> {
        val combos = mutableListOf<VideoCombo>()
        if (camera.hasVideoSize(UHD_W, UHD_H)) {
            val fourK = normal(camera, FeatureCatalog.LABEL_4K30, UHD_W, UHD_H, 30)
            fourK?.let(combos::add)
            if (includeGpu && fourK != null) combos += fourK.copy(label = FeatureCatalog.LABEL_4K30_GPU, route = VideoRoute.GPU)
            twentyFour(camera)?.let(combos::add)
            normal(camera, FeatureCatalog.LABEL_4K60, UHD_W, UHD_H, 60)?.let(combos::add)
            if (includeGpu) normal(camera, FeatureCatalog.LABEL_1080P60, FHD_W, FHD_H, 60)?.let(combos::add)
        } else {
            val baseline = largestUpTo1080p(camera)?.let { (w, h) ->
                normal(camera, if (w == FHD_W && h == FHD_H) FeatureCatalog.LABEL_1080P30 else "${h}p30", w, h, 30)
            }
            baseline?.let(combos::add)
            if (includeGpu && baseline != null) combos += baseline.copy(label = "${baseline.label} pela GPU", route = VideoRoute.GPU)
            // Sem 4K, o preset de talking head usa o maior 16:9 que a câmera tiver.
            largestWide(camera)?.let { size ->
                normal(camera, "${size.first}x${size.second}p30", size.first, size.second, 30)?.let(combos::add)
            }
        }
        return combos
    }

    /**
     * Só na câmera principal. O app da Huawei grava 4K a 60, embora a Camera2 anuncie 4K só até 30,
     * então aqui o pedido é feito mesmo sem o anúncio. Os relatórios já mostraram que nenhum pedido de até 30 fps escapa do
     * limite de calor, mas 60, 120 e 240 fps não caíram. Falta ver se o limite é pela taxa pedida:
     * 4K pedindo faixas até 60 e, para comparar, 2.7K e 1080p a 30 no mesmo estado em que 1080p a 60
     * passou. Se o limite depender da resolução, 2.7K pode manter a taxa com mais detalhe do que 1080p.
     */
    fun planThirtyFpsDiagnosis(camera: CameraFacts): List<VideoCombo> {
        val options = mutableListOf<VideoCombo>()
        if (camera.hasVideoSize(UHD_W, UHD_H)) {
            camera.fpsRanges.filter { it.max == 60 }.sortedBy { it.min }.forEach { range ->
                options += VideoCombo("4K faixa ${range.min}-60", UHD_W, UHD_H, 60, SessionMode.NORMAL, range)
            }
        }
        if (camera.hasVideoSize(QHD_W, QHD_H) && camera.hasFixedRange(30)) {
            options += VideoCombo("2.7K30 de comparação", QHD_W, QHD_H, 30, SessionMode.NORMAL, FpsRange(30, 30))
        }
        if (camera.hasVideoSize(FHD_W, FHD_H) && camera.hasFixedRange(30)) {
            options += VideoCombo("1080p30 de comparação", FHD_W, FHD_H, 30, SessionMode.NORMAL, FpsRange(30, 30))
        }
        return options
    }

    /** Alta velocidade fica separada: é o teste que pode derrubar a câmera do sistema, então roda por último. */
    fun planHighSpeed(camera: CameraFacts): List<VideoCombo> = listOfNotNull(
        slowMotion(camera, FeatureCatalog.LABEL_1080P120, 120),
        slowMotion(camera, FeatureCatalog.LABEL_1080P240, 240),
    )

    private fun largestUpTo1080p(camera: CameraFacts): Pair<Int, Int>? =
        camera.videoSizes
            .filter { it.width <= FHD_W && it.height <= FHD_H }
            .maxByOrNull { it.width * it.height }
            ?.let { it.width to it.height }

    private fun largestWide(camera: CameraFacts): Pair<Int, Int>? =
        camera.videoSizes
            .filter { it.width > FHD_W && kotlin.math.abs(it.width.toDouble() / it.height - 16.0 / 9.0) < 0.03 }
            .maxByOrNull { it.width * it.height }
            ?.let { it.width to it.height }

    /** Faixa de fps de que a sessão precisa. Prefere a fixa; aceita a variável com o mesmo teto. */
    private fun rangeFor(camera: CameraFacts, fps: Int): FpsRange? =
        camera.fpsRanges.firstOrNull { it.min == fps && it.max == fps }
            ?: camera.fpsRanges.filter { it.max == fps }.maxByOrNull { it.min }

    private fun normal(camera: CameraFacts, label: String, width: Int, height: Int, fps: Int): VideoCombo? {
        val maxFps = camera.maxFpsAt(width, height)
        if (maxFps != null && maxFps < fps * 0.98) return null
        val range = rangeFor(camera, fps) ?: return null
        return VideoCombo(label, width, height, fps, SessionMode.NORMAL, range)
    }

    /** 24 fps fixos se existirem; senão, tenta impor a duração de quadro com controle manual. */
    private fun twentyFour(camera: CameraFacts): VideoCombo? {
        if (camera.hasFixedRange(24)) {
            return VideoCombo(FeatureCatalog.LABEL_4K24, UHD_W, UHD_H, 24, SessionMode.NORMAL, FpsRange(24, 24))
        }
        val canForce = "MANUAL_SENSOR" in camera.capabilities &&
            "OFF" in camera.aeModes
        if (!canForce) return null
        return VideoCombo(FeatureCatalog.LABEL_4K24_MANUAL, UHD_W, UHD_H, 24, SessionMode.DURACAO_MANUAL, FpsRange(24, 24))
    }

    /** Prefere 1080p; sem isso, testa o maior tamanho do aparelho para aquela taxa. */
    private fun slowMotion(camera: CameraFacts, label1080: String, fps: Int): VideoCombo? {
        if (camera.hasHighSpeed(FHD_W, FHD_H, fps)) {
            val entry = camera.highSpeed.filter { it.width == FHD_W && it.height == FHD_H && it.fpsMax == fps }.maxBy { it.fpsMin }
            return VideoCombo(label1080, FHD_W, FHD_H, fps, SessionMode.ALTA_VELOCIDADE, FpsRange(entry.fpsMin, entry.fpsMax), VideoRoute.PREVIA_E_CODIFICADOR)
        }
        if (camera.hasVideoSize(FHD_W, FHD_H)) {
            val maxFps = camera.maxFpsAt(FHD_W, FHD_H)
            if ((maxFps == null || maxFps >= fps * 0.98) && camera.hasFixedRange(fps)) {
                return VideoCombo(label1080, FHD_W, FHD_H, fps, SessionMode.NORMAL, FpsRange(fps, fps))
            }
        }
        val alternative = camera.highSpeed.filter { it.fpsMax == fps }.maxByOrNull { it.width * it.height } ?: return null
        val entry = camera.highSpeed
            .filter { it.width == alternative.width && it.height == alternative.height && it.fpsMax == fps }
            .maxBy { it.fpsMin }
        return VideoCombo("${alternative.height}p$fps", alternative.width, alternative.height, fps, SessionMode.ALTA_VELOCIDADE, FpsRange(entry.fpsMin, entry.fpsMax), VideoRoute.PREVIA_E_CODIFICADOR)
    }

    /** Taxa de bits do teste: generosa, sem passar de 150 Mbps. O limite do codificador é aplicado depois. */
    fun bitrateBps(width: Int, height: Int, fps: Int): Int =
        (width.toLong() * height * fps * 2 / 5).coerceIn(8_000_000L, 150_000_000L).toInt()

    /** Tempo aproximado de um teste de vídeo, com abertura de sessão e encerramento. */
    const val COMBO_ESTIMATE_MS = 4_400L
    const val RECORD_MS = 3_000L
}
