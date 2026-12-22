package com.fgcine.app.diagnostics

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.graphics.get
import com.fgcine.core.audio.AudioCapture
import com.fgcine.core.audio.MicKind
import com.fgcine.core.audio.MicRouter
import com.fgcine.core.camera.CameraUnavailable
import com.fgcine.core.camera.StillFlash
import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.RateState
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.color.BuiltInLooks
import com.fgcine.core.color.Lut
import com.fgcine.core.help.HelpCatalog
import com.fgcine.core.help.HelpIds
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.storage.PrivateStore
import com.fgcine.core.thermal.VitalsReader
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.Aligner
import com.fgcine.feature.teleprompter.engine.ScriptParser
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import com.fgcine.feature.video.CameraEngine
import com.fgcine.feature.video.CameraFraming
import com.fgcine.feature.video.CameraJob
import com.fgcine.feature.video.ClipIntegrity
import com.fgcine.feature.video.ClipResult
import com.fgcine.feature.video.FormatMemory
import com.fgcine.feature.video.FormatSearch
import com.fgcine.feature.video.PhotoDeveloper
import com.fgcine.feature.video.PhotoFinish
import com.fgcine.feature.video.PortraitTrial
import com.fgcine.feature.video.RawPhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

enum class CheckStatus(val label: String) { OK("certo"), AVISO("atenção"), FALHA("falhou"), INFO("informação") }

/** @param heat o nível de calor do Android (0 a 6) na hora do teste. */
data class CheckItem(val area: String, val name: String, val status: CheckStatus, val detail: String, val heat: Int = 0)

class DiagnosticReport(val items: List<CheckItem>, val durationMs: Long, val raw: JsonObject, val savedAs: String?, val savedUri: Uri?) {
    val failures: Int get() = items.count { it.status == CheckStatus.FALHA }
    val warnings: Int get() = items.count { it.status == CheckStatus.AVISO }
}

/**
 * O autodiagnóstico: grava de verdade em cada formato que o aparelho oferece e confere o arquivo (imagem igual à da
 * câmera, taxa, saltos, som, tamanho e cor), procura os formatos que a câmera não anuncia, fotografa em cada modo e
 * testa os microfones ligados. O relatório diz em português o que está errado, para ninguém precisar descrever o
 * defeito.
 */
class DiagnosticRunner(private val app: Application, private val crashLog: CrashLog) {
    private val items = ArrayList<CheckItem>()
    private val clipRows = ArrayList<JsonObject>()
    private val searches = ArrayList<JsonObject>()
    private val vitals = VitalsReader(app)
    private val memory = FormatMemory(app)
    private var clipNumber = 0

    /** A câmera do sistema caiu e não voltou: o que ainda precisa dela não é testado nem conta como falha. */
    private var cameraGone = false
    private var coolingLeftMs = COOLING_MS

    private fun add(area: String, name: String, status: CheckStatus, detail: String) {
        items += CheckItem(area, name, status, detail, vitals.read().thermalStatus)
    }

    /**
     * Um teste que usa a câmera. A câmera do sistema é um programa à parte: se ela cair, tudo o que vem logo depois falharia
     * sem ter defeito nenhum. A queda é anotada uma vez, com o nome do teste, e os próximos só começam quando ela voltar.
     */
    private suspend fun withCamera(engine: CameraEngine, id: String, area: String, name: String, test: suspend () -> Unit) {
        if (cameraGone) return add(area, name, CheckStatus.INFO, "Não testado: a câmera do sistema tinha parado.")
        test()
        if (engine.controller.serviceAlive(id)) return
        val since = System.currentTimeMillis()
        val back = try {
            engine.close()
            engine.controller.awaitService(id)
            true
        } catch (t: CameraUnavailable) {
            false
        }
        val waited = (System.currentTimeMillis() - since) / 1000
        cameraGone = !back
        add(
            "Câmeras", "Queda da câmera do sistema", CheckStatus.FALHA,
            "Ela parou durante o teste \"$name\" e " + if (back) "voltou em $waited s." else "não voltou em $waited s. Reinicie o celular antes de testar de novo.",
        )
    }

    /**
     * Quente, a câmera entrega menos quadros por conta própria, e o teste mediria o calor em vez do app. Espera um pouco com
     * ela fechada; a espera tem um limite para o diagnóstico inteiro.
     */
    private suspend fun coolDown(engine: CameraEngine, show: () -> Unit) {
        if (coolingLeftMs <= 0 || vitals.read().thermalStatus < WARM_STATUS) return
        engine.close()
        show()
        while (coolingLeftMs > 0 && vitals.read().thermalStatus >= WARM_STATUS) {
            delay(COOLING_STEP_MS)
            coolingLeftMs -= COOLING_STEP_MS
        }
    }

