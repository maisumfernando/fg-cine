package com.fgcine.feature.video

import android.content.Context
import android.net.Uri
import android.util.Log
import com.fgcine.core.camera.VendorRecipe
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.storage.PrivateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Uma tentativa de pedir o formato à câmera e o que ela entregou.
 * @param verdict a conferência da imagem do arquivo de teste; nulo se nem chegou a gravar.
 */
class SearchAttempt(val recipe: String, val mime: String, val cameraFps: Double, val fileFps: Double, val verdict: ImageVerdict?, val problem: String?) {
    val works: Boolean get() = verdict == ImageVerdict.CONFERE

    fun describe(): String = buildString {
        append(recipe).append(if (mime == Mime.AVC) " (H.264)" else "")
        append(": câmera a ").append("%.1f".format(java.util.Locale.ROOT, cameraFps))
        if (verdict != null) append(", arquivo a ").append("%.1f".format(java.util.Locale.ROOT, fileFps)).append(", ").append(verdict.label)
        if (problem != null) append(", ").append(problem)
    }
}

/**
 * Procura como fazer a câmera entregar um formato que ela não anuncia. Os aplicativos do fabricante conseguem porque
 * avisam a câmera, ao abrir a sessão, que o uso é vídeo e em que taxa. Que aviso cada aparelho espera não está escrito
 * em lugar nenhum: aqui se tenta um por um, mede-se a taxa que o sensor entrega e, quando ela está certa, grava-se um
 * teste e confere-se a imagem. Só o que passa em tudo é liberado.
 */
class FormatSearch(private val context: Context, private val engine: CameraEngine) {
    class Result(val route: FormatRoute?, val attempts: List<SearchAttempt>)

    /**
     * @param onStep qual tentativa está em curso e quantas são.
     * @param keepGoing falso para desistir no meio.
     */
    suspend fun run(cameraId: String, width: Int, height: Int, fps: Int, mimes: List<String>, bitrateBps: Int, onStep: (step: Int, total: Int) -> Unit, keepGoing: () -> Boolean): Result {
        val attempts = ArrayList<SearchAttempt>()
        val ladder = VendorRecipe.ladder(width, height, fps)
        for ((index, recipe) in ladder.withIndex()) {
            if (!keepGoing()) break
            onStep(index + 1, ladder.size)
            for (mime in mimes) {
                val attempt = attempt(cameraId, width, height, fps, mime, bitrateBps, recipe)
                attempts += attempt
                Log.i(LOG_TAG, "busca ${width}x$height a $fps na camera $cameraId: ${attempt.describe()}")
                if (attempt.works) {
                    return Result(FormatRoute(RouteKind.DIRETO, recipe.id, onlyMime = mime.takeIf { mimes.indexOf(it) > 0 }), attempts)
                }
                // Outro codificador só ajuda se a câmera entregou a taxa e o que falhou foi a imagem.
                if (attempt.cameraFps < fps * RATE_SHARE) break
            }
        }
        return Result(null, attempts)
    }

    private suspend fun attempt(cameraId: String, width: Int, height: Int, fps: Int, mime: String, bitrateBps: Int, recipe: VendorRecipe): SearchAttempt {
        var cameraFps = 0.0
        val job = CameraJob.Video(width, height, fps, mime, bitrateBps, FormatRoute(RouteKind.DIRETO, recipe.id), recipe, stabilization = true, aspect = width.toFloat() / height)
        try {
            engine.open(cameraId, job, CameraFraming())
            cameraFps = settledFps(fps)
            if (cameraFps < fps * RATE_SHARE) return SearchAttempt(recipe.id, mime, cameraFps, 0.0, null, null)
            val name = "busca_${System.nanoTime()}"
            engine.startRecording(CameraEngine.ClipRequest(name, TEST_ALBUM, private = true, withAudio = false, audioKbps = 256, gopSeconds = 1.0, flat = false), 0)
            delay(TEST_MS)
            cameraFps = engine.sensorFps
            val clip = engine.stopRecording() ?: return SearchAttempt(recipe.id, mime, cameraFps, 0.0, null, "não gravou")
            val uri = clip.uri ?: return SearchAttempt(recipe.id, mime, cameraFps, clip.averageFps, null, clip.problem ?: "não gravou")
            val verdict = ClipIntegrity.check(context, uri, clip.references).verdict
            erase(uri)
            val slow = clip.averageFps < fps * RATE_SHARE
            return SearchAttempt(recipe.id, mime, cameraFps, clip.averageFps, if (slow && verdict == ImageVerdict.CONFERE) ImageVerdict.INCONCLUSIVA else verdict, if (slow) "o arquivo não acompanhou" else null)
        } catch (t: CancellationException) {
            // Desistiram no meio do teste: a gravação fecha antes de a câmera voltar para quem chamou.
            withContext(NonCancellable) { runCatching { engine.stopRecording()?.uri?.let(::erase) } }
            throw t
        } catch (t: Throwable) {
            runCatching { engine.stopRecording()?.uri?.let(::erase) }
            return SearchAttempt(recipe.id, mime, cameraFps, 0.0, null, t.message ?: "falhou")
        }
    }

    /** A taxa depois de a câmera assentar. Sai assim que ela já mostra a taxa pedida. */
    private suspend fun settledFps(fps: Int): Double {
        var best = 0.0
        repeat(SETTLE_STEPS) {
            delay(SETTLE_STEP_MS)
            best = engine.sensorFps
            if (best >= fps * RATE_SHARE) return best
        }
        return best
    }

    private fun erase(uri: Uri) {
        val file = File(uri.path.orEmpty())
        File(file.parentFile, file.nameWithoutExtension + ".json").delete()
        file.delete()
    }

    /** Apaga o que sobrou de uma busca interrompida. */
    fun cleanUp() = PrivateStore(context).roots.forEach { File(it, TEST_ALBUM).deleteRecursively() }

    private companion object {
        const val LOG_TAG = "FGCine"
        const val TEST_ALBUM = "Diagnostico"
        const val RATE_SHARE = 0.95
        const val SETTLE_STEPS = 6
        const val SETTLE_STEP_MS = 250L
        const val TEST_MS = 2_600L
    }
}
