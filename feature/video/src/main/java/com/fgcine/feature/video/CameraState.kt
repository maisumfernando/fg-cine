package com.fgcine.feature.video

import android.graphics.Bitmap
import android.net.Uri
import com.fgcine.core.audio.MicInput
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.capabilities.options.CodecOption
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.LensOption
import com.fgcine.core.capabilities.options.RateOption
import com.fgcine.core.capabilities.options.ResolutionOption
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.capabilities.options.ZoomModel
import com.fgcine.core.color.Look
import com.fgcine.core.thermal.DeviceVitals

/** O que está aberto por cima da câmera. Só uma coisa por vez. */
enum class CameraPanel { NONE, QUICK, FORMATS, SOUND, LOOKS, TV, SETTINGS }

/** As páginas dos ajustes. Cada uma cabe numa ideia só. */
enum class SettingsPage(val title: String) {
    ROOT("Ajustes"), VIDEO("Vídeo"), PHOTO("Foto"), SOUND("Som"), VIEW("Visor"), BEHAVIOR("Comportamento"), FILES("Projeto e arquivos"), VOICE("Comandos de voz"), ABOUT("Sobre o app")
}

/** O foco num ponto escolhido com o dedo. */
enum class FocusState { FOLLOWING, SEARCHING, HELD, LOCKED }

/** Um formato sendo procurado na câmera. */
data class SearchProgress(val label: String, val step: Int, val total: Int)

/** Um comando de voz entendido: [done] diz se foi cumprido (senão um aviso explica por quê). */
data class VoiceHeard(val label: String, val done: Boolean, val atMs: Long = System.currentTimeMillis())

/** O que a câmera de agora sabe fazer, já pronto para a tela. */
data class CameraOffer(
    val sizes: List<ResolutionOption> = emptyList(),
    val rates: List<RateOption> = emptyList(),
    val codecs: List<CodecOption> = emptyList(),
    val route: RouteKind = RouteKind.GPU,
    /** Este formato existe com a estabilização eletrônica. */
    val canSteady: Boolean = true,
    val bitrateBps: Int = 0,
    val megabytesPerMinute: Long = 0,
    /** O limite do codificador do aparelho em Mbps, quando a qualidade mais alta bate nele; 0 se não bate. */
    val bitrateCapMbps: Int = 0,
    val canKeepRate: Boolean = false,
    val slow: List<FormatRules.SlowOption> = emptyList(),
    /** Megapixels da foto com o sensor inteiro, ou nulo se a foto comum já é tudo. */
    val highResMegapixels: Int? = null,
    val hasFlash: Boolean = false,
    val evRange: IntRange = 0..0,
    val evStep: Float = 0f,
    val isoRange: IntRange? = null,
    val exposureRangeNs: LongRange? = null,
    val nearestFocus: Float = 0f,
    val whiteBalance: Boolean = false,
)

