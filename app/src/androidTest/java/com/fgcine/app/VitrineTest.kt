package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.storage.ClipNaming
import com.fgcine.core.storage.ClipStore
import com.fgcine.feature.teleprompter.engine.ScrollMode
import com.fgcine.feature.video.CameraEngine
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.FocusState
import com.fgcine.feature.video.LightScene
import com.fgcine.feature.video.SettingsPage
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
    private val inner: MutableStateFlow<CameraState> by lazy { hidden(camera, "_state") }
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

    private fun take(name: String, still: Boolean = true) = shot(name, 500, still, scale = 0.85f)

    private fun cleanStatusBar() {
        device.executeShellCommand("settings put global sysui_demo_allowed 1")
        for (extra in listOf("enter", "clock -e hhmm 0941", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4", "network -e mobile hide", "notifications -e visible false")) {
            device.executeShellCommand("am broadcast -a com.android.systemui.demo -e command $extra")
        }
    }

    @Test
    fun a_camera() {
        cleanStatusBar()
        ui { camera.updateSettings { it.copy(mime = Mime.AVC, width = 1280, height = 720, fps = 30) } }
        mode(CameraMode.VIDEO)
        show("cidade")
        take("01_video")
        ui { camera.updatePrefs { it.copy(grid = true, histogram = true, peaking = true, zebra = true) } }
        take("13_ferramentas")
        ui { camera.updatePrefs { it.copy(grid = false, histogram = false, peaking = false, zebra = false) } }
        ui { camera.updatePrefs { it.copy(lookId = "cinema_ambar") } }
        ui { camera.open(CameraPanel.LOOKS) }
        Thread.sleep(2_500)
        take("11_looks")
        ui { camera.closePanel() }
        ui { camera.updatePrefs { it.copy(lookId = null) } }
        Thread.sleep(500)
        ui { camera.toggleRecording() }
        Thread.sleep(8_000)
        take("02_gravando", still = false)
        ui { camera.toggleRecording() }
        waitFree()
        ui { camera.state.value.notice?.let { camera.dismissNotice(it.id) } }
        mode(CameraMode.PRO)
        show("cidade")
        tap("Obturador")
        take("30_pro")
        mode(CameraMode.FOTO)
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
        mode(CameraMode.NOITE)
        show("cidade")
        take("44_noite")
        mode(CameraMode.LUZ)
        show("cidade")
        ui { camera.updatePrefs { it.copy(lightScene = LightScene.CARROS.name) } }
        take("45_luz_longa")
        // Deitado, com os looks ao lado da imagem.
        mode(CameraMode.VIDEO)
        show("lago", sideways = true)
        turn(270)
        ui { camera.updatePrefs { it.copy(lookId = "positivo_vivido") } }
        ui { camera.open(CameraPanel.LOOKS) }
        Thread.sleep(2_500)
        take("16_looks_deitado")
        ui { camera.closePanel() }
        ui { camera.updatePrefs { it.copy(lookId = null) } }
        turn(0)
        ui { camera.open(CameraPanel.SETTINGS) }
        take("20_ajustes")
        ui { camera.openSettingsPage(SettingsPage.VIDEO) }
        take("21_ajustes_video")
        feed?.stop()
    }

    @Test
    fun b_prompter() {
        cleanStatusBar()
        mode(CameraMode.PROMPTER)
        ui { prompter.updatePrefs { it.copy(mode = ScrollMode.VOZ, countdown = false) } }
        show("fala")
        Thread.sleep(2_000)
        take("80_teleprompter")
        ui { prompter.toggleRunning() }
        Thread.sleep(1_500)
        // As palavras chegam como se o reconhecimento as tivesse ouvido.
        val hear = prompter.javaClass.getDeclaredMethod("onHeard", List::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        val words = "olá este é um roteiro de exemplo para você testar o teleprompter do fg cine leia em voz alta e veja".split(" ")
        for (n in 4..words.size step 4) {
            hear.invoke(prompter, words.take(n), false)
            Thread.sleep(400)
        }
        take("81_teleprompter_seguindo", still = false)
        // Um vídeo de quem fala, para a galeria.
        ui { camera.toggleRecording() }
        Thread.sleep(6_000)
        ui { camera.toggleRecording() }
        waitFree()
        ui { prompter.dismissStats() }
        ui { prompter.setSettingsOpen(true) }
        take("82_teleprompter_ajustes")
        ui { prompter.setSettingsOpen(false) }
        Thread.sleep(500)
        ui {
            prompter.create("Review da TV: abertura", "# Abertura\nEsta TV chegou há duas semanas, e eu já sei o que mudou na sala. [PAUSA]\n\n# Imagem\nO preto é **preto de verdade**, e isso aparece à noite.", "Reviews")
            prompter.create("Chamada do canal", "Toda semana sai um teste novo, feito com o aparelho na mão e sem pressa. [OLHE AQUI] Se isso ajuda você a escolher, inscreva-se.", "Canal")
            prompter.create("Carta de apresentação", "Trabalho com atendimento ao público há mais de dez anos e aprendi a explicar o que é complicado com palavras simples.", "Pessoal")
        }
        ui { camera.open(CameraPanel.SETTINGS) }
        Thread.sleep(1_000)
        go("Roteiros", "Buscar no título ou no texto")
        take("50_roteiros")
        runCatching { device.findObject(By.descStartsWith("Opções de Review"))?.click() }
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
        fun save(picture: Bitmap, hour: Int, minute: Int) {
            val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
            store.savePhoto(ClipNaming.photoName(LocalDateTime.now().withHour(hour).withMinute(minute)), bytes, 0)
        }
        save(Bitmap.createBitmap(town, 100, 900, 900, 900), 6, 2)
        save(Bitmap.createBitmap(lake, 380, 60, 700, 700), 6, 41)
        save(Bitmap.createBitmap(town, 0, 0, 1_080, 1_440), 7, 5)
        save(Bitmap.createBitmap(lake, 0, 740, 1_080, 700), 7, 12)
        mode(CameraMode.FOTO)
        // A mais nova: é a que a miniatura mostra.
        save(lake, 23, 58)
        tap("Galeria")
        Thread.sleep(1_500)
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
        device.pressBack()
        Thread.sleep(500)
        device.pressBack()
        Thread.sleep(500)
        feed?.stop()
        ui { camera.open(CameraPanel.SETTINGS) }
        ui { camera.openSettingsPage(SettingsPage.ABOUT) }
        Thread.sleep(900)
        go("Autodiagnóstico", "Começar")
        take("95_autodiagnostico")
    }
}
