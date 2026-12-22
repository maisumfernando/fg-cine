package com.fgcine.app

import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.fgcine.app.diagnostics.CheckItem
import com.fgcine.app.diagnostics.CheckStatus
import com.fgcine.app.diagnostics.DiagnosticReport
import com.fgcine.app.diagnostics.DiagnosticUiState
import com.fgcine.app.diagnostics.DiagnosticViewModel
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.FeatureLevel
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.FormatKnowledge
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.capabilities.report.ExportedReport
import com.fgcine.feature.teleprompter.PrompterUiState
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.Notice
import com.fgcine.feature.video.NoticeAction
import com.fgcine.feature.video.NoticeKind
import com.fgcine.feature.video.SearchProgress
import com.fgcine.feature.video.SettingsPage
import com.fgcine.feature.video.VoiceHeard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * O app como ele fica no Pura 80 Pro, com as lentes e os formatos do perfil medido nele, e as telas que quase nunca
 * aparecem: permissão negada, descanso, procura de formato, resultados. A câmera por trás é a do emulador: aqui só se
 * olha a tela.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AparelhoTest : NaTela() {
    private val inner: MutableStateFlow<CameraState> by lazy { hidden(camera, "_state") }
    private val pura: DeviceProfile by lazy {
        val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
        json.decodeFromString(DeviceProfile.serializer(), instrumentation.context.assets.open("perfil_pura80pro.json").bufferedReader().use { it.readText() })
    }
    private val back: CameraFacts get() = checkNotNull(pura.mainBack)
    private val front: CameraFacts get() = checkNotNull(pura.mainFront)

    /** Mostra uma câmera do Pura, sem abri-la. */
    private fun become(facts: CameraFacts, mode: CameraMode, wanted: VideoSettings, known: FormatKnowledge = FormatKnowledge()) {
        plant(camera, "profile", pura)
        plant(camera, "cameraId", facts.id)
        plant(camera, "knowledge", known)
        plant(camera, "requested", wanted.copy(mode = mode.name))
        ui {
            val settings: VideoSettings = call(camera, "effective", wanted, facts, mode)
            val job: Any = call(camera, "jobFor", mode, facts, settings)
            inner.update { it.copy(mode = mode, modes = CameraMode.entries, settings = settings, isFront = facts.isFront, macroLens = VideoOptions.macroLens(pura), notice = null) }
            inner.update { it.copy(offer = call(camera, "offer", facts, settings, job)) }
            inner.update { it.copy(offer = it.offer.copy(hasFlash = !facts.isFront, evRange = -24..24, evStep = 1f / 6)) }
            inner.update { it.copy(zoomModel = call(camera, "zoomModel"), zoom = 1f) }
            inner.update { it.copy(zoomFloor = it.zoomModel.min, zoomCeiling = it.zoomModel.max) }
        }
        Thread.sleep(900)
    }

    private fun panel(panel: CameraPanel, name: String, turns: Boolean = false) {
        ui { camera.open(panel) }
        Thread.sleep(600)
        if (turns) around(name) else shot(name)
        ui { camera.closePanel() }
        Thread.sleep(500)
    }

    @Test
    fun a_formats() {
        become(front, CameraMode.VIDEO, VideoSettings(width = 1920, height = 1080, fps = 30))
        panel(CameraPanel.FORMATS, "p0_frontal_1080p")
        val thirty = FormatKnowledge(mapOf("3840x2160@30" to FormatRoute(RouteKind.DIRETO, recipe = "comum")))
        become(front, CameraMode.VIDEO, VideoSettings(width = 3840, height = 2160, fps = 30), thirty)
        panel(CameraPanel.FORMATS, "p1_frontal_4k_a_testar", turns = true)
        val sixty = FormatKnowledge(thirty.proven + ("3840x2160@60" to FormatRoute(RouteKind.DIRETO, recipe = "video_fixo_solto", onlyMime = Mime.HEVC)))
        become(front, CameraMode.VIDEO, VideoSettings(width = 3840, height = 2160, fps = 60), sixty)
        shot("p2_frontal_4k60")
        panel(CameraPanel.FORMATS, "p3_frontal_4k60_formatos")
        become(back, CameraMode.VIDEO, VideoSettings(width = 3840, height = 2160, fps = 60))
        panel(CameraPanel.FORMATS, "p4_traseira_4k60", turns = true)
        ui { camera.open(CameraPanel.SETTINGS) }
        ui { camera.openSettingsPage(SettingsPage.VIDEO) }
        device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5, device.displayWidth / 2, device.displayHeight / 5, 20)
        shot("p5_ajustes_video", 900)
        ui { camera.closePanel() }
        become(back, CameraMode.FOTO, VideoSettings(photoHighRes = true))
        panel(CameraPanel.FORMATS, "p6_foto_formatos")
    }

    @Test
    fun b_lenses() {
        become(back, CameraMode.VIDEO, VideoSettings(width = 3840, height = 2160, fps = 30))
        around("q0_lentes")
        tap("Zoom 1×")
        shot("q1_regua_do_zoom", 250, still = false)
        become(back, CameraMode.FOTO, VideoSettings())
        around("q2_foto")
        become(back, CameraMode.LENTA, VideoSettings(slowFps = 240))
        around("q3_lenta")
        panel(CameraPanel.FORMATS, "q4_lenta_formatos")
        become(back, CameraMode.RETRATO, VideoSettings())
        around("q5_retrato")
        become(back, CameraMode.LAPSO, VideoSettings())
        around("q6_lapso")
    }

    @Test
    fun c_pro() {
        become(back, CameraMode.PRO, VideoSettings(width = 3840, height = 2160, fps = 30))
        for (param in listOf("ISO", "Obturador", "EV", "Branco", "Foco")) {
            tap(param)
            if (param == "Obturador" || param == "Foco") around("r0_pro_${param.lowercase()}") else shot("r0_pro_${param.lowercase()}")
            tap(param)
            Thread.sleep(300)
        }
        become(back, CameraMode.PRO, VideoSettings(proPhoto = true))
        tap("Obturador")
        around("r1_pro_foto_obturador")
    }

    @Test
    fun d_rare() {
        mode(CameraMode.VIDEO)
        fun state(name: String, turns: Boolean = false, change: (CameraState) -> CameraState) {
            val before = inner.value
            ui { inner.update(change) }
            Thread.sleep(700)
            if (turns) around(name) else shot(name)
            ui { inner.value = before }
            Thread.sleep(700)
        }
        state("s0_sem_permissao", turns = true) { it.copy(hasCameraPermission = false, permissionsChecked = true) }
        state("s1_descanso", turns = true) { it.copy(standby = true) }
        state("s2_procurando_formato", turns = true) { it.copy(search = SearchProgress("4K a 60", 5, 14)) }
        state("s3_nao_abriu", turns = true) { it.copy(cameraProblem = "Outro app está usando a câmera. Feche-o e tente de novo.", ready = false) }
        state("s4_luz_da_selfie") { it.copy(screenFlash = true) }
        state("s5_aviso_que_fica", turns = true) {
            it.copy(notice = Notice("Vídeo salvo: 20 segundos. A câmera ficou em 24 quadros por segundo, abaixo dos 30 pedidos.", NoticeKind.WARN, sticky = true, action = NoticeAction.OPEN_LATEST, id = 9_001))
        }
        state("s6_aviso_curto") { it.copy(notice = Notice("Vídeo salvo: 20 segundos.", NoticeKind.DONE, action = NoticeAction.OPEN_LATEST, id = 9_002)) }
        state("s7_comando_de_voz") { it.copy(voiceHeard = VoiceHeard("gravar vídeo", true)) }
        val script: MutableStateFlow<PrompterUiState> = hidden(prompter, "_state")
        mode(CameraMode.PROMPTER)
        val reading = script.value
        ui { script.update { it.copy(script = null, current = null) } }
        around("s8_sem_roteiro")
        ui { script.value = reading.copy(countdown = 3) }
        shot("s9_contagem")
        ui { script.value = reading.copy(message = "O microfone está sem permissão: o texto não acompanha a voz.") }
        shot("sa_aviso_do_teleprompter", 400)
        ui { script.value = reading }
        mode(CameraMode.VIDEO)
    }

    @Test
    fun e_results() {
        mode(CameraMode.VIDEO)
        val diagnostics = ViewModelProvider(activity())[DiagnosticViewModel::class.java]
        val shown: MutableStateFlow<DiagnosticUiState> = hidden(diagnostics, "_state")
        ui { camera.open(CameraPanel.SETTINGS) }
        ui { camera.openSettingsPage(SettingsPage.ABOUT) }
        Thread.sleep(900)
        go("Autodiagnóstico", "Começar")
        ui { shown.value = DiagnosticUiState.Running("Procurando 4K a 60 na frontal, pedido 5 de 14", 0.42f) }
        shot("t0_conferindo", 1_000)
        val items = listOf(
            CheckItem("Ambiente", "Aparelho", CheckStatus.INFO, "HUAWEI LMR-LX9, Android 12"),
            CheckItem("Ambiente", "Espaço livre", CheckStatus.OK, "212.4 GB"),
            CheckItem("Gravação", "4K a 60 na traseira", CheckStatus.OK, "59,9 quadros por segundo; imagem confere."),
            CheckItem("Gravação", "4K a 60 na frontal", CheckStatus.FALHA, "A câmera ficou em 30 quadros por segundo nos 14 pedidos. O relatório traz cada um deles."),
            CheckItem("Gravação", "4K a 24 na traseira", CheckStatus.AVISO, "O som deste vídeo começa 0,2 s depois da imagem. Confira a sincronia antes de usar."),
            CheckItem("Foto", "Retrato", CheckStatus.OK, "3072 × 4096 em 0.9 s."),
        )
        ui { shown.value = DiagnosticUiState.Finished(DiagnosticReport(items, 412_000, JsonObject(emptyMap()), "Documentos/FGCine/autodiagnostico_20261222.json", null)) }
        shot("t1_problemas", 1_000)
        tap("Tudo (6)")
        shot("t2_tudo", 1_000)
        ui { shown.value = DiagnosticUiState.Finished(DiagnosticReport(items.filter { it.status == CheckStatus.OK }, 412_000, JsonObject(emptyMap()), "Documentos/FGCine/autodiagnostico_20261222.json", null)) }
        shot("t3_tudo_certo", 1_000)
        ui { shown.value = DiagnosticUiState.Failed("A câmera não respondeu.") }
        shot("t4_parou", 1_000)
        ui { shown.value = DiagnosticUiState.Idle }
        backTo("Sobre o app")
        val probe = ViewModelProvider(activity())[ProbeViewModel::class.java]
        val probing: MutableStateFlow<ProbeUiState> = hidden(probe, "_state")
        val ready = probing.value
        go("Sonda do aparelho", "Começar")
        ui { probing.value = ProbeUiState.Running("Medindo a câmera frontal em 1080p", 41_000, listOf("Câmeras: 5 encontradas", "Codificadores: 14 lidos", "Microfones: 3 encontrados")) }
        shot("t5_sondando", 1_000)
        val verdicts = listOf(
            FeatureVerdict("4k60", "4K a 60 na traseira", "Vídeo", FeatureLevel.DISPONIVEL, "A câmera anuncia e a medição confirmou."),
            FeatureVerdict("4k60f", "4K a 60 na frontal", "Vídeo", FeatureLevel.LIMITADO, "A câmera não anuncia. O app procura outro jeito de pedir."),
            FeatureVerdict("raw", "Foto RAW", "Foto", FeatureLevel.INDISPONIVEL, "A câmera não entrega RAW a outros apps."),
        )
        ui { probing.value = ProbeUiState.Finished("Pura 80 Pro", verdicts, ExportedReport("FGCine_Pura-80-Pro", emptyList(), emptyList(), null), 132_000, null) }
        shot("t6_sonda_pronta", 1_000)
        ui { probing.value = ProbeUiState.Failed("A câmera não respondeu.", true) }
        shot("t7_sonda_parou", 1_000)
        ui { probing.value = ready }
        backTo("Sobre o app")
    }

    @Test
    fun f_searches() {
        mode(CameraMode.VIDEO)
        ui { camera.open(CameraPanel.SETTINGS) }
        Thread.sleep(1_200)
        go("Roteiros", "Buscar no título ou no texto")
        runCatching { device.findObject(By.desc("Buscar no título ou no texto"))?.text = "abacaxi" }
        shot("u0_busca_sem_resultado", 1_200)
        backTo("Roteiros")
        backTo("Ajustes")
        ui { camera.openSettingsPage(SettingsPage.PHOTO) }
        Thread.sleep(700)
        tap("Texto")
        shot("u1_carimbo_com_texto", 900)
        tap("Não")
        ui { camera.openSettingsPage(SettingsPage.VOICE) }
        ui { camera.updatePrefs { it.copy(voiceCommands = true) } }
        shot("u2_comandos_ligados", 2_500)
        ui { camera.updatePrefs { it.copy(voiceCommands = false) } }
        ui { camera.closePanel() }
    }
}
