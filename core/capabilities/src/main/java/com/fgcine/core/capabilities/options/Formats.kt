package com.fgcine.core.capabilities.options

import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import kotlinx.serialization.Serializable

/** Por onde a imagem passa da câmera ao arquivo. */
@Serializable
enum class RouteKind {
    /** Pela GPU: aceita look, proporção, log e branco em Kelvin. */
    GPU,

    /** Da câmera direto ao codificador: alcança formatos que a câmera não anuncia, mas a imagem sai como veio. */
    DIRETO,

    /** Pela GPU, com a câmera em alta velocidade: ela entrega [FormatRoute.cameraFps] e o app fica com uma parte. */
    ALTA_VELOCIDADE,
}

/**
 * Como um formato é gravado neste aparelho.
 * @param recipe o pedido de fabricante que faz a câmera entregar a taxa; vazio é o pedido comum.
 * @param cameraFps a taxa pedida à câmera, quando é maior que a do arquivo.
 * @param onlyMime o único codificador que gravou esse formato com a imagem certa, se for o caso.
 * @param bridged pela GPU, mas pedido à câmera como se fosse para o codificador: é como a GPU alcança um tamanho não anunciado.
 * @param viewCrop que parte do visor o arquivo mostra, quando a câmera fecha o quadro só na gravação. O visor fecha igual.
 */
@Serializable
data class FormatRoute(val kind: RouteKind, val recipe: String = "", val cameraFps: Int = 0, val onlyMime: String? = null, val bridged: Boolean = false, val viewCrop: Float = 1f) {
    /** Um formato que a câmera não anuncia, liberado por um teste feito aqui: se falhar, sai da lista. */
    val beyondAnnounced: Boolean get() = kind == RouteKind.DIRETO || bridged
}

/** O que já se mediu nesta câmera além do que ela anuncia. As chaves são as de [FormatRules.key]. */
data class FormatKnowledge(val proven: Map<String, FormatRoute> = emptyMap(), val refused: Set<String> = emptySet())

enum class RateState {
    PRONTA,

    /** A câmera não anuncia, mas pode ter: escolher faz o app testar na hora. */
    TESTAR,

    /** Já foi testada aqui e a câmera não entregou. */
    RECUSADA,

    /** Existe, mas outra escolha (look, proporção, log) a impede agora. Escolher desfaz o impedimento. */
    IMPEDIDA,
}

data class RateOption(val fps: Int, val state: RateState, val route: FormatRoute? = null)

/** Que resoluções e taxas cada câmera oferece, e por qual caminho. */
object FormatRules {
    private val sizes = listOf(
        ResolutionOption(3840, 2160, "4K"),
        ResolutionOption(2720, 1536, "2,7K"),
        ResolutionOption(1920, 1080, "1080p"),
        ResolutionOption(1280, 720, "720p"),
    )
    private val rates = listOf(24, 25, 30, 60)

    fun key(width: Int, height: Int, fps: Int): String = "${width}x$height@$fps"

    private fun encoderHandles(profile: DeviceProfile, width: Int, height: Int): Boolean {
        val all = profile.encoders.filter { it.mime == Mime.HEVC || it.mime == Mime.AVC }
        return all.isEmpty() || all.any { it.maxWidth >= width && it.maxHeight >= height }
    }

    /** O que a câmera anuncia: tamanho, taxa fixa e quadros curtos o bastante. */
    private fun announced(camera: CameraFacts, width: Int, height: Int, fps: Int): Boolean {
        val top = camera.maxFpsAt(width, height)
        return camera.hasVideoSize(width, height) && camera.hasFixedRange(fps) && (top == null || top >= fps * 0.98)
    }

    /** O caminho de um formato, ou nulo se ele não é possível (ou ainda não foi comprovado). */
    fun route(camera: CameraFacts, width: Int, height: Int, fps: Int, known: FormatKnowledge): FormatRoute? {
        if (announced(camera, width, height, fps)) return FormatRoute(RouteKind.GPU)
        known.proven[key(width, height, fps)]?.let { return it }
        // 60 quadros de uma câmera que só anuncia 30, mas tem câmera lenta: ela entrega 120 e o app usa metade.
        val fast = camera.highSpeed.filter { it.width == width && it.height == height && it.fpsMin == it.fpsMax && it.fpsMax % fps == 0 && it.fpsMax > fps }
            .minByOrNull { it.fpsMax }
        if (fps == FAST_RATE && fast != null) return FormatRoute(RouteKind.ALTA_VELOCIDADE, cameraFps = fast.fpsMax)
        return null
    }

    /** Vale a pena perguntar à câmera: formatos que aparelhos assim costumam gravar no app do fabricante. */
    private fun worthTesting(camera: CameraFacts, width: Int, height: Int, fps: Int): Boolean =
        width == 3840 && height == 2160 && (fps == 60 || (fps == 30 && !camera.hasVideoSize(width, height)))