    suspend fun run(progress: (String, Float) -> Unit): DiagnosticReport {
        val started = System.currentTimeMillis()
        val store = DeviceProfileStore(app)
        val profile = runCatching { store.load() }.getOrDefault(DeviceProfile())
        val overrides = runCatching { store.overrides() }.getOrDefault(DeviceOverrides())

        progress("Ambiente", 0.02f)
        environment(profile)
        val cameras = listOfNotNull(profile.mainBack, profile.mainFront).distinctBy { it.id }
        val others = profile.cameras.filter { it.usable && it.listed && cameras.none { main -> main.id == it.id } }
        val wanted = cameras.flatMap { camera -> untested(profile, camera, overrides) }
        val plan = cameras.flatMap { camera -> recordings(profile, camera, overrides) }
        val total = (others.size + plan.size + wanted.size * SEARCH_WEIGHT + PHOTO_STEPS + 5).toFloat()
        var done = 0
        fun advance(title: String, weight: Int = 1) {
            done += weight
            progress(title, (done / total).coerceAtMost(0.99f))
        }

        val engine = CameraEngine(app)
        val developer = PhotoDeveloper(app)
        // Lidas antes de tudo: se a câmera do sistema cair, não haveria mais de onde ler.
        val vendorKeys = cameras.associate { it.id to runCatching { engine.controller.vendorCapabilities(it.id) }.getOrDefault(emptyMap()) }
        // A alta velocidade é o que mais exige da câmera e fica por último: uma queda ali não leva junto o resto.
        val (common, fast) = plan.partition { it.job is CameraJob.Video && it.job.route.kind != RouteKind.ALTA_VELOCIDADE }
        suspend fun recordAll(list: List<Planned>) {
            for (planned in list) {
                advance(planned.label)
                coolDown(engine) { progress("Esperando o celular esfriar", (done / total).coerceAtMost(0.99f)) }
                if (!coolEnough()) {
                    add("Gravação", planned.label, CheckStatus.INFO, "Não testado: o aparelho chegou ao nível de calor ${vitals.read().thermalStatus} de 6.")
                    continue
                }
                withCamera(engine, planned.camera.id, "Gravação", planned.label) { record(engine, profile, overrides, planned) }
            }
        }
        try {
            for (camera in others) {
                advance("Câmera ${camera.id}")
                if (coolEnough()) withCamera(engine, camera.id, "Câmeras", "Câmera ${camera.id}") { previewCheck(engine, profile, overrides, camera) }
            }
            photoChecks(engine, developer, profile, ::advance)
            recordAll(common)
            for ((camera, width, height, fps) in wanted) {
                val label = "${FormatRules.label(width, height)} a $fps na ${place(camera)}"
                advance("Procurando $label", SEARCH_WEIGHT)
                if (coolEnough()) withCamera(engine, camera.id, "Além do anunciado", label) { search(engine, profile, camera, width, height, fps, label) }
            }
            recordAll(fast)
            // Sair da alta velocidade já travou a câmera do Pura 80 Pro: o vídeo comum tem de gravar logo depois dela.
            fast.lastOrNull { it.job is CameraJob.Slow }?.let { last ->
                videoJob(profile, last.camera, overrides, 1920, 1080, 30, Mime.HEVC)?.let { recordAll(listOf(Planned("Vídeo logo depois da câmera lenta", last.camera, it))) }
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { engine.stopRecording() }
                runCatching { engine.close() }
            }
            engine.release()
            developer.release()
            // Tudo o que foi gravado aqui é do próprio diagnóstico: sai no fim, com sucesso ou não.
            runCatching { PrivateStore(app).roots.forEach { File(it, PROJECT).deleteRecursively() } }
        }
        advance("Microfones")
        microphones()
        advance("Looks de cor")
        looksCheck()
        advance("Teleprompter")
        teleprompterCheck()
        advance("Armazenamento e ajuda")
        storageAndHelp()

        val duration = System.currentTimeMillis() - started
        val raw = buildJsonObject {
            put("app", appVersion())
            put("aparelho", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("android", Build.VERSION.RELEASE)
            put("sistema", Build.FINGERPRINT)
            put("duracao_ms", duration)
            put("falhas", items.count { it.status == CheckStatus.FALHA })
            put("avisos", items.count { it.status == CheckStatus.AVISO })
            put("itens", buildJsonArray {
                items.forEach { item ->
                    add(buildJsonObject {
                        put("area", item.area)
                        put("nome", item.name)
                        put("resultado", item.status.label)
                        put("detalhe", item.detail)
                        put("calor", item.heat)
                    })
                }
            })
            put("clipes", buildJsonArray { clipRows.forEach { add(it) } })
            put("buscas", buildJsonArray { searches.forEach { add(it) } })
            put("chaves_do_fabricante", buildJsonObject {
                vendorKeys.forEach { (id, keys) -> put(id, buildJsonObject { keys.forEach { (name, value) -> put(name, value.joinToString(",")) } }) }
            })
            put("falhas_do_app", buildJsonArray {
                crashLog.read().forEach { (name, text) ->
                    add(buildJsonObject {
                        put("arquivo", name)
                        put("texto", text.take(MAX_CRASH_TEXT))
                    })
                }
            })
        }
        val saved = save(raw)
        if (saved != null) crashLog.clear()
        progress("Concluído", 1f)
        return DiagnosticReport(items.toList(), duration, raw, saved?.first, saved?.second)
    }

    private fun coolEnough(): Boolean = vitals.read().thermalStatus < HOT_LIMIT

    private fun place(camera: CameraFacts) = if (camera.isFront) "frontal" else "traseira"

    private fun environment(profile: DeviceProfile) {
        val v = vitals.read()
        add("Ambiente", "Versão do app", CheckStatus.INFO, appVersion())
        add("Ambiente", "Aparelho", CheckStatus.INFO, "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        add("Ambiente", "Calor e bateria", CheckStatus.INFO, "Nível de calor ${v.thermalStatus} de 6, bateria ${v.batteryPercent ?: "?"}%, ${v.batteryTempC ?: "?"} °C.")
        val camera = granted(Manifest.permission.CAMERA)
        val mic = granted(Manifest.permission.RECORD_AUDIO)
        add("Ambiente", "Permissão da câmera", if (camera) CheckStatus.OK else CheckStatus.FALHA, if (camera) "Concedida." else "Negada: o app não consegue filmar.")
        add("Ambiente", "Permissão do microfone", if (mic) CheckStatus.OK else CheckStatus.AVISO, if (mic) "Concedida." else "Negada: os vídeos saem sem som.")
        val free = ClipStore(app).freeBytes()
        add("Ambiente", "Espaço livre", if (free > MIN_FREE) CheckStatus.OK else CheckStatus.AVISO, "%.1f GB".format(Locale.ROOT, free / 1e9))
        add("Ambiente", "Câmeras conhecidas", if (profile.cameras.isNotEmpty()) CheckStatus.OK else CheckStatus.FALHA, "${profile.cameras.size}. Sonda feita: ${if (profile.durationMs > 0) "sim" else "não"}.")
        val crashes = crashLog.read()
        if (crashes.isEmpty()) {
            add("Estabilidade", "Fechamentos inesperados", CheckStatus.OK, "Nenhum desde o último diagnóstico.")
        } else {
            crashes.forEach { (name, text) -> add("Estabilidade", "O app fechou sozinho ($name)", CheckStatus.FALHA, text.lineSequence().take(3).joinToString(" | ")) }
        }
    }

    // ---------- vídeo ----------

    /**
     * @param lapse grava em time-lapse, 5 vezes mais rápido.
     * @param pauses pausa no meio e continua.
     */
    private class Planned(val label: String, val camera: CameraFacts, val job: CameraJob, val lapse: Boolean = false, val pauses: Boolean = false)

    private data class Wanted(val camera: CameraFacts, val width: Int, val height: Int, val fps: Int)

    /** O mesmo pedido que o app faria, inclusive o que segura a taxa com o calor: testar outro não diria nada sobre ele. */
    private fun videoJob(profile: DeviceProfile, camera: CameraFacts, overrides: DeviceOverrides, width: Int, height: Int, fps: Int, mime: String, needsGpu: Boolean = false): CameraJob.Video? {
        val route = FormatRules.route(camera, width, height, fps, memory.of(camera.id, overrides), needsGpu) ?: return null
        val codec = route.onlyMime ?: mime
        val settings = VideoSettings(width = width, height = height, fps = fps, mime = codec)
        val recipe = memory.recipe(route, width, height, fps, overrides)
        return CameraJob.Video(width, height, fps, codec, VideoOptions.bitrateBps(settings, VideoOptions.maxBitrateBps(profile, codec)), route, recipe, stabilization = true, aspect = width.toFloat() / height)
    }

    /** O que o app oferece numa câmera: cada tamanho nas taxas que mudam o caminho da imagem, câmera lenta, time-lapse e pausa. */
    private fun recordings(profile: DeviceProfile, camera: CameraFacts, overrides: DeviceOverrides): List<Planned> = buildList {
        val known = memory.of(camera.id, overrides)
        val where = place(camera)
        for (size in FormatRules.sizes(profile, camera, known)) {
            val ready = FormatRules.rates(profile, camera, size.width, size.height, known).filter { it.state == RateState.PRONTA }.map { it.fps }
            val rates = ready.filter { it == 30 || it == 60 || it == 24 && size.width == 3840 }.ifEmpty { ready.take(1) }
            for (fps in rates) videoJob(profile, camera, overrides, size.width, size.height, fps, Mime.HEVC)?.let { add(Planned("${size.label} a $fps na $where", camera, it)) }
        }
        if (!camera.isFront && VideoOptions.codecs(profile).any { it.mime == Mime.AVC }) {
            videoJob(profile, camera, overrides, 1920, 1080, 30, Mime.AVC)?.let { add(Planned("1080p a 30 em H.264", camera, it)) }
        }
        for (slow in FormatRules.slowMotion(camera)) {
            val bitrate = (slow.width.toLong() * slow.height * slow.fps / 4).coerceAtMost(VideoOptions.maxBitrateBps(profile, Mime.HEVC).toLong()).toInt()
            add(Planned("Câmera lenta ${slow.label} na $where", camera, CameraJob.Slow(slow.width, slow.height, slow.fps, Mime.HEVC, bitrate)))
        }
        if (!camera.isFront) {
            videoJob(profile, camera, overrides, 1920, 1080, 30, Mime.HEVC)?.let {
                add(Planned("Time-lapse", camera, it, lapse = true))
                add(Planned("Pausar e continuar", camera, it, pauses = true))
            }
        }
    }

    /** Os formatos que a câmera não anuncia e que ainda não foram procurados aqui. */
    private fun untested(profile: DeviceProfile, camera: CameraFacts, overrides: DeviceOverrides): List<Wanted> {
        val known = memory.of(camera.id, overrides)
        return FormatRules.sizes(profile, camera, known).flatMap { size ->
            FormatRules.rates(profile, camera, size.width, size.height, known).filter { it.state == RateState.TESTAR }.map { Wanted(camera, size.width, size.height, it.fps) }
        }
    }

    private suspend fun search(engine: CameraEngine, profile: DeviceProfile, camera: CameraFacts, width: Int, height: Int, fps: Int, label: String) {
        try {
            val bitrate = VideoOptions.bitrateBps(VideoSettings(width = width, height = height, fps = fps), VideoOptions.maxBitrateBps(profile, Mime.HEVC))
            val mimes = listOf(Mime.HEVC, Mime.AVC).filter { mime -> VideoOptions.codecs(profile).any { it.mime == mime } }
            val found = FormatSearch(app, engine).run(camera.id, width, height, fps, mimes, bitrate, onStep = { _, _ -> }, keepGoing = { true })
            val route = found.route
            if (route != null) memory.prove(camera.id, width, height, fps, route) else memory.refuse(camera.id, width, height, fps)
            val best = found.attempts.maxOfOrNull { it.cameraFps } ?: 0.0
            add("Além do anunciado", label, if (route != null) CheckStatus.OK else CheckStatus.INFO, if (route != null) "Liberado no app. A imagem do teste conferiu." else "A câmera não entregou em ${found.attempts.size} pedidos. O melhor chegou a %.0f quadros por segundo.".format(Locale.ROOT, best))
            searches += buildJsonObject {
                put("formato", label)
                put("liberado", route?.recipe ?: "não")
                put("tentativas", buildJsonArray { found.attempts.forEach { add(JsonPrimitive(it.describe())) } })
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Além do anunciado", label, CheckStatus.INFO, "A busca parou: ${t.message}")
        }
    }

    private suspend fun previewCheck(engine: CameraEngine, profile: DeviceProfile, overrides: DeviceOverrides, camera: CameraFacts) {
        val name = "Câmera ${camera.id} (${place(camera)})"
        try {
            val job = videoJob(profile, camera, overrides, 1920, 1080, 30, Mime.HEVC) ?: return add("Câmeras", name, CheckStatus.INFO, "Não anuncia 1080p a 30.")
            engine.open(camera.id, job, CameraFraming())
            delay(PREVIEW_MS)
            val fps = engine.inputFps
            val status = if (fps <= 0.0) CheckStatus.FALHA else if (fps < 30 * FPS_OK) CheckStatus.AVISO else CheckStatus.OK
            add("Câmeras", name, status, "%.1f quadros por segundo no visor, de 30 pedidos%s.".format(Locale.ROOT, fps, if (status == CheckStatus.AVISO) heatNote() else ""))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Câmeras", name, CheckStatus.FALHA, "Não abriu: ${t.message}")
        }
    }

    /** Com o celular quente, a câmera reduz a taxa sozinha: o texto diz isso em vez de culpar o formato. */
    private fun heatNote(): String = vitals.read().thermalStatus.let { if (it >= WARM_STATUS) ", com o celular quente (nível $it de 6)" else "" }

    /** Grava e confere. Um formato de 60 quadros que pela GPU sai pela metade passa a outro caminho, testado em seguida. */
    private suspend fun record(engine: CameraEngine, profile: DeviceProfile, overrides: DeviceOverrides, planned: Planned) {
        val share = recordCheck(engine, planned)
        val job = planned.job as? CameraJob.Video ?: return
        if (!comesByHalf(job, share)) return
        memory.halve(planned.camera.id, job.width, job.height, job.fps)
        for (look in listOf(false, true)) {
            val other = videoJob(profile, planned.camera, overrides, job.width, job.height, job.fps, job.mime, needsGpu = look) ?: continue
            if (look && other.route.kind == RouteKind.DIRETO) continue
            recordCheck(engine, Planned(planned.label + if (look) ", com look" else ", caminho direto", planned.camera, other))
        }
    }

    private fun comesByHalf(job: CameraJob, share: Double): Boolean =
        job is CameraJob.Video && job.fps >= 60 && job.route.kind == RouteKind.GPU && !job.route.bridged && share > 0.0 && share < HALF_SHARE

    /** @return a taxa medida sobre a pedida; zero se não gravou. */
    private suspend fun recordCheck(engine: CameraEngine, planned: Planned): Double {
        val area = "Gravação"
        var peak = 0f
        val withAudio = granted(Manifest.permission.RECORD_AUDIO) && planned.job is CameraJob.Video && !planned.lapse
        val clip: ClipResult? = try {
            engine.open(planned.camera.id, planned.job, CameraFraming())
            delay(WARMUP_MS)
            clipNumber++
            engine.startRecording(CameraEngine.ClipRequest("teste_$clipNumber", PROJECT, private = true, withAudio = withAudio, audioKbps = 256, gopSeconds = 1.0, flat = false, lapseSpeed = if (planned.lapse) 5 else 0), 0)
            suspend fun roll(ms: Long) {
                val until = System.currentTimeMillis() + ms
                while (System.currentTimeMillis() < until) {
                    delay(100)
                    peak = maxOf(peak, engine.audioHub.peakLeft, engine.audioHub.peakRight)
                }
            }
            if (planned.pauses) {
                roll(RECORD_MS / 2)
                engine.pauseRecording()
                delay(PAUSE_MS)
                engine.resumeRecording()
                roll(RECORD_MS / 2)
            } else {
                roll(RECORD_MS)
            }
            engine.stopRecording()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            runCatching { engine.stopRecording() }
            add(area, planned.label, CheckStatus.FALHA, "Não gravou: ${t.message}")
            return 0.0
        }
        val uri = clip?.uri
        if (clip == null || !clip.saved || uri == null) {
            add(area, planned.label, CheckStatus.FALHA, "Não salvou. ${clip?.problem.orEmpty()}".trim())
            return 0.0
        }

        val problems = ArrayList<String>()
        val notes = ArrayList<String>()
        var worst = CheckStatus.OK
        fun flag(status: CheckStatus, text: String) {
            if (status == CheckStatus.FALHA || (status == CheckStatus.AVISO && worst == CheckStatus.OK)) worst = status
            problems += text
        }
        val plan = clip.plan
        val ratio = clip.averageFps / plan.fps
        val integrity = if (planned.lapse) null else runCatching { ClipIntegrity.check(app, uri, clip.references) }.getOrNull()
        if (!planned.lapse) {
            if (integrity?.verdict != ImageVerdict.CONFERE) saveEvidence(uri, planned.label)?.let { notes += "quadro salvo em $it" }
            when (integrity?.verdict) {
                ImageVerdict.CONFERE -> notes += "imagem confere"
                ImageVerdict.INCONCLUSIVA, null -> flag(CheckStatus.AVISO, "a imagem não pôde ser conferida")
                ImageVerdict.CORROMPIDA, ImageVerdict.SEM_QUADRO -> {
                    flag(CheckStatus.FALHA, "a imagem saiu estragada: o arquivo não mostra o que a câmera viu")
                    if (plan.beyondAnnounced) memory.refuse(plan.cameraId, plan.width, plan.height, plan.fps)
                }
            }
        }
        val tracks = tracks(uri)
        val video = tracks[plan.mime]
        if (video == null) {
            flag(CheckStatus.FALHA, "sem trilha de vídeo")
        } else {
            val w = video.getIntegerOrNull(MediaFormat.KEY_WIDTH)
            val h = video.getIntegerOrNull(MediaFormat.KEY_HEIGHT)
            if (w != plan.width || h != plan.height) flag(CheckStatus.FALHA, "tamanho ${w}x$h em vez de ${plan.width}x${plan.height}")
            val standard = video.getIntegerOrNull(MediaFormat.KEY_COLOR_STANDARD)
            if (standard != null && standard != MediaFormat.COLOR_STANDARD_BT709) flag(CheckStatus.AVISO, "marcação de cor $standard em vez de BT.709")
        }
        if (withAudio) {
            if (MediaFormat.MIMETYPE_AUDIO_AAC !in tracks) flag(CheckStatus.FALHA, "sem trilha de som") else if (peak < SILENT_PEAK) flag(CheckStatus.AVISO, "som em silêncio total")
        }
        clip.syncProblem?.let { flag(CheckStatus.AVISO, it) }
        if (!planned.lapse) {
            val rate = "%.1f quadros por segundo".format(Locale.ROOT, clip.averageFps)
            when {
                ratio >= FPS_OK -> notes += rate
                comesByHalf(planned.job, ratio) -> flag(CheckStatus.AVISO, "$rate em vez de ${plan.fps} pela GPU: o app passa a usar outro caminho neste formato")
                ratio < 0.8 && heatNote().isEmpty() -> flag(CheckStatus.FALHA, "$rate em vez de ${plan.fps}")
                ratio < HOT_SHARE -> flag(CheckStatus.FALHA, "$rate em vez de ${plan.fps}${heatNote()}")
                else -> flag(CheckStatus.AVISO, "$rate em vez de ${plan.fps}${heatNote()}")
            }
            if (clip.gaps > 0) flag(CheckStatus.AVISO, "${clip.gaps} saltos de quadro")
        }
        if (clip.lostFrames > 0) flag(CheckStatus.FALHA, "só ${clip.fileFrames} de ${clip.frames} quadros entraram no arquivo")
        val expected = RECORD_MS / 1000.0 * if (planned.lapse) 0.2 else plan.playbackFactor
        if (abs(clip.durationSeconds - expected) > maxOf(1.2, expected * 0.2)) flag(CheckStatus.AVISO, "%.1f s de vídeo em vez de %.1f".format(Locale.ROOT, clip.durationSeconds, expected))
        clip.problem?.let { flag(CheckStatus.FALHA, it) }

        val detail = (problems + notes).joinToString("; ").replaceFirstChar { it.uppercase() } + "."
        add(area, planned.label, worst, detail)
        clipRows += buildJsonObject {
            put("nome", planned.label)
            put("camera", planned.camera.id)
            put("largura", plan.width)
            put("altura", plan.height)
            put("fps_pedido", plan.fps)
            put("fps_real", clip.averageFps)
            put("quadros", clip.frames)
            put("quadros_no_arquivo", clip.fileFrames)
            put("saltos", clip.gaps)
            put("duracao_s", clip.durationSeconds)
            put("caminho", plan.route.name.lowercase(Locale.ROOT))
            put("pedido", plan.recipe)
            put("imagem", integrity?.verdict?.label ?: "não conferida")
            put("correlacoes", buildJsonArray { integrity?.checks?.forEach { add(JsonPrimitive(it.correlation)) } })
            put("pico_de_som", peak.toDouble())
            put("resultado", worst.label)
            vitals.read().let { now ->
                put("calor", now.thermalStatus)
                now.batteryTempC?.let { put("bateria_c", it) }
            }
        }
        uri.path?.let { path -> File(path).delete() }
        return ratio
    }

    // ---------- foto ----------

    private suspend fun photoChecks(engine: CameraEngine, developer: PhotoDeveloper, profile: DeviceProfile, advance: (String, Int) -> Unit) {
        val back = profile.mainBack ?: profile.mainFront ?: return
        val front = profile.mainFront?.takeIf { it.id != back.id }
        fun photo(highRes: Boolean = false, natural: Boolean = false, portrait: Boolean = false) = CameraJob.Photo(highRes, natural, portrait, 4f / 3f)
        suspend fun check(name: String, camera: CameraFacts, job: CameraJob, softness: Float? = null) =
            withCamera(engine, camera.id, "Foto", name) { photoCheck(engine, developer, name, camera, job, softness) }
        advance("Fotos", 1)
        check("Foto na traseira", back, photo())
        if (front != null) check("Foto na frontal", front, photo())
        advance("Alta resolução", 1)
        check("Alta resolução", back, photo(highRes = true))
        advance("Retrato", 1)
        check("Retrato", back, photo(portrait = true), softness = 0.6f)
        if (coolEnough()) withCamera(engine, back.id, "Foto", "Retrato ao vivo") { livePortraitCheck(engine, back) }
        advance("Foto noturna", 1)
        check("Foto noturna", back, CameraJob.Stacked(4f / 3f))
        advance("Foto natural", 1)
        if (coolEnough()) withCamera(engine, back.id, "Foto", "Foto natural") { naturalPhotoCheck(engine, back) }
    }

    /** O contorno do retrato no visor se renova rápido o bastante para acompanhar alguém que se mexe? */
    private suspend fun livePortraitCheck(engine: CameraEngine, camera: CameraFacts) {
        try {
            engine.open(camera.id, CameraJob.Photo(highRes = false, natural = false, portrait = true, aspect = 4f / 3f), CameraFraming())
            val found = PortraitTrial(app).run(engine)
            val text = "Contorno refeito %.1f vezes por segundo, %d ms cada, no tamanho %s.%s".format(
                Locale.ROOT, found.cutsPerSecond, found.cutMs, if (found.fine) "fino" else "rápido",
                if (found.stalls.isEmpty()) "" else " O visor travou: ${found.stalls.takeLast(5).joinToString("; ")}.",
            )
            add("Foto", "Retrato ao vivo", if (found.cutsPerSecond >= SMOOTH_PORTRAIT) CheckStatus.OK else CheckStatus.AVISO, text)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Foto", "Retrato ao vivo", CheckStatus.FALHA, "Falhou: ${t.message}")
        }
    }

    /** Tira a foto de verdade, passa pelo acabamento e confere se o arquivo tem imagem, na proporção certa. */
    private suspend fun photoCheck(engine: CameraEngine, developer: PhotoDeveloper, name: String, camera: CameraFacts, job: CameraJob, softness: Float? = null) {
        if (!coolEnough()) return
        try {
            engine.open(camera.id, job, CameraFraming())
            delay(PREVIEW_MS)
            val began = System.currentTimeMillis()
            val raw = if (job is CameraJob.Stacked) engine.shootNight(0, steady = false) { _, _ -> } else engine.shoot(0, StillFlash.OFF) { }
            if (raw == null) return add("Foto", name, CheckStatus.FALHA, "A câmera não entregou a foto.")
            val shotMs = System.currentTimeMillis() - began
            val done = developer.develop(raw, PhotoFinish("teste_foto_$began", PROJECT, private = true, softness = softness))
            val path = done.uri?.path ?: return add("Foto", name, CheckStatus.FALHA, done.note ?: "A foto não foi salva.")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val small = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(bounds.outWidth, 1) / 250)) })
            File(path).delete()
            if (small == null || bounds.outWidth <= 0) return add("Foto", name, CheckStatus.FALHA, "O arquivo salvo não abre como imagem.")
            // Uma foto toda preta, toda cinza ou de chuvisco uniforme quase não varia.
            var sum = 0.0
            var squares = 0.0
            val n = small.width * small.height
            for (y in 0 until small.height) for (x in 0 until small.width) {
                val c = small[x, y]
                val l = 0.299 * (c shr 16 and 0xFF) + 0.587 * (c shr 8 and 0xFF) + 0.114 * (c and 0xFF)
                sum += l
                squares += l * l
            }
            small.recycle()
            val mean = sum / n
            val spread = sqrt((squares / n - mean * mean).coerceAtLeast(0.0))
            val ratio = maxOf(bounds.outWidth, bounds.outHeight).toDouble() / minOf(bounds.outWidth, bounds.outHeight)
            val status = if (spread < 2.0) CheckStatus.FALHA else if (abs(ratio - 4.0 / 3.0) > 0.05) CheckStatus.AVISO else CheckStatus.OK
            val text = "%d × %d em %.1f s%s.".format(Locale.ROOT, bounds.outWidth, bounds.outHeight, shotMs / 1000.0, if (spread < 2.0) ", mas a imagem não tem conteúdo" else "")
            add("Foto", name, status, listOfNotNull(text, engine.nightNote.takeIf { job is CameraJob.Stacked }, done.note).joinToString(" "))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Foto", name, CheckStatus.FALHA, "Falhou: ${t.message}")
        }
    }

    /**
     * A foto natural muda alguma coisa neste aparelho? Duas fotos da mesma cena, normal e natural, e a nitidez
     * artificial de cada uma (energia das bordas finas no centro). Muitos aparelhos ignoram o pedido.
     */
    private suspend fun naturalPhotoCheck(engine: CameraEngine, camera: CameraFacts) {
        try {
            suspend fun energy(natural: Boolean): Double? {
                engine.open(camera.id, CameraJob.Photo(highRes = false, natural = natural, portrait = false, aspect = 4f / 3f), CameraFraming())
                delay(PREVIEW_MS)
                val raw: RawPhoto = engine.shoot(0, StillFlash.OFF) { } ?: return null
                val bytes = raw.jpeg ?: return null
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return null
                return edgeEnergy(bitmap).also { bitmap.recycle() }
            }
            val normal = energy(natural = false)
            val natural = energy(natural = true)
            if (normal == null || natural == null) return add("Foto", "Foto natural", CheckStatus.AVISO, "Não deu para tirar as duas fotos e comparar.")
            val share = if (normal > 0) natural / normal * 100 else 100.0
            add("Foto", "Foto natural", CheckStatus.INFO, if (share < NATURAL_RESPECTED_PERCENT) "Este aparelho respeita o pedido: ela sai com %.0f%% da nitidez artificial da foto comum.".format(Locale.ROOT, share) else "Este aparelho ignora o pedido: ela sai praticamente igual à foto comum.")
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Foto", "Foto natural", CheckStatus.AVISO, "Falhou: ${t.message}")
        }
    }

    /** Média do módulo do laplaciano do brilho no centro da imagem: sobe com nitidez artificial e com ruído. */
    private fun edgeEnergy(bitmap: android.graphics.Bitmap): Double {
        val x0 = bitmap.width / 4
        val y0 = bitmap.height / 4
        val w = bitmap.width / 2
        val h = bitmap.height / 2
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, x0, y0, w, h)
        fun luma(i: Int): Double {
            val c = pixels[i]
            return 0.299 * (c shr 16 and 0xFF) + 0.587 * (c shr 8 and 0xFF) + 0.114 * (c and 0xFF)
        }
        var sum = 0.0
        var count = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            sum += abs(4 * luma(i) - luma(i - 1) - luma(i + 1) - luma(i - w) - luma(i + w))
            count++
        }
        return if (count > 0) sum / count else 0.0
    }

    /** Um quadro do clipe em JPEG, para ver com os próprios olhos o que saiu no arquivo. */
    private fun saveEvidence(uri: Uri, label: String): String? = runCatching {
        val retriever = android.media.MediaMetadataRetriever()
        val frame = try {
            retriever.setDataSource(app, uri)
            retriever.getScaledFrameAtTime(EVIDENCE_AT_US, android.media.MediaMetadataRetriever.OPTION_CLOSEST, 960, 540)
        } finally {
            runCatching { retriever.release() }
        } ?: return@runCatching null
        val safe = label.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
        val name = "evidencia_${safe}_$stamp.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
            put(MediaStore.Files.FileColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/FGCine/$PROJECT")
        }
        val target = checkNotNull(app.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
        checkNotNull(app.contentResolver.openOutputStream(target)).use { frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        frame.recycle()
        "Documents/FGCine/$PROJECT/$name"
    }.getOrNull()

    private fun tracks(uri: Uri): Map<String, MediaFormat> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(app, uri, null)
            (0 until extractor.trackCount).associate { i ->
                val format = extractor.getTrackFormat(i)
                (format.getString(MediaFormat.KEY_MIME) ?: "?") to format
            }
        } catch (t: Throwable) {
            emptyMap()
        } finally {
            extractor.release()
        }
    }

    private fun MediaFormat.getIntegerOrNull(key: String): Int? = if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

    private suspend fun microphones() {
        val router = MicRouter(app)
        val inputs = runCatching { router.inputs() }.getOrDefault(emptyList())
        add("Microfones", "Entradas encontradas", CheckStatus.INFO, inputs.joinToString { "${it.kind.label} ${it.name}".trim() }.ifEmpty { "nenhuma" })
        if (!granted(Manifest.permission.RECORD_AUDIO)) return
        for (input in inputs.filter { it.kind == MicKind.INTERNAL || it.kind == MicKind.USB || it.kind == MicKind.WIRED }.distinctBy { it.kind }) {
            var blocks = 0
            var peak = 0f
            val capture = AudioCapture(sensorClockIsBootTime = true)
            try {
                capture.start(router.routeFor(input)) { _, count, _ ->
                    if (count > 0) blocks++
                }
                val until = System.currentTimeMillis() + MIC_MS
                while (System.currentTimeMillis() < until) {
                    delay(100)
                    peak = maxOf(peak, capture.peakLeft, capture.peakRight)
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                add("Microfones", input.kind.label.replaceFirstChar { it.uppercase() }, CheckStatus.FALHA, "não abriu: ${t.message}")
                continue
            } finally {
                capture.stop()
            }
            val status = when {
                blocks == 0 -> CheckStatus.FALHA
                peak < SILENT_PEAK -> CheckStatus.AVISO
                else -> CheckStatus.OK
            }
            add("Microfones", "${input.kind.label.replaceFirstChar { it.uppercase() }} ${input.name}".trim(), status, "$blocks blocos de som, pico ${"%.4f".format(Locale.ROOT, peak)}")
        }
    }


    /** Cada look embutido vira uma tabela de cor válida: sem valores fora da faixa e sem buracos. */
    private fun looksCheck() {
        val broken = ArrayList<String>()
        for (look in BuiltInLooks.all) {
            val lut = runCatching { look.recipe?.let { Lut.fromRecipe(it, 17) } }.getOrNull()
            if (lut == null || lut.data.any { it.isNaN() || it < -0.001f || it > 1.001f } || lut.toRgba().size != 17 * 17 * 17 * 4) broken += look.name
        }
        add(
            "Looks",
            "${BuiltInLooks.all.size} looks embutidos",
            if (broken.isEmpty()) CheckStatus.OK else CheckStatus.FALHA,
            if (broken.isEmpty()) "todos geram uma tabela de cor válida" else "com defeito: ${broken.joinToString()}",
        )
    }

    /**
     * O teleprompter: o modelo de voz em português abre, o reconhecedor aceita som e o alinhamento segue
     * uma leitura perfeita até o fim sem pular nem voltar.
     */
    private suspend fun teleprompterCheck() {
        val speech = VoskSpeech(app)
        val started = System.currentTimeMillis()
        val error = speech.prepare()
        if (error != null) {
            add("Teleprompter", "Modelo de voz", CheckStatus.FALHA, error)
        } else {
            val loadMs = System.currentTimeMillis() - started
            val accepted = runCatching {
                speech.start(listOf("teste", "de", "voz"))
                val silence = ShortArray(1_600)
                repeat(10) { speech.accept(silence, silence.size) }
                delay(300)
                speech.stop()
            }
            add(
                "Teleprompter",
                "Modelo de voz",
                if (accepted.isSuccess) CheckStatus.OK else CheckStatus.FALHA,
                if (accepted.isSuccess) "abriu em ${loadMs} ms e aceitou som" else "abriu, mas o reconhecedor falhou: ${accepted.exceptionOrNull()?.message}",
            )
        }
        speech.release()

        val script = ScriptParser.parse(SAMPLE_SCRIPT)
        val aligner = Aligner(script)
        var wrong = 0
        val sentences = script.words.groupBy { it.sentence }.values
        for (sentence in sentences) {
            val heard = ArrayList<String>()
            sentence.forEachIndexed { k, word ->
                heard += word.spoken
                val state = aligner.hear(heard.toList(), k == sentence.lastIndex)
                if (state.event == AlignEvent.RETAKE || state.event == AlignEvent.SKIP) wrong++
            }
        }
        val reached = aligner.pointer
        val ok = wrong == 0 && reached >= script.size - 1
        add(
            "Teleprompter",
            "Leitura de teste",
            if (ok) CheckStatus.OK else CheckStatus.FALHA,
            "chegou à palavra $reached de ${script.size}, saltos errados: $wrong",
        )
    }

    private fun storageAndHelp() {
        val wrote = runCatching { ClipStore(app).writeMetadata("teste_de_escrita_${System.currentTimeMillis()}", PROJECT, "{}") }.getOrDefault(false)
        add("Armazenamento", "Pasta de relatórios", if (wrote) CheckStatus.OK else CheckStatus.FALHA, if (wrote) "funciona" else "não conseguiu escrever")
        removeWriteTests()
        val catalog = runCatching { HelpCatalog.load(app) }.getOrNull()
        val missing = HelpIds.all.filter { catalog?.get(it) == null }
        add("Ajuda", "Texto de cada controle", if (missing.isEmpty()) CheckStatus.OK else CheckStatus.FALHA, if (missing.isEmpty()) "${HelpIds.all.size} controles com ajuda" else "faltando: ${missing.joinToString()}")
    }

    private fun removeWriteTests() {
        runCatching {
            app.contentResolver.delete(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("teste_de_escrita_%"),
            )
        }
    }

    private fun save(raw: JsonObject): Pair<String, Uri>? = runCatching {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
        val name = "diagnostico_$stamp.json"
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
            put(MediaStore.Files.FileColumns.MIME_TYPE, "application/json")
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/FGCine/$PROJECT")
        }
        val uri = checkNotNull(app.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
        checkNotNull(app.contentResolver.openOutputStream(uri)).use { it.write(raw.toString().toByteArray()) }
        "Documents/FGCine/$PROJECT/$name" to uri
    }.getOrNull()

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    private fun appVersion(): String = runCatching {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrDefault("?")

    private companion object {
        const val PROJECT = "Diagnostico"
        const val PREVIEW_MS = 1_800L

        /** Abaixo disto, a foto natural tem claramente menos nitidez artificial que a comum. */
        const val SMOOTH_PORTRAIT = 8f
        const val NATURAL_RESPECTED_PERCENT = 85.0
        const val WARMUP_MS = 1_200L
        const val RECORD_MS = 3_000L
        const val PAUSE_MS = 1_200L
        const val MIC_MS = 1_500L
        const val HOT_LIMIT = 5

        /** Daqui para cima a câmera do Pura 80 Pro já entrega menos quadros: 27 de 30 no nível 2, 24 no nível 3. */
        const val WARM_STATUS = 2
        const val HOT_SHARE = 0.75
        const val HALF_SHARE = 0.7

        /** Quanto o diagnóstico inteiro pode esperar pelo celular esfriar. */
        const val COOLING_MS = 120_000L
        const val COOLING_STEP_MS = 2_000L
        const val MIN_FREE = 2_000_000_000L
        const val SILENT_PEAK = 0.0003f
        const val FPS_OK = 0.97
        const val MAX_CRASH_TEXT = 4_000
        const val EVIDENCE_AT_US = 1_500_000L

        /** Uma busca demora o mesmo que várias gravações. */
        const val SEARCH_WEIGHT = 4
        const val PHOTO_STEPS = 5
        const val SAMPLE_SCRIPT = "# Abertura\nBom dia a todos. Hoje vamos testar o teleprompter do aparelho.\n\n" +
            "O texto precisa acompanhar cada palavra lida, do começo ao fim, sem pular nenhuma frase. [PAUSA]\n" +
            "# Fim\nSe tudo der certo, o diagnóstico mostra que o alinhamento chegou ao final. Obrigado."
    }
}
