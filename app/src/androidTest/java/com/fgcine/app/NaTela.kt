package com.fgcine.app

import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.options.FormatKnowledge
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.feature.teleprompter.TeleprompterViewModel
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraState
import com.fgcine.feature.video.CameraViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.junit.Before
import java.io.File

/** O app aberto de verdade, com as mãos do teste sobre ele. */
abstract class NaTela {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val device = UiDevice.getInstance(instrumentation)
    protected val context = instrumentation.targetContext
    protected val folder by lazy { File(context.getExternalFilesDir(null), "telas").apply { mkdirs() } }

    protected fun activity(): MainActivity {
        var found: MainActivity? = null
        instrumentation.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
        return checkNotNull(found) { "O app não está na tela." }
    }

    protected val camera: CameraViewModel by lazy { ViewModelProvider(activity())[CameraViewModel::class.java] }
    protected val prompter: TeleprompterViewModel by lazy { ViewModelProvider(activity())[TeleprompterViewModel::class.java] }

    protected val inner: MutableStateFlow<CameraState> by lazy { hidden(camera, "_state") }
    protected val pura: DeviceProfile by lazy {
        val json = Json { ignoreUnknownKeys = true; allowSpecialFloatingPointValues = true }
        json.decodeFromString(DeviceProfile.serializer(), instrumentation.context.assets.open("perfil_pura80pro.json").bufferedReader().use { it.readText() })
    }
    protected val back: CameraFacts get() = checkNotNull(pura.mainBack)
    protected val front: CameraFacts get() = checkNotNull(pura.mainFront)

    /** Mostra uma câmera do Pura, sem abri-la. */
    protected fun become(facts: CameraFacts, mode: CameraMode, wanted: VideoSettings, known: FormatKnowledge = FormatKnowledge()) {
        plant(camera, "profile", pura)
        plant(camera, "cameraId", facts.id)
        plant(camera, "knowledge", known)
        plant(camera, "requested", wanted.copy(mode = mode.name))
        ui {
            val settings: VideoSettings = call(camera, "effective", wanted, facts, mode)
            val job: Any = call(camera, "jobFor", mode, facts, settings)
            inner.update { it.copy(mode = mode, modes = CameraMode.entries, settings = settings, viewAspect = call(job, "getAspect"), isFront = facts.isFront, macroLens = VideoOptions.macroLens(pura), notice = null) }
            inner.update { it.copy(offer = call(camera, "offer", facts, settings, job)) }
            inner.update { it.copy(offer = it.offer.copy(hasFlash = !facts.isFront, evRange = -24..24, evStep = 1f / 6)) }
            inner.update { it.copy(zoomModel = call(camera, "zoomModel"), zoom = 1f) }
            inner.update { it.copy(zoomFloor = it.zoomModel.min, zoomCeiling = it.zoomModel.max) }
        }
        awake()
        Thread.sleep(900)
    }

    /** Aberta e acordada: o emulador não tem a câmera do Pura, e o teste não toca na tela por minutos. */
    protected fun awake() {
        plant(camera, "lastInteractionMs", System.currentTimeMillis())
        inner.update { it.copy(ready = true, opening = false, standby = false, cameraProblem = null) }
    }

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
    protected fun closeSystemDialogs() {
        repeat(3) {
            val dialog = device.findObject(By.textContains("keeps stopping")) ?: device.findObject(By.textContains("isn't responding")) ?: return
            (device.findObject(By.text("Close app")) ?: device.findObject(By.text("Wait")) ?: dialog).click()
            Thread.sleep(800)
        }
    }

    /** Um campo que o app não mostra: serve para pôr na tela um estado que levaria minutos, ou outro celular, para acontecer. */
    @Suppress("UNCHECKED_CAST")
    protected fun <T> hidden(owner: Any, name: String): T = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T

    protected fun plant(owner: Any, name: String, value: Any?) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)

    @Suppress("UNCHECKED_CAST")
    protected fun <T> call(owner: Any, name: String, vararg with: Any?): T =
        owner.javaClass.methods.plus(owner.javaClass.declaredMethods).first { it.name == name && it.parameterCount == with.size }.apply { isAccessible = true }.invoke(owner, *with) as T

    protected fun waitCamera(limitMs: Long = 12_000) {
        val until = System.currentTimeMillis() + limitMs
        while (System.currentTimeMillis() < until) {
            val s = camera.state.value
            if (s.ready && !s.opening) break
            Thread.sleep(100)
        }
        Thread.sleep(700)
    }

    /** O leitor da tela guarda onde cada coisa estava, e não percebe o que só mudou de lugar: isto o faz ler de novo. */
    protected fun readAgain() {
        runCatching { instrumentation.uiAutomation.let { it.serviceInfo = it.serviceInfo } }
    }

    /** O emulador desenha devagar: uma captura no meio de uma animação mostraria um defeito que não existe. */
    protected fun settle(limitMs: Long = 4_000) {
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
    protected fun waitFree(limitMs: Long = 40_000) {
        val until = System.currentTimeMillis() + limitMs
        while (System.currentTimeMillis() < until && camera.state.value.let { it.busy || it.capturing || it.developing > 0 }) Thread.sleep(150)
    }

    /** @param scale o tamanho da captura em relação à tela. */
    protected fun shot(name: String, waitMs: Long = 700, still: Boolean = true, scale: Float = 0.5f) {
        Thread.sleep(waitMs)
        if (still) settle()
        val file = File(folder, "$name.png")
        // A captura vem primeiro: procurar janelas do sistema leva segundos, e um aviso passageiro já teria sumido.
        device.takeScreenshot(file, scale, 90)
        readAgain()
        runCatching { File(folder, "$name.xml").outputStream().use { device.dumpWindowHierarchy(it) } }
        if (device.hasObject(By.textContains("keeps stopping")) || device.hasObject(By.textContains("isn't responding"))) {
            closeSystemDialogs()
            device.takeScreenshot(file, scale, 90)
        }
    }

    protected fun ui(action: () -> Unit) = instrumentation.runOnMainSync(action)

    /** Toca no que tem este texto ou este nome. A tela ainda pode estar chegando ao lugar: espera e tenta de novo. */
    protected fun tap(text: String): Boolean {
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
    protected fun go(text: String, next: String): Boolean {
        repeat(4) {
            tap(text)
            readAgain()
            if (device.wait(Until.hasObject(By.text(next)), 2_500) == true) return true
        }
        return false
    }

    /** Volta até [text] aparecer: com o teclado aberto, o primeiro Voltar só o fecha. */
    protected fun backTo(text: String) {
        repeat(4) {
            readAgain()
            if (device.wait(Until.hasObject(By.text(text)), 1_500) == true) return
            device.pressBack()
            Thread.sleep(900)
        }
    }

    protected fun mode(mode: CameraMode) {
        waitFree()
        ui { camera.setMode(mode) }
        Thread.sleep(200)
        waitCamera()
    }

    protected fun turn(degrees: Int) {
        ui { camera.deviceOrientation = degrees }
        Thread.sleep(700)
    }

    /** Em pé e dos dois lados. */
    protected fun around(name: String) {
        shot(name)
        turn(90)
        shot("${name}_deitado_esq", 300)
        turn(270)
        shot("${name}_deitado_dir", 300)
        turn(0)
    }

    private companion object {
        /** A largura da amostra que diz se a tela parou. */
        const val SAMPLE_WIDTH = 120
    }
}
