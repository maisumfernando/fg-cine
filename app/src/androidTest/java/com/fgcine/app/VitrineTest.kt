package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.fgcine.app.diagnostics.DiagnosticUiState
import com.fgcine.app.diagnostics.DiagnosticViewModel
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.capabilities.options.FormatKnowledge
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.monitor.Peer
import com.fgcine.core.storage.ClipNaming
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.thermal.DeviceVitals
import com.fgcine.feature.teleprompter.engine.ScrollMode
import com.fgcine.feature.video.CameraEngine
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraTelemetry
import com.fgcine.feature.video.FocusState
import com.fgcine.feature.video.LightScene
import com.fgcine.feature.video.SettingsPage
import com.fgcine.feature.video.TvState
import com.fgcine.feature.video.TvStep
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime

/**
 * As imagens do site: o app de verdade no emulador, com uma foto no lugar do que a câmera emulada mostraria. A foto entra
 * pela mesma porta dos quadros da câmera, então looks, zebra, histograma, teleprompter e gravação agem sobre ela.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VitrineTest : NaTela() {
    private val engine: CameraEngine by lazy { hidden(camera, "engine") }
    private val measures: MutableStateFlow<CameraTelemetry> by lazy { hidden(camera, "_telemetry") }
    private var feed: Feed? = null

    private class Feed(private val surface: Surface, private val picture: Bitmap) {
        private val thread = HandlerThread("vitrine").apply { start() }
        private val handler = Handler(thread.looper)
        @Volatile private var going = true
        private val next = object : Runnable {
            override fun run() {
                if (!going) return
                runCatching {
                    val canvas = surface.lockCanvas(null)
                    canvas.drawBitmap(picture, 0f, 0f, null)
                    surface.unlockCanvasAndPost(canvas)
                }.onFailure { Log.w("FGCineTeste", "vitrine", it) }
                handler.postDelayed(this, 33)
            }
        }

        fun start() = apply { handler.post(next) }

        fun stop() {
            going = false
            thread.quitSafely()
            thread.join(1_000)
        }
    }

    private fun photo(name: String): Bitmap = instrumentation.context.assets.open("vitrine/$name.jpg").use { checkNotNull(BitmapFactory.decodeStream(it)) }

    /** O miolo da foto na proporção pedida. */
    private fun fit(source: Bitmap, width: Int, height: Int): Bitmap {
        val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
        val w = (width / scale).toInt()
        val h = (height / scale).toInt()
        val left = (source.width - w) / 2
        val top = (source.height - h) / 2
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(source, Rect(left, top, left + w, top + h), Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    /**
     * Põe a foto no visor.
     * @param sideways a cena é a de quem segura o celular deitado.
     */
    private fun show(name: String, sideways: Boolean = false) {
        feed?.stop()
        runBlocking { engine.controller.stop() }
        val wide = !camera.state.value.photoCapture
        val (long, short) = if (wide) 1_280 to 720 else 1_280 to 960
        val picture = if (sideways) {
            fit(photo(name), long, short)
        } else {
            val upright = fit(photo(name), short, long)
            Bitmap.createBitmap(upright, 0, 0, short, long, Matrix().apply { postRotate(-engine.previewRotation.toFloat()) }, true)
        }
        engine.onFocus = null
        val surface = engine.pipelineControls.configureInput(picture.width, picture.height, 30)
        feed = Feed(surface, picture).start()
        Thread.sleep(900)
    }

    private fun take(name: String, still: Boolean = true) {
        awake()
        shot(name, 700, still, scale = 0.85f)
    }

    private fun cleanStatusBar() {
        device.executeShellCommand("settings put global sysui_demo_allowed 1")
        for (extra in listOf("enter", "clock -e hhmm 0941", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4", "network -e mobile hide", "notifications -e visible false")) {
            device.executeShellCommand("am broadcast -a com.android.systemui.demo -e command $extra")
        }
    }

    /** Os mostradores com os valores de uma gravação comum: o emulador não tem som, calor nem a taxa de uma câmera de verdade. */
    private fun stage(fps: Double, change: (CameraTelemetry) -> CameraTelemetry = { it }) {
        hidden<Job?>(camera, "ticker")?.cancel()
        Thread.sleep(200)
        measures.update {
            change(it.copy(realFps = fps, fpsIsLow = false, gaps = 0, peakLeft = 0.21f, peakRight = 0.17f, vitals = DeviceVitals(0, 86, 31.4, false), remainingSeconds = 9_360, iso = 100, exposureNs = 8_000_000L))
        }
        Thread.sleep(250)
    }

    private val fourK = VideoSettings(width = 3840, height = 2160, fps = 30)

    @Test
    fun a_camera() {
        cleanStatusBar()
        mode(CameraMode.VIDEO)
        become(back, CameraMode.VIDEO, fourK)
        show("lago")
        stage(30.0)
        take("01_video")
        tap("Zoom 1×")
        shot("97_zoom", 900, still = false, scale = 0.85f)
        Thread.sleep(3_500)
        inner.update { it.copy(recording = true) }
        stage(30.0) { it.copy(elapsedMs = 84_000) }
        take("02_gravando", still = false)
        inner.update { it.copy(recording = false) }
        ui { camera.updatePrefs { it.copy(grid = true, level = true, histogram = true, technicalData = true, zebra = true) } }
        stage(30.0)
        take("13_ferramentas")
        ui { camera.updatePrefs { it.copy(grid = false, level = false, histogram = false, technicalData = false, zebra = false) } }
        inner.update { it.copy(settings = it.settings.copy(lookId = "cinema_ambar")) }
        ui { camera.updatePrefs { it.copy(lookStrength = 0.85f) } }
        ui { camera.open(CameraPanel.LOOKS) }
        Thread.sleep(2_500)
        take("11_looks")
        ui { camera.closePanel() }
        // A TV já autorizada e mostrando a câmera: no emulador não há outra tela.
        val tv: MutableStateFlow<TvState> = hidden(camera.tv, "_state")
        val before = tv.value
        val room = Peer("vitrine", "TV da sala")
        tv.value = before.copy(step = TvStep.READY, tv = room, known = listOf(room), watching = true)
        ui { camera.open(CameraPanel.TV) }
        take("96_tv")
        ui { camera.closePanel() }
        tv.value = before
        become(front, CameraMode.VIDEO, fourK, FormatKnowledge(mapOf("3840x2160@30" to FormatRoute(RouteKind.DIRETO, recipe = "comum"))))
        stage(30.0)
        ui { camera.open(CameraPanel.FORMATS) }
        take("15_formatos")
        ui { camera.closePanel() }
        become(back, CameraMode.PRO, fourK)
        show("lago")
        stage(30.0)
        inner.update { it.copy(manual = ManualControls(iso = 100, exposureNs = 16_666_666L)) }
        Thread.sleep(400)
        tap("Obturador")
        take("30_pro")
        become(back, CameraMode.LENTA, fourK.copy(slowFps = 240))
        show("cidade")
        take("61_lenta")
        become(back, CameraMode.LAPSO, fourK)
        show("cidade")
        take("62_lapso")
    }

    @Test
    fun a_photo() {
        cleanStatusBar()
        mode(CameraMode.FOTO)
        become(back, CameraMode.FOTO, VideoSettings())
        show("lago")
        take("40_foto")
        device.click(device.displayWidth * 55 / 100, device.displayHeight * 38 / 100)
        Thread.sleep(250)
        inner.update { it.copy(focus = FocusState.HELD, quickEv = 2) }
        take("42_foco")
        inner.update { it.copy(focus = FocusState.FOLLOWING, quickEv = 0) }
        ui { camera.open(CameraPanel.QUICK) }
        take("14_painel")
        ui { camera.closePanel() }
        become(back, CameraMode.NOITE, VideoSettings())
        show("cidade")
        take("44_noite")
        become(back, CameraMode.LUZ, VideoSettings(lightScene = LightScene.CARROS.name))
        show("cidade")
        take("45_luz_longa")
        // Deitado, com os looks ao lado da imagem.
        become(back, CameraMode.VIDEO, fourK)
        show("lago", sideways = true)
        turn(270)
        inner.update { it.copy(settings = it.settings.copy(lookId = "positivo_vivido")) }
        ui { camera.updatePrefs { it.copy(lookStrength = 1f) } }
        ui { camera.open(CameraPanel.LOOKS) }
        Thread.sleep(2_500)
        stage(30.0)
        take("16_looks_deitado")
        ui { camera.closePanel() }
        turn(0)
        feed?.stop()
    }

    @Test
    fun b_prompter() {
        cleanStatusBar()
        ui {
            prompter.create("Chamada do canal", "Toda semana sai um teste novo, feito com o aparelho na mão e sem pressa. [OLHE AQUI] Se isso ajuda você a escolher, inscreva-se.", "Canal")
            prompter.create("Carta de apresentação", "Trabalho com atendimento ao público há mais de dez anos e aprendi a explicar o que é complicado com palavras simples.", "Pessoal")
            prompter.select(prompter.create("Um mês com a TV nova", "# Abertura\nEsta TV chegou há um mês, e eu já sei o que mudou na minha sala. [PAUSA] O preto é **preto de verdade**, e isso aparece à noite, com a luz apagada.\n\n# Som\nO som surpreende para uma TV tão fina, mas não substitui uma caixa. [OLHE AQUI]\n\n# Encerramento\nSe este vídeo ajudou você a escolher, conte nos comentários.", "Reviews"))
        }
        mode(CameraMode.PROMPTER)
        ui { prompter.updatePrefs { it.copy(mode = ScrollMode.VOZ, countdown = false) } }
        become(front, CameraMode.PROMPTER, fourK.copy(width = 1920, height = 1080))
        show("fundo")
        Thread.sleep(2_000)
        take("80_teleprompter")
        ui { prompter.toggleRunning() }
        Thread.sleep(1_500)
        // As palavras chegam como se o reconhecimento as tivesse ouvido.
        val hear = prompter.javaClass.getDeclaredMethod("onHeard", List::class.java, Boolean::class.javaPrimitiveType, Long::class.javaPrimitiveType).apply { isAccessible = true }
        val words = "esta tv chegou há um mês e eu já sei".split(" ")
        for (n in 2..words.size step 2) {
            hear.invoke(prompter, words.take(n), false, System.currentTimeMillis())
            Thread.sleep(400)
        }
        inner.update { it.copy(recording = true) }
        stage(30.0) { it.copy(elapsedMs = 7_000) }
        take("81_teleprompter_seguindo", still = false)
        inner.update { it.copy(recording = false) }
        ui { prompter.toggleRunning() }
        ui { prompter.dismissStats() }
        ui { prompter.setSettingsOpen(true) }
        take("82_teleprompter_ajustes")
        ui { prompter.setSettingsOpen(false) }
        Thread.sleep(500)
        ui { camera.open(CameraPanel.SETTINGS) }
        Thread.sleep(1_000)
        take("20_ajustes")
        go("Roteiros", "Buscar no título ou no texto")
        take("50_roteiros")
        runCatching { device.findObject(By.descStartsWith("Opções de Um mês"))?.click() }
        Thread.sleep(900)
        go("Editar", "Editar roteiro")
        take("51_editor")
        feed?.stop()
    }

    @Test
    fun c_gallery() {
        cleanStatusBar()
        val store = ClipStore(context)
        val lake = photo("lago")
        val town = photo("cidade")
        fun save(picture: Bitmap, hour: Int, minute: Int): Uri {
            val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
            return store.savePhoto(ClipNaming.photoName(LocalDateTime.now().withHour(hour).withMinute(minute)), bytes, 0)
        }
        save(Bitmap.createBitmap(town, 100, 900, 900, 900), 6, 2)
        save(Bitmap.createBitmap(lake, 380, 60, 700, 700), 6, 41)
        save(Bitmap.createBitmap(town, 0, 0, 1_080, 1_440), 7, 5)
        save(Bitmap.createBitmap(lake, 0, 740, 1_080, 700), 7, 12)
        mode(CameraMode.FOTO)
        // A mais nova: é a que a miniatura mostra, e a que abre.
        val newest = save(lake, 9, 38)
        inner.update { it.copy(latestCapture = newest) }
        Thread.sleep(1_200)
        tap("Galeria")
        Thread.sleep(3_500)
        take("92_foto_inteira")
        tap("Detalhes")
        take("93_detalhes")
        device.pressBack()
        Thread.sleep(700)
        tap("Ver a galeria toda")
        Thread.sleep(1_200)
        take("91_galeria")
        device.pressBack()
        waitCamera()
        mode(CameraMode.VIDEO)
        show("cidade")
        ui { camera.open(CameraPanel.QUICK) }
        Thread.sleep(600)
        tap("Modo ajuda")
        Thread.sleep(700)
        tap("Gravar vídeo")
        take("71_ajuda")
        feed?.stop()
    }

    @Test
    fun d_diagnostics() {
        cleanStatusBar()
        ui { camera.open(CameraPanel.SETTINGS) }
        ui { camera.openSettingsPage(SettingsPage.ABOUT) }
        Thread.sleep(900)
        go("Autodiagnóstico", "Começar")
        val diagnostics = ViewModelProvider(activity())[DiagnosticViewModel::class.java]
        val shown: MutableStateFlow<DiagnosticUiState> = hidden(diagnostics, "_state")
        ui { shown.value = DiagnosticUiState.Running("Procurando 4K a 60 na frontal, pedido 5 de 14", 0.42f) }
        Thread.sleep(900)
        take("95_autodiagnostico")
        ui { shown.value = DiagnosticUiState.Idle }
    }
}
