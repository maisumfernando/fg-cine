package com.fgcine.core.capabilities.options

import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.floor
import kotlin.math.tan

@Serializable
enum class QualityPreset(val label: String, val factor: Double) {
    PADRAO("Padrão", 0.20),
    ALTA("Alta", 0.32),
    MAXIMA("Máxima", 0.40),
}

@Serializable
enum class MicChoice(val label: String) {
    AUTOMATICO("Automático"),
    CELULAR("Do celular"),
    BLUETOOTH("Bluetooth"),
}

/** O que o usuário escolheu. Vale para a câmera em uso depois de passar por [VideoOptions.coerce]. */
@Serializable
data class VideoSettings(
    val width: Int = 3840,
    val height: Int = 2160,
    val fps: Int = 24,
    val mime: String = Mime.HEVC,
    val quality: QualityPreset = QualityPreset.ALTA,
    val gopSeconds: Double = 1.0,
    val stabilization: Boolean = true,
    val audioKbps: Int = 256,
    val darkScreenWhileRecording: Boolean = false,
    val keepRateWhenHot: Boolean = true,
    val micChoice: MicChoice = MicChoice.AUTOMATICO,
    /** Preferências da tela da câmera, guardadas junto para sobreviver ao app fechar. */
    val mode: String = "VIDEO",
    val grid: Boolean = false,
    val peaking: Boolean = false,
    val zebra: Boolean = false,
    val histogram: Boolean = false,
    val lookId: String? = null,
    val lookStrength: Float = 1f,
    val photoTimer: Int = 0,
    /** Troca sozinho para a lente macro quando o objeto fica perto demais para a principal focar. */
    val macroAuto: Boolean = true,
    /** Proporção das fotos ("4:3", "16:9"...): recorte de verdade, e o visor mostra o recorte. */
    val photoAspect: String = "4:3",
    /** Proporção dos vídeos: fora de 16:9 o quadro é recortado pela GPU. */
    val videoAspect: String = "16:9",
    /** No modo Pro, os controles manuais valem para fotos (verdadeiro) ou para vídeos. */
    val proPhoto: Boolean = false,
    /** Foto natural: uma foto só, pedindo à câmera o mínimo de processamento, em qualidade máxima. */
    val naturalPhoto: Boolean = false,
    /** Vídeo em FG Flat (o "log" do app): arquivo plano e sem look, para tratar na edição. */
    val logVideo: Boolean = false,
    /** Com o log, o visor mostra a imagem corrigida. */
    val logViewCorrected: Boolean = true,
    /** Projeto ativo: vai no nome dos arquivos e vira um álbum. Vazio usa os nomes padrão. */
    val projectName: String = "",
    /** Os últimos projetos usados, para trocar num toque. */
    val recentProjects: List<String> = emptyList(),
    /** Onde salvar fotos e vídeos novos: falso = galeria do celular (padrão); verdadeiro = álbum privado do app. */
    val privateCapture: Boolean = false,
    /** Depois de 3 minutos parado (sem gravar), a câmera descansa para não esquentar. Toque volta. */
    val standbyEnabled: Boolean = true,
    /** Ouvir comandos de voz ("gravar vídeo", "parar gravação"...) com a câmera aberta. Usa o microfone. */
    val voiceCommands: Boolean = false,
    /** Flash das fotos: "OFF", "AUTO", "ON" ou "TORCH" (luz contínua). A luz do vídeo não é guardada. */
    val photoFlash: String = "OFF",
    /** Câmera lenta: quantos quadros por segundo a câmera grava (o vídeo toca a 30). */
    val slowFps: Int = 120,
    /** Time-lapse: quantas vezes mais rápido o tempo passa. */
    val lapseSpeed: Int = 10,
    /** Foto com todos os pontos do sensor (dezenas de megapixels) em vez da mistura de 4 em 1. */
    val photoHighRes: Boolean = false,
    /** A selfie sai espelhada, como aparece no visor. */
    val mirrorSelfie: Boolean = true,
    /** Fotografa sozinho quando alguém sorri. */
    val smileShutter: Boolean = false,
    /** O nível do horizonte no visor. */
    val level: Boolean = false,
    /** Taxa real, temperatura, bateria e espaço sobre o visor. */
    val technicalData: Boolean = false,
    val shutterSound: Boolean = true,
    /** Quanto o fundo do retrato desfoca, de 0 a 1. */
    val portraitBlur: Float = 0.6f,
    /** A cena da luz longa (ver LightScene). */
    val lightScene: String = "CARROS",
    /** O carimbo das fotos: vazio (nenhum), "DATA" ou "TEXTO". */
    val stamp: String = "",
    val stampText: String = "",
    /** Ganho do microfone, em decibéis. */
    val micGainDb: Int = 0,
    val windCut: Boolean = false,
    /** Mostra o nível do som antes de gravar, com o microfone já ligado. */
    val soundMeter: Boolean = true,
)

