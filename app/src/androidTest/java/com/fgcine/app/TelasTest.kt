package com.fgcine.app

import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.fgcine.feature.teleprompter.PrompterPlace
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.teleprompter.engine.ScrollMode
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraViewModel
import com.fgcine.feature.video.SettingsPage
import com.fgcine.core.capabilities.model.Mime
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * Passa por todas as telas e guarda, de cada uma, a captura e a árvore de elementos. O roteiro
 * `ferramentas/confere_telas.py` lê as duas e aponta sobreposições, toques pequenos demais e elementos fora da tela.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TelasTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val folder by lazy { File(context.getExternalFilesDir(null), "telas").apply { mkdirs() } }

    private fun activity(): MainActivity {
        var found: MainActivity? = null
        instrumentation.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
        return checkNotNull(found) { "O app não está na tela." }
    }

    private val camera: CameraViewModel by lazy { ViewModelProvider(activity())[CameraViewModel::class.java] }
    private val prompter: TeleprompterViewModel by lazy { ViewModelProvider(activity())[TeleprompterViewModel::class.java] }

    @Before
    fun open() {
        // A imagem da câmera muda sempre: esperar a tela "parar" nunca terminaria.
        Configurator.getInstance().setWaitForIdleTimeout(0).setWaitForSelectorTimeout(2_000).setActionAcknowledgmentTimeout(150)
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), 15_000)
        Thread.sleep(2_500)
        closeSystemDialogs()
        // Os dois são buscados aqui: dentro da thread da tela, a busca não funciona.
        checkNotNull(camera.state.value)
        checkNotNull(prompter.state.value)
        waitCamera()
    }

    /** O emulador às vezes derruba a própria interface do sistema: a janela dela não pode ficar por cima das capturas. */
    private fun closeSystemDialogs() {
        repeat(3) {
            val dialog = device.findObject(By.textContains("keeps stopping")) ?: device.findObject(By.textContains("isn't responding")) ?: return
            (device.findObject(By.text("Close app")) ?: device.findObject(By.text("Wait")) ?: dialog).click()
            Thread.sleep(800)
        }
    }

    private fun waitCamera(limitMs: Long = 12_000) {
        val until = System.currentTimeMillis() + limitMs
        while (System.currentTimeMillis() < until) {
            val s = camera.state.value
            if (s.ready && !s.opening) break
            Thread.sleep(100)
        }
        Thread.sleep(700)
    }

    /** O leitor da tela guarda onde cada coisa estava, e não percebe o que só mudou de lugar: isto o faz ler de novo. */
    private fun readAgain() {
        runCatching { instrumentation.uiAutomation.let { it.serviceInfo = it.serviceInfo } }
    }

    /** O emulador desenha devagar: uma captura no meio de uma animação mostraria um defeito que não existe. */
    private fun settle(limitMs: Long = 4_000) {
        fun sample(): IntArray? {
            val full = instrumentation.uiAutomation.takeScreenshot() ?: return null
            val soft = full.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            val small = android.graphics.Bitmap.createScaledBitmap(soft, SAMPLE_WIDTH, SAMPLE_WIDTH * soft.height / soft.width, true)
            return IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        }
        val until = System.currentTimeMillis() + limitMs
        var before = sample() ?: return
        while (System.currentTimeMillis() < until) {
            Thread.sleep(180)
            val now = sample() ?: return
            val moved = now.indices.count { i -> kotlin.math.abs(android.graphics.Color.green(now[i]) - android.graphics.Color.green(before[i])) > 20 }
            if (moved < now.size / 400) return
            before = now
        }
    }

    /** Espera uma gravação fechar ou uma foto sair: ocupada, a câmera não troca de modo. */
    private fun waitFree(limitMs: Long = 40_000) {
        val until = System.currentTimeMillis() + limitMs
        while (System.currentTimeMillis() < until && camera.state.value.let { it.busy || it.capturing || it.developing > 0 }) Thread.sleep(150)
    }

    private fun shot(name: String, waitMs: Long = 700, still: Boolean = true) {
        Thread.sleep(waitMs)
        if (still) settle()
        val file = File(folder, "$name.png")
        // A captura vem primeiro: procurar janelas do sistema leva segundos, e um aviso passageiro já teria sumido.
        device.takeScreenshot(file, 0.5f, 90)
        readAgain()
        runCatching { File(folder, "$name.xml").outputStream().use { device.dumpWindowHierarchy(it) } }
        if (device.hasObject(By.textContains("keeps stopping")) || device.hasObject(By.textContains("isn't responding"))) {
            closeSystemDialogs()
            device.takeScreenshot(file, 0.5f, 90)
        }
    }

    private fun ui(action: () -> Unit) = instrumentation.runOnMainSync(action)

    /** Toca no que tem este texto ou este nome. A tela ainda pode estar chegando ao lugar: espera e tenta de novo. */
    private fun tap(text: String): Boolean {
        repeat(4) {
            readAgain()
            val done = runCatching {
                val target = device.findObject(By.text(text)) ?: device.findObject(By.desc(text)) ?: device.findObject(By.descContains(text))
                target?.click()
                target != null
            }.getOrDefault(false)
            if (done) return true
            Thread.sleep(500)
        }
        return false
    }

    /** Toca em [text] até [next] aparecer. */
    private fun go(text: String, next: String): Boolean {
        repeat(4) {
            tap(text)
            readAgain()
            if (device.wait(Until.hasObject(By.text(next)), 2_500) == true) return true
        }
        return false
    }

    /** Volta até [text] aparecer: com o teclado aberto, o primeiro Voltar só o fecha. */
    private fun backTo(text: String) {
        repeat(4) {
            readAgain()
            if (device.wait(Until.hasObject(By.text(text)), 1_500) == true) return
            device.pressBack()
            Thread.sleep(900)
        }
    }

    private fun mode(mode: CameraMode) {
        waitFree()
        ui { camera.setMode(mode) }
        Thread.sleep(200)
        waitCamera()
    }

    private fun turn(degrees: Int) {
        ui { camera.deviceOrientation = degrees }
        Thread.sleep(700)
    }

    /** Em pé e dos dois lados. */
    private fun around(name: String) {
        shot(name)
        turn(90)
        shot("${name}_deitado_esq", 300)
        turn(270)
        shot("${name}_deitado_dir", 300)
        turn(0)
    }

    @Test
    fun a_modes() {
        shot("a0_abertura", 100)
        for (mode in CameraMode.entries) {
            mode(mode)
            // A primeira dica do modo ainda está na tela; a de som, só depois.
            shot("a1_${mode.name.lowercase()}")
        }
        mode(CameraMode.VIDEO)
        around("a2_video")
        mode(CameraMode.PRO)
        tap("Obturador")
        around("a3_pro_obturador")
        tap("Branco")
        shot("a4_pro_branco")
        ui { camera.updateSettings { it.copy(proPhoto = true) } }
        waitCamera()
        tap("ISO")
        shot("a5_pro_foto_iso")
        ui { camera.updateSettings { it.copy(proPhoto = false) } }
        mode(CameraMode.FOTO)
        ui { camera.flip() }
        waitCamera()
        around("a6_foto_frontal")
        ui { camera.flip() }
        waitCamera()
        for (aspect in listOf("1:1", "3:2", "16:9", "21:9")) {
            ui { camera.updateSettings { it.copy(photoAspect = aspect) } }
            waitCamera()
            shot("a7_foto_${aspect.replace(':', 'x')}")
        }
        ui { camera.updateSettings { it.copy(photoAspect = "4:3") } }
        waitCamera()
        // Tudo ligado ao mesmo tempo: é quando os elementos disputam espaço.
        mode(CameraMode.VIDEO)
        ui {
            camera.updatePrefs { it.copy(grid = true, level = true, histogram = true, technicalData = true, peaking = true, zebra = true) }
            camera.showNotice("Com look, log ou outra proporção, esta câmera grava em 1080p a 60. Sem eles, volta para 4K a 60.")
        }
        around("a8_tudo_ligado")
        ui { camera.updatePrefs { it.copy(grid = false, level = false, histogram = false, technicalData = false, peaking = false, zebra = false) } }
        // O foco num ponto, com o sol da exposição.
        device.click(device.displayWidth / 3, device.displayHeight / 3)
        shot("a9_foco", 1_000)
    }

    @Test
    fun b_panels() {
        mode(CameraMode.VIDEO)
        for (panel in listOf(CameraPanel.QUICK, CameraPanel.FORMATS, CameraPanel.SOUND, CameraPanel.LOOKS)) {
            ui { camera.open(panel) }
            Thread.sleep(600)
            around("b1_video_${panel.name.lowercase()}")
            ui { camera.closePanel() }
            Thread.sleep(500)
        }
        ui { camera.updatePrefs { it.copy(lookId = "cinema_ambar") } }
        ui { camera.open(CameraPanel.LOOKS) }
        around("b2_look_escolhido")
        ui { camera.closePanel() }
        ui { camera.updatePrefs { it.copy(lookId = null) } }
        mode(CameraMode.FOTO)
        for (panel in listOf(CameraPanel.QUICK, CameraPanel.FORMATS)) {
            ui { camera.open(panel) }
            shot("b3_foto_${panel.name.lowercase()}", 1_000)
            ui { camera.closePanel() }
            Thread.sleep(500)
        }
        tap("Painel rápido")
        Thread.sleep(700)
        tap("Modo ajuda")
        shot("b4_modo_ajuda", 1_000)
        tap("Looks")
        shot("b5_cartao_de_ajuda", 1_000)
        device.pressBack()
        Thread.sleep(500)
        device.pressBack()
    }

    @Test
    fun c_settings() {
        mode(CameraMode.VIDEO)
        ui { camera.open(CameraPanel.SETTINGS) }
        shot("c0_ajustes", 1_000)
        for (page in SettingsPage.entries.drop(1).map { it.title }) {
            ui { camera.openSettingsPage(SettingsPage.entries.first { it.title == page }) }
            shot("c1_${page.lowercase().replace(' ', '_').replace("í", "i")}", 900)
            if (page == "Vídeo" || page == "Foto" || page == "Comandos de voz") {
                device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5, device.displayWidth / 2, device.displayHeight / 5, 20)
                shot("c2_${page.lowercase().replace(' ', '_').replace("í", "i")}_fim", 900)
            }
            if (page == "Comportamento") {
                tap("Voltar aos ajustes originais")
                shot("c4_pergunta", 1_000)
                tap("Cancelar")
                Thread.sleep(700)
            }
            ui { camera.openSettingsPage(SettingsPage.ROOT) }
            Thread.sleep(500)
        }
        turn(90)
        shot("c3_ajustes_deitado_esq")
        ui { camera.openSettingsPage(SettingsPage.VIDEO) }
        shot("c3_ajustes_video_deitado_esq")
        turn(0)
        // O Voltar sai da página, depois dos ajustes, e a câmera continua aberta.
        backTo("Uso")
        device.pressBack()
        Thread.sleep(900)
        assertTrue("o Voltar não fechou os ajustes", camera.state.value.panel == CameraPanel.NONE)
    }

    @Test
    fun d_recordingAndGallery() {
        mode(CameraMode.VIDEO)
        // O codificador do emulador é um programa, não um chip: em 720p e H.264 ele acompanha.
        ui { camera.updateSettings { it.copy(mime = Mime.AVC, width = 1280, height = 720, fps = 30) } }
        waitCamera()
        ui { camera.toggleRecording() }
        Thread.sleep(3_500)
        assertTrue("A gravação não começou: ${camera.state.value.notice?.text}", camera.state.value.recording)
        around("d1_gravando")
        ui { camera.snapshotWhileRecording() }
        Thread.sleep(1_200)
        ui { camera.togglePause() }
        shot("d2_pausado", 1_200, still = false)
        ui { camera.togglePause() }
        Thread.sleep(1_200)
        ui { camera.setScreenDark(true) }
        shot("d2_tela_apagada", 900)
        ui { camera.setScreenDark(false) }
        ui { camera.toggleRecording() }
        Thread.sleep(1_000)
        waitFree()
        shot("d3_salvo", 300)
        mode(CameraMode.FOTO)
        ui { camera.takePhoto() }
        Thread.sleep(500)
        waitFree()
        shot("d4_foto_tirada", 300)
        ui { camera.updatePrefs { it.copy(photoTimer = 10) } }
        ui { camera.takePhoto() }
        shot("d5_temporizador", 1_500, still = false)
        ui { camera.cancelTimer() }
        Thread.sleep(800)
        ui { camera.updatePrefs { it.copy(photoTimer = 0) } }
        mode(CameraMode.NOITE)
        ui { camera.takePhoto() }
        shot("d6_noite", 1_200, still = false)
        waitFree()
        mode(CameraMode.LUZ)
        ui { camera.shutter() }
        shot("d7_luz_longa", 2_500, still = false)
        ui { camera.shutter() }
        Thread.sleep(1_000)
        mode(CameraMode.FOTO)
        tap("Galeria")
        shot("d8_visualizador", 2_500)
        tap("Detalhes")
        shot("d9_detalhes", 1_000)
        device.pressBack()
        Thread.sleep(700)
        tap("Ver a galeria toda")
        shot("e0_galeria", 1_800)
        runCatching { device.findObject(By.descStartsWith("Foto de"))?.longClick() }
        shot("e1_escolhendo", 900)
        tap("Apagar")
        shot("e2_apagar", 1_000)
        tap("Cancelar")
        Thread.sleep(500)
        tap("Parar de escolher")
        Thread.sleep(500)
        tap("Galeria")
        shot("e3_albuns", 1_000)
        device.pressBack()
        Thread.sleep(700)
        // Um vídeo aberto na grade, tocando.
        runCatching { device.findObject(By.descStartsWith("Vídeo de"))?.click() }
        shot("e4_video", 1_500)
        tap("Tocar")
        shot("e5_video_tocando", 1_800)
        device.pressBack()
        shot("e6_de_volta_a_grade", 900)
        device.pressBack()
        waitCamera()
    }

    @Test
    fun e_prompter() {
        mode(CameraMode.PROMPTER)
        ui { camera.updateSettings { it.copy(mime = Mime.AVC, width = 1280, height = 720, fps = 30) } }
        waitCamera()
        ui { prompter.updatePrefs { it.copy(mode = ScrollMode.VELOCIDADE, countdown = false) } }
        for (place in PrompterPlace.entries) {
            ui { prompter.updatePrefs { it.copy(place = place) } }
            if (place == PrompterPlace.LENTE) around("f1_prompter_lente") else shot("f2_prompter_${place.name.lowercase()}")
        }
        turn(90)
        shot("f3_prompter_direita_deitado")
        turn(0)
        ui { prompter.updatePrefs { it.copy(place = PrompterPlace.LENTE) } }
        ui { camera.toggleRecording() }
        shot("f4_prompter_gravando", 5_000)
        ui { camera.toggleRecording() }
        Thread.sleep(2_500)
        ui { prompter.dismissStats() }
        ui { prompter.setSettingsOpen(true) }
        shot("f5_ajustes_do_prompter", 1_000)
        device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5, device.displayWidth / 2, device.displayHeight / 4, 20)
        shot("f6_ajustes_do_prompter_fim", 900)
        ui { prompter.setSettingsOpen(false) }
        Thread.sleep(500)
        ui { prompter.showStats() }
        shot("f7_resumo", 1_200)
        ui { prompter.dismissStats() }
        Thread.sleep(500)
        ui { camera.open(CameraPanel.SETTINGS) }
        Thread.sleep(1_200)
        go("Roteiros", "Buscar no título ou no texto")
        shot("g0_roteiros", 1_200)
        go("Adicionar roteiro", "Escrever")
        shot("g1_adicionar", 900)
        go("Escrever", "Novo roteiro")
        shot("g2_editor_novo", 1_200)
        backTo("Roteiros")
        runCatching { device.findObject(By.descStartsWith("Opções de"))?.click() }
        shot("g3_opcoes", 1_000)
        go("Editar", "Editar roteiro")
        shot("g4_editor", 1_200)
        runCatching { device.findObject(By.desc("Texto do roteiro"))?.click() }
        shot("g5_editor_com_teclado", 1_800)
        backTo("Roteiros")
        backTo("Ajustes")
        waitCamera()
        ui { camera.openSettingsPage(SettingsPage.ABOUT) }
        Thread.sleep(900)
        go("Autodiagnóstico", "Começar")
        shot("h0_autodiagnostico", 1_200)
        // Quem saiu pelos ajustes volta para a mesma página deles.
        backTo("Sobre o app")
        shot("h2_de_volta_aos_ajustes")
        go("Sonda do aparelho", "Começar")
        shot("h1_sonda", 1_200)
        backTo("Sobre o app")
        waitCamera()
        mode(CameraMode.VIDEO)
    }

    /** Letras grandes do sistema: o texto cresce, e nada pode ser cortado nem empurrado para fora. */
    @Test
    fun f_largeText() {
        device.executeShellCommand("settings put system font_scale 1.3")
        try {
            Thread.sleep(3_500)
            // A letra maior recria a tela, mas o controlador da câmera continua o mesmo.
            waitCamera()
            shot("i0_letra_grande_video")
            ui { camera.open(CameraPanel.QUICK) }
            shot("i1_letra_grande_painel", 1_000)
            ui { camera.open(CameraPanel.SETTINGS) }
            shot("i2_letra_grande_ajustes", 1_000)
            device.pressBack()
        } finally {
            device.executeShellCommand("settings put system font_scale 1.0")
            Thread.sleep(1_500)
        }
    }

    private companion object {
        /** A largura da amostra que diz se a tela parou. */
        const val SAMPLE_WIDTH = 120
    }
}