    fun rates(profile: DeviceProfile, camera: CameraFacts, width: Int, height: Int, known: FormatKnowledge, needsGpu: Boolean = false): List<RateOption> =
        rates.mapNotNull { fps ->
            val route = route(camera, width, height, fps, known)
            when {
                route != null && needsGpu && route.kind == RouteKind.DIRETO -> RateOption(fps, RateState.IMPEDIDA, route)
                route != null -> RateOption(fps, RateState.PRONTA, route)
                !encoderHandles(profile, width, height) || !worthTesting(camera, width, height, fps) -> null
                key(width, height, fps) in known.refused -> RateOption(fps, RateState.RECUSADA)
                else -> RateOption(fps, RateState.TESTAR)
            }
        }

    fun sizes(profile: DeviceProfile, camera: CameraFacts, known: FormatKnowledge): List<ResolutionOption> =
        sizes.filter { size ->
            encoderHandles(profile, size.width, size.height) && rates(profile, camera, size.width, size.height, known).any { it.state != RateState.RECUSADA }
        }

    fun label(width: Int, height: Int): String = sizes.firstOrNull { it.width == width && it.height == height }?.label ?: "${height}p"

    /** O que precisa da GPU: recorte de proporção, log e look. O caminho direto não faz nada disso. */
    fun needsGpu(settings: VideoSettings): Boolean =
        Aspects.video(settings.videoAspect).id != Aspects.video.first().id || settings.logVideo || settings.lookId != null

    /**
     * Ajusta o pedido ao que a câmera faz agora: a resolução e a taxa só descem, nunca sobem sozinhas.
     * @param gpuOnly o modo só funciona pela GPU (time-lapse).
     */
    fun coerce(settings: VideoSettings, profile: DeviceProfile, camera: CameraFacts, known: FormatKnowledge, gpuOnly: Boolean = false): VideoSettings {
        val gpu = gpuOnly || needsGpu(settings)
        fun ready(size: ResolutionOption) = rates(profile, camera, size.width, size.height, known, gpu).filter { it.state == RateState.PRONTA }
        val usable = sizes.filter { encoderHandles(profile, it.width, it.height) && ready(it).isNotEmpty() }
        // Sem o tamanho pedido, vale mais o maior dos menores que mantém a taxa; se nenhum mantém, o maior deles. A
        // alta velocidade não conta aqui: ela desliga a estabilização, e isso só vale quando a pessoa escolhe.
        val smaller = usable.filter { it.width * it.height < settings.width * settings.height }
        val size = usable.firstOrNull { it.width == settings.width && it.height == settings.height }
            ?: smaller.firstOrNull { option -> ready(option).any { it.fps == settings.fps && it.route?.kind == RouteKind.GPU } }
            ?: smaller.firstOrNull()
            ?: usable.lastOrNull()
        val width = size?.width ?: settings.width
        val height = size?.height ?: settings.height
        val options = size?.let { ready(it) }.orEmpty()
        val fps = options.firstOrNull { it.fps == settings.fps }?.fps ?: options.lastOrNull { it.fps < settings.fps }?.fps ?: options.firstOrNull()?.fps ?: settings.fps
        val codecs = VideoOptions.codecs(profile)
        val wanted = settings.mime.takeIf { mime -> codecs.any { it.mime == mime } } ?: codecs.firstOrNull()?.mime ?: settings.mime
        val mime = route(camera, width, height, fps, known)?.onlyMime ?: wanted
        return settings.copy(width = width, height = height, fps = fps, mime = mime)
    }

    // ---------- câmera lenta ----------

    /** Uma velocidade de câmera lenta: grava a [fps] e toca a 30. */
    data class SlowOption(val width: Int, val height: Int, val fps: Int) {
        val factor: Int get() = fps / PLAYBACK_RATE
        val label: String get() = "$factor×"
    }

    /** As velocidades que a câmera anuncia, da menor para a maior, cada uma no maior tamanho que ela alcança. */
    fun slowMotion(camera: CameraFacts): List<SlowOption> =
        camera.highSpeed
            .filter { it.fpsMin == it.fpsMax && it.fpsMax in listOf(120, 240, 480, 960) }
            .groupBy { it.fpsMax }
            .map { (fps, entries) -> entries.maxBy { it.width * it.height }.let { SlowOption(it.width, it.height, fps) } }
            .sortedBy { it.fps }

    // ---------- time-lapse ----------

    /** Quantas vezes o tempo anda mais rápido no time-lapse. */
    val lapseSpeeds = listOf(5, 10, 15, 30, 60, 120, 300)

    /** De quanto em quanto tempo sai um quadro, em nanossegundos, para tocar a [playback] por segundo. */
    fun lapseIntervalNs(speed: Int, playback: Int = PLAYBACK_RATE): Long = speed * 1_000_000_000L / playback

    const val PLAYBACK_RATE = 30
    private const val FAST_RATE = 60
}