/** Uma proporção, sempre na forma deitada: largura sobre altura. */
data class AspectOption(val id: String, val label: String, val ratio: Float)

object Aspects {
    val photo = listOf(
        AspectOption("4:3", "4:3", 4f / 3f),
        AspectOption("3:2", "3:2", 3f / 2f),
        AspectOption("16:9", "16:9", 16f / 9f),
        AspectOption("1:1", "1:1", 1f),
        AspectOption("21:9", "21:9", 21f / 9f),
    )
    val video = listOf(
        AspectOption("16:9", "16:9", 16f / 9f),
        AspectOption("21:9", "21:9", 21f / 9f),
        AspectOption("4:3", "4:3", 4f / 3f),
        AspectOption("1:1", "1:1", 1f),
    )

    fun photo(id: String): AspectOption = photo.firstOrNull { it.id == id } ?: photo.first()
    fun video(id: String): AspectOption = video.firstOrNull { it.id == id } ?: video.first()

    /**
     * Quanto da imagem da câmera fica, em cada eixo, para chegar à proporção pedida pelo centro.
     * @return fração da largura e da altura (1 = inteira).
     */
    fun crop(sourceRatio: Float, targetRatio: Float): Pair<Float, Float> =
        if (targetRatio >= sourceRatio) 1f to (sourceRatio / targetRatio) else (targetRatio / sourceRatio) to 1f

    /** O tamanho do arquivo recortado, em múltiplos de 16 (o que os codificadores pedem), dentro do tamanho da câmera. */
    fun croppedSize(width: Int, height: Int, targetRatio: Float): Pair<Int, Int> {
        val (fw, fh) = crop(width.toFloat() / height, targetRatio)
        // O múltiplo de 16 mais próximo da proporção pedida, sem passar do quadro da câmera.
        fun near16(v: Float, limit: Int) = (kotlin.math.round(v / 16f).toInt() * 16).coerceIn(16, limit)
        return (if (fw >= 0.999f) width else near16(width * fw, width)) to (if (fh >= 0.999f) height else near16(height * fh, height))
    }
}

data class ResolutionOption(val width: Int, val height: Int, val label: String)

data class CodecOption(val mime: String, val label: String)

/**
 * Uma escolha da bandeja de lentes. [digital] é um recorte (2× da principal, 10× da tele); [macro] é a
 * lente que foca mais perto, com o recorte que deixa o enquadramento parecido com o da principal.
 */
data class LensOption(
    val label: String,
    val cameraId: String,
    val zoomRatio: Float,
    val digital: Boolean = false,
    val macro: Boolean = false,
    /** Quanto a câmera desta lente vale na régua sem zoom nenhum, pelo ângulo dela: 1 é a principal. */
    val factor: Float = 1f,
)

/**
 * O que a interface pode oferecer, sempre a partir do [DeviceProfile]: nada aqui supõe um aparelho.
 * O que não está na lista não aparece na tela (seção 3.1).
 */
object VideoOptions {
    private val candidateCodecs = listOf(CodecOption(Mime.HEVC, "HEVC"), CodecOption(Mime.AVC, "H.264"))