data class CameraState(
    val hasCameraPermission: Boolean = false,
    val hasAudioPermission: Boolean = false,
    /** As permissões já foram conferidas: antes disso, o visor não acusa a falta de nenhuma. */
    val permissionsChecked: Boolean = false,
    val ready: Boolean = false,
    /** A câmera está sendo remontada: o toque foi aceito. */
    val opening: Boolean = false,
    /** Por que a câmera não abriu; nulo se está tudo bem. Com isto, a tela oferece tentar de novo. */
    val cameraProblem: String? = null,
    val mode: CameraMode = CameraMode.VIDEO,
    /** Os modos que este celular consegue cumprir, na ordem do carrossel. */
    val modes: List<CameraMode> = CameraMode.entries,
    val settings: VideoSettings = VideoSettings(),
    val offer: CameraOffer = CameraOffer(),
    val zoom: Float = 1f,
    val zoomModel: ZoomModel = ZoomModel("", 1f),
    /** A menor ponta da régua que dá para usar agora: gravando, não se troca de câmera. */
    val zoomFloor: Float = 1f,
    val zoomCeiling: Float = 1f,
    val macroLens: LensOption? = null,
    val macroActive: Boolean = false,
    val canFlip: Boolean = false,
    val isFront: Boolean = false,
    /** Largura sobre altura do que sai no arquivo, com o celular deitado. */
    val viewAspect: Float = 16f / 9f,
    val recording: Boolean = false,
    val paused: Boolean = false,
    val focus: FocusState = FocusState.FOLLOWING,
    val manual: ManualControls = ManualControls(),
    /** Compensação de exposição do toque no visor (em passos da câmera), fora do modo Pro. */
    val quickEv: Int = 0,
    /** A luz contínua do vídeo está acesa. Apaga ao sair da câmera. */
    val torch: Boolean = false,
    val capturing: Boolean = false,
    val countdown: Int = 0,
    /** Foto noturna em andamento: de 0 a 1. */
    val nightProgress: Float? = null,
    /** Luz longa somando. */
    val lightRunning: Boolean = false,
    /** Fotos da sequência em andamento. */
    val burstCount: Int = 0,
    /** Fotos na fila do acabamento. */
    val developing: Int = 0,
    /** Sobe a cada foto, no instante em que a luz entra: é a hora da piscada. */
    val exposureTicks: Int = 0,
    /** A tela está servindo de flash para a selfie. */
    val screenFlash: Boolean = false,
    val notice: Notice? = null,
    val panel: CameraPanel = CameraPanel.NONE,
    val settingsPage: SettingsPage = SettingsPage.ROOT,
    val screenDark: Boolean = false,
    /** Câmera em espera depois de minutos sem uso: poupa bateria e calor. Um toque volta. */
    val standby: Boolean = false,
    val mic: MicInput? = null,
    val bluetoothAvailable: Boolean = false,
    val looks: List<Look> = emptyList(),
    /** A cena atual passada por cada look, para escolher vendo o resultado. Chave: id do look, ou "" para o natural. */
    val lookThumbs: Map<String, Bitmap> = emptyMap(),
    val voiceHeard: VoiceHeard? = null,
    /** Como estão os comandos de voz (carregando, ouvindo, erro), para os ajustes; nulo se desligados. */
    val voiceStatus: String? = null,
    val latestCapture: Uri? = null,
    val search: SearchProgress? = null,
    /** O retrato está vendo alguém. */
    val seesPerson: Boolean = true,
    val lightElapsedMs: Long = 0,
) {
    /** O disparador fotografa: os modos de foto, ou o Pro com os controles valendo para fotos. */
    val photoCapture: Boolean get() = mode.photo || (mode == CameraMode.PRO && settings.proPhoto)

    /** A compensação de exposição em vigor: a do painel Pro, ou a do toque no visor. */
    val exposureSteps: Int get() = if (mode == CameraMode.PRO) manual.evSteps else quickEv
    val lapse: Boolean get() = mode == CameraMode.LAPSO
    val slow: Boolean get() = mode == CameraMode.LENTA

    /** Nada pode ser trocado agora: gravando, contando ou no meio de uma foto longa. */
    val busy: Boolean get() = recording || countdown > 0 || nightProgress != null || lightRunning || burstCount > 0 || search != null

    /** Por que um toque não foi cumprido agora, e o que fazer. @param what "trocar de modo", "mudar o formato"... */
    fun busyText(what: String): String = when {
        recording -> "Pare a gravação para $what."
        countdown > 0 -> "Cancele o temporizador para $what."
        lightRunning -> "Termine a foto para $what."
        else -> "Espere a foto sair para $what."
    }

    /** O flash só serve onde a foto é uma só: somando quadros, a noturna e a luz longa trabalham com a luz da cena. */
    val usesFlash: Boolean get() = mode != CameraMode.NOITE && mode != CameraMode.LUZ
    val flash: PhotoFlash get() = PhotoFlash.entries.firstOrNull { it.name == settings.photoFlash } ?: PhotoFlash.OFF
    val lightScene: LightScene get() = LightScene.entries.firstOrNull { it.name == settings.lightScene } ?: LightScene.CARROS

    /** O look está ligado e entra no arquivo. */
    val lookInFile: Boolean get() = settings.lookId != null && mode.acceptsLook && (photoCapture || offer.route != RouteKind.DIRETO)
}

/**
 * As medições que mudam várias vezes por segundo (taxa, som, tempo, bateria). Ficam fora do [CameraState] para a tela
 * inteira não ser refeita a cada medição: só os mostradores leem daqui.
 */
data class CameraTelemetry(
    val elapsedMs: Long = 0,
    /** Quanto o vídeo já dura ao tocar, quando não é o mesmo que o tempo gravando. */
    val fileMs: Long = 0,
    val realFps: Double = 0.0,
    val fpsIsLow: Boolean = false,
    val gaps: Int = 0,
    val peakLeft: Float = 0f,
    val peakRight: Float = 0f,
    val vitals: DeviceVitals = DeviceVitals(0, null, null, false),
    val remainingSeconds: Long = -1,
    val iso: Int? = null,
    val exposureNs: Long? = null,
)
