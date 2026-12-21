package com.fgcine.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Passa por todas as telas e guarda, de cada uma, a captura e a árvore de elementos. O roteiro `ferramentas/telas.py`
 * lê as duas e aponta sobreposições, textos cortados, toques pequenos demais e elementos fora da grade.
 */
@RunWith(AndroidJUnit4::class)
class TelasTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext
    private val folder by lazy { File(context.getExternalFilesDir(null), "telas").apply { mkdirs() } }
    private var step = 0

    @Before
    fun open() {
        // A imagem do visor muda sempre: esperar a tela "parar" nunca terminaria.
        Configurator.getInstance().setWaitForIdleTimeout(0).setWaitForSelectorTimeout(3_000).setActionAcknowledgmentTimeout(200)
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), 15_000)
        Thread.sleep(6_000)
    }

    private fun shot(name: String, waitMs: Long = 900) {
        Thread.sleep(waitMs)
        step++
        val base = "%02d_%s".format(step, name)
        device.takeScreenshot(File(folder, "$base.png"), 0.5f, 90)
        runCatching { File(folder, "$base.xml").outputStream().use { device.dumpWindowHierarchy(it) } }
    }

    private fun tap(text: String): Boolean {
        val target = device.findObject(By.text(text)) ?: device.findObject(By.desc(text)) ?: device.findObject(By.descContains(text)) ?: return false
        target.click()
        return true
    }

    @Test
    fun allScreens() {
        shot("abertura", 500)
        tap("Depois")
        shot("video")
        for (mode in listOf("FOTO", "PRO", "PROMPTER", "VÍDEO")) {
            tap(mode)
            shot(mode.lowercase().replace("í", "i"), 3_500)
        }
        tap("Ajustes")
        shot("ajustes")
        device.pressBack()
        tap("Looks")
        shot("looks")
        device.pressBack()
        tap("FOTO")
        Thread.sleep(2_500)
        tap("Tirar foto") || tap("Fotografar")
        shot("foto_tirada", 4_000)
        tap("Galeria")
        shot("galeria", 2_500)
    }
}