    val gopOptions = listOf(0.5, 1.0, 2.0)
    val audioOptions = listOf(256, 320)

    fun codecs(profile: DeviceProfile): List<CodecOption> =
        candidateCodecs.filter { profile.hardwareEncodersFor(it.mime).isNotEmpty() }
            .ifEmpty { candidateCodecs.filter { profile.encodersFor(it.mime).isNotEmpty() } }

    /** Limite real do codificador em uso: no Pura 80 Pro são 100 Mbps, não os 150 da especificação. */
    fun maxBitrateBps(profile: DeviceProfile, mime: String): Int =
        profile.hardwareEncodersFor(mime).maxOfOrNull { it.maxBitrateBps }
            ?: profile.encodersFor(mime).maxOfOrNull { it.maxBitrateBps }
            ?: Int.MAX_VALUE

    /** O que vai para o arquivo: o tamanho da câmera, recortado na proporção escolhida. */
    fun output(settings: VideoSettings): VideoSettings {
        val aspect = Aspects.video(settings.videoAspect)
        if (aspect.id == Aspects.video.first().id) return settings
        val (w, h) = Aspects.croppedSize(settings.width, settings.height, aspect.ratio)
        return settings.copy(width = w, height = h)
    }

    fun bitrateBps(settings: VideoSettings, maxBps: Int): Int {
        val out = output(settings)
        // 24 fps usam a mesma qualidade por quadro de 30: filme não merece menos dados.
        val pixelsPerSecond = out.width.toLong() * out.height * maxOf(settings.fps, 30)
        val codecFactor = if (settings.mime == Mime.AVC) 1.3 else 1.0
        val cap = maxOf(maxBps, MIN_BITRATE_BPS).toLong()
        val top = QualityPreset.entries.maxOf { it.factor }
        val wanted = if (pixelsPerSecond * top * codecFactor > cap) {
            // A qualidade mais alta passaria do limite do codificador do aparelho: ela fica no limite e as
            // outras descem na mesma proporção. Assim cada nível grava diferente do outro, e a tela não
            // mostra dois níveis com o mesmo número.
            Math.round(cap * settings.quality.factor / top)
        } else {
            (pixelsPerSecond * settings.quality.factor * codecFactor).toLong()
        }
        return wanted.coerceIn(MIN_BITRATE_BPS.toLong(), cap).toInt()
    }

    /** A qualidade mais alta neste formato já bate no limite do codificador do aparelho? */
    fun qualityIsCapped(settings: VideoSettings, maxBps: Int): Boolean {
        val out = output(settings)
        val pixelsPerSecond = out.width.toLong() * out.height * maxOf(settings.fps, 30)
        val codecFactor = if (settings.mime == Mime.AVC) 1.3 else 1.0
        return pixelsPerSecond * QualityPreset.entries.maxOf { it.factor } * codecFactor > maxOf(maxBps, MIN_BITRATE_BPS)
    }

