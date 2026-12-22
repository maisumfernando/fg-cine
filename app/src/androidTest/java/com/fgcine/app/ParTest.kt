package com.fgcine.app

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.TvStep
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Os dois aplicativos de verdade no mesmo aparelho: o FG Launcher faz a TV e mostra, numa janela por cima do FG Cine, a
 * imagem que o FG Cine está mandando.
 */
@RunWith(AndroidJUnit4::class)
class ParTest : NaTela() {
    private fun sh(command: String): String = device.executeShellCommand(command)

    private fun <T : Any> until(what: String, limitMs: Long = 25_000, get: () -> T?): T {
        val end = System.currentTimeMillis() + limitMs
        while (System.currentTimeMillis() < end) {
            get()?.let { return it }
            Thread.sleep(80)
        }
        shot("falhou_${what.replace(' ', '_')}", 0, still = false)
        throw AssertionError("Não aconteceu a tempo: $what")
    }

    private fun front() {
        sh("am start -n ${context.packageName}/${MainActivity::class.java.name}")
        Thread.sleep(2_500)
        waitCamera()
    }

    /** Quanta cor e quanta variação há na janela da TV, que fica no canto de baixo, à direita. */
    private fun window(): Pair<Float, Float> {
        val full = instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        var colour = 0f
        var light = 0f
        var square = 0f
        var n = 0
        for (y in 0 until 40) for (x in 0 until 40) {
            val p = full.getPixel((full.width * (0.80f + 0.12f * x / 40)).toInt(), (full.height * (0.90f + 0.06f * y / 40)).toInt())
            val l = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3f
            colour += abs(Color.red(p) - l) + abs(Color.green(p) - l) + abs(Color.blue(p) - l)
            light += l
            square += l * l
            n++
        }
        return colour / n to square / n - (light / n) * (light / n)
    }

    @Test
    fun osDoisJuntos() {
        assumeTrue("o FG Launcher não está instalado", sh("pm list packages $LAUNCHER").isNotBlank())
        checkNotNull(camera.tv)
        mode(CameraMode.VIDEO)
        sh("am start -W -n $LAUNCHER/$LAUNCHER.MainActivity")
        Thread.sleep(14_000)
        shot("p1_o_launcher", still = false)
        front()

        ui { camera.open(CameraPanel.TV) }
        tap("Procurar a TV")
        val found = until("a TV na lista") { camera.tv.state.value.found.firstOrNull() }
        Log.i(TAG, "achada: ${found.peer.name}")
        shot("p2_achou", still = false)
        ui { camera.tv.choose(found) }
        val code = until("o número") { camera.tv.state.value.code }
        Thread.sleep(3_000)
        shot("p3_o_mesmo_numero", still = false)
        Log.i(TAG, "número no celular: $code")
        // A pergunta da TV está na frente e com o foco: OK é o "É o mesmo" dela.
        device.pressKeyCode(KeyEvent.KEYCODE_DPAD_CENTER)
        Thread.sleep(1_500)
        ui { camera.tv.confirm(true) }
        until("autorizada") { camera.tv.state.value.step.takeIf { it == TvStep.READY } }
        // A TV abre a imagem em tela cheia. Aqui isso cobre o próprio FG Cine; quando ele volta para a frente, ela se fecha.
        Thread.sleep(3_500)
        front()
        ui { camera.closePanel() }
        until("a TV fechou a tela cheia") { true.takeIf { !camera.tv.state.value.watching } }
        // Fechar e abrir o FG Cine: a TV o reconhece sozinha e abre a janela.
        ui { camera.tv.onBackground() }
        Thread.sleep(2_500)
        ui { camera.tv.onForeground() }
        until("a TV mostrando a câmera", 40_000) { true.takeIf { camera.tv.state.value.watching } }
        // Sem placa de vídeo, o emulador leva segundos por quadro: espera a imagem, e depois a mudança nela.
        Thread.sleep(6_000)
        val natural = until("a imagem na janela", 60_000) { window().takeIf { it.first > 6f && it.second > 60f } }
        shot("p4_a_janela_da_tv", still = false)
        val changed = System.currentTimeMillis()
        ui { camera.updatePrefs { it.copy(lookId = "pb_classico", lookStrength = 1f) } }
        val gray = until("o look na janela", 60_000) { window().takeIf { it.first < natural.first * 0.3f && it.second > 60f } }
        Log.i(TAG, "janela da TV: natural cor=${natural.first} variação=${natural.second}; preto e branco cor=${gray.first} variação=${gray.second}, ${System.currentTimeMillis() - changed} ms depois")
        shot("p5_o_look_tambem", still = false)
        ui { camera.updatePrefs { it.copy(lookId = null) } }
        until("a cor de volta", 60_000) { window().takeIf { it.first > natural.first * 0.6f } }
        ui { camera.tv.disconnect() }
    }

    private companion object {
        const val TAG = "FGCineTeste"
        const val LAUNCHER = "com.fglauncher.app"
    }
}
