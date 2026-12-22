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
 * @param bridged a imagem passou pela GPU em vez de ir direto ao codificador.
 * @param image a conferência da imagem do arquivo de teste; nulo se nem chegou a gravar.
 */
class SearchAttempt(val recipe: String, val mime: String, val bridged: Boolean, val cameraFps: Double, val fileFps: Double = 0.0, val image: ClipIntegrityResult? = null, val problem: String? = null) {
    val works: Boolean get() = image?.verdict == ImageVerdict.CONFERE && problem == null

    /** Que parte do visor o arquivo mostra. Um arquivo mais aberto que o visor não atrapalha: nada do que se vê se perde. */
    val viewCrop: Float get() = image?.zoom?.takeIf { it > SAME_FRAME }?.let { (1 / it).toFloat() } ?: 1f

    fun describe(): String = buildString {
        fun number(value: Double, places: Int = 1) = "%.${places}f".format(java.util.Locale.ROOT, value)
        append(recipe)
        if (bridged) append(", pela GPU")
        if (mime == Mime.AVC) append(" (H.264)")
        append(": câmera a ").append(number(cameraFps))
        if (image != null) {
            append(", arquivo a ").append(number(fileFps)).append(", ").append(image.verdict.label).append(" (").append(number(image.likeness, 2))
            if (kotlin.math.abs(image.zoom - 1) > 0.01) append(", quadro ").append(number(image.zoom, 2)).append("×")
            append(")")
        }
        if (problem != null) append(", ").append(problem)
    }

    private companion object {
        const val SAME_FRAME = 1.03
    }
}

/**
 * Procura como fazer a câmera entregar um formato que ela não anuncia. Os aplicativos do fabricante conseguem porque
 * avisam a câmera, ao abrir a sessão, que o uso é vídeo e em que taxa. Que aviso cada aparelho espera não está escrito
 * em lugar nenhum: aqui se tenta um por um, mede-se a taxa que o sensor entrega e, quando ela está certa, grava-se um
 * teste e confere-se a imagem. Só o que passa em tudo é liberado.
 *
 * Quando a taxa vem certa e a imagem não, o codificador não entendeu os quadros que a câmera montou naquele modo: o mesmo
 * pedido é repetido com eles passando pela GPU, que os lê como a tela os leria.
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
            suspend fun ask(mime: String, bridged: Boolean): SearchAttempt = attempt(cameraId, width, height, fps, mime, bitrateBps, recipe, bridged).also {
                attempts += it
                Log.i(LOG_TAG, "busca ${width}x$height a $fps na camera $cameraId: ${it.describe()}")
            }
            var delivers = true
            for (mime in mimes) {
                val attempt = ask(mime, bridged = false)
                if (attempt.works) {
                    return Result(FormatRoute(RouteKind.DIRETO, recipe.id, onlyMime = mime.takeIf { mimes.indexOf(it) > 0 }, viewCrop = attempt.viewCrop), attempts)
                }
                // Outro codificador só ajuda se a câmera entregou a taxa e o que falhou foi a imagem.
                delivers = attempt.cameraFps >= fps * RATE_SHARE
                if (!delivers) break
            }
            if (delivers && keepGoing() && ask(mimes.first(), bridged = true).works) return Result(FormatRoute(RouteKind.GPU, recipe.id, bridged = true), attempts)
        }
        return Result(null, attempts)
    }

    private suspend fun attempt(cameraId: String, width: Int, height: Int, fps: Int, mime: String, bitrateBps: Int, recipe: VendorRecipe, bridged: Boolean): SearchAttempt {
        var cameraFps = 0.0
        val route = FormatRoute(if (bridged) RouteKind.GPU else RouteKind.DIRETO, recipe.id, bridged = bridged)
        val job = CameraJob.Video(width, height, fps, mime, bitrateBps, route, recipe, stabilization = true, aspect = width.toFloat() / height)
        try {
            engine.open(cameraId, job, CameraFraming())
            cameraFps = settledFps(fps)
            if (cameraFps < fps * RATE_SHARE) return SearchAttempt(recipe.id, mime, bridged, cameraFps)
            val name = "busca_${System.nanoTime()}"
            engine.startRecording(CameraEngine.ClipRequest(name, TEST_ALBUM, private = true, withAudio = false, audioKbps = 256, gopSeconds = 1.0, flat = false), 0)
            delay(TEST_MS)
            cameraFps = engine.sensorFps
            val clip = engine.stopRecording() ?: return SearchAttempt(recipe.id, mime, bridged, cameraFps, problem = "não gravou")
            val uri = clip.uri ?: return SearchAttempt(recipe.id, mime, bridged, cameraFps, clip.averageFps, problem = clip.problem ?: "não gravou")
            val image = ClipIntegrity.check(context, uri, clip.references)
            erase(uri)
            return SearchAttempt(recipe.id, mime, bridged, cameraFps, clip.averageFps, image, if (clip.averageFps < fps * RATE_SHARE) "o arquivo não acompanhou" else null)
        } catch (t: CancellationException) {
            // Desistiram no meio do teste: a gravação fecha antes de a câmera voltar para quem chamou.
            withContext(NonCancellable) { runCatching { engine.stopRecording()?.uri?.let(::erase) } }
            throw t
        } catch (t: Throwable) {
            runCatching { engine.stopRecording()?.uri?.let(::erase) }
            return SearchAttempt(recipe.id, mime, bridged, cameraFps, problem = t.message ?: "falhou")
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