    /**
     * Pílulas de zoom: só as lentes que o aparelho libera. A ultra-angular fica em uma câmera
     * própria; a tele é alcançada pelo zoom da câmera lógica, que troca de lente sozinha.
     */
    /**
     * @param calibratedTele o zoom em que o app viu a tele de verdade assumir, neste aparelho: vale mais
     * que o ajuste do aparelho e que a medida grosseira da sonda.
     */
    fun backLenses(profile: DeviceProfile, teleZoomFromOverride: Float? = null, calibratedTele: Float? = null): List<LensOption> {
        val main = profile.mainBack ?: return emptyList()
        val options = ArrayList<LensOption>()
        val mainFov = main.horizontalFovDeg
        if (mainFov != null) {
            val widest = profile.cameras
                .filter { it.isBack && it.usable && it.listed && !it.isLogical && it.id != main.id }
                .filter { (it.horizontalFovDeg ?: 0.0) > mainFov * 1.15 }
                .maxByOrNull { it.horizontalFovDeg ?: 0.0 }
            val wideFov = widest?.horizontalFovDeg
            if (widest != null && wideFov != null) {
                val ratio = tan(Math.toRadians(mainFov / 2)) / tan(Math.toRadians(wideFov / 2))
                options += LensOption(formatRatio(ratio), widest.id, 1f, factor = ratio.toFloat())
            }
        }
        options += LensOption("1×", main.id, 1f)
        val maxZoom = main.zoomRatioMax ?: 1f
        val tele = calibratedTele?.takeIf { it <= maxZoom } ?: teleZoomRatio(main, teleZoomFromOverride)
        val optical = tele != null && (calibratedTele != null || teleZoomFromOverride != null || measuredTele(main) != null)
        if (tele != null && optical) {
            // Como no app nativo: 2× recortando a principal, a tele ótica e um recorte longo da tele.
            if (tele - DIGITAL_STEP >= MIN_GAP) options += LensOption("2×", main.id, DIGITAL_STEP, digital = true)
            options += LensOption(formatRatio(tele.toDouble()), main.id, tele)
            if (maxZoom >= tele * LONG_FACTOR) options += LensOption(formatRatio(maxZoom.toDouble()), main.id, maxZoom, digital = true)
        } else if (tele != null) {
            options += LensOption(formatRatio(tele.toDouble()), main.id, tele, digital = true)
        }
        return options
    }

    /**
     * A lente traseira que foca mais perto que a principal (no Pura 80 Pro, a ultra-angular foca a 2,5 cm),
     * com o recorte que deixa o enquadramento parecido com o da principal.
     */
    fun macroLens(profile: DeviceProfile): LensOption? {
        val main = profile.mainBack ?: return null
        val mainNear = main.minFocusDistanceDiopters ?: return null
        val closest = profile.cameras
            .filter { it.isBack && it.usable && it.listed && !it.isLogical && it.id != main.id }
            .filter { (it.minFocusDistanceDiopters ?: 0f) > mainNear * MACRO_FACTOR }
            .maxByOrNull { it.minFocusDistanceDiopters ?: 0f } ?: return null
        val mainFov = main.horizontalFovDeg
        val fov = closest.horizontalFovDeg
        val crop = if (mainFov != null && fov != null && fov > mainFov) {
            (tan(Math.toRadians(fov / 2)) / tan(Math.toRadians(mainFov / 2))).toFloat()
        } else {
            1f
        }
        return LensOption("Macro", closest.id, crop.coerceIn(1f, closest.zoomRatioMax ?: 1f), digital = false, macro = true)
    }

    private fun measuredTele(main: CameraFacts): Float? {
        val steps = main.tests.zoomSteps
        val firstLens = steps.firstOrNull()?.activePhysicalId
        return steps.firstOrNull { it.activePhysicalId != null && it.activePhysicalId != firstLens }?.ratio
    }

    /** A partir de qual zoom a câmera lógica passa a usar outra lente, se isso foi medido. */
    private fun teleZoomRatio(main: CameraFacts, override: Float?): Float? {
        val maxZoom = main.zoomRatioMax ?: return null
        // O ajuste do aparelho vem primeiro: a sonda só mede alguns degraus (3,5× e 5×) e a tele pode entrar antes.
        val ratio = override ?: measuredTele(main)
        return ratio?.takeIf { it <= maxZoom } ?: if (maxZoom >= 2f) 2f else null
    }

    /** O zoom como aparece na bandeja de lentes: "1×", "3.4×". */
    fun zoomLabel(ratio: Float): String = formatRatio(ratio.toDouble())

    private fun formatRatio(ratio: Double): String {
        // Corta para baixo (0,65 vira 0,6×), com folga para o erro do Float: 4,2 guardado é 4,1999998.
        val tenths = floor(ratio * 10 + 1e-3) / 10
        return if (tenths == floor(tenths)) "${tenths.toInt()}×" else "%.1f×".format(Locale.ROOT, tenths)
    }

    private const val MIN_BITRATE_BPS = 2_000_000
    private const val DIGITAL_STEP = 2f
    private const val MIN_GAP = 0.8f
    private const val LONG_FACTOR = 2f
    private const val MACRO_FACTOR = 1.5f
}
