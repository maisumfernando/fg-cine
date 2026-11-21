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
import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.capabilities.DeviceProfileStore
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.Mime
import com.fgcine.core.capabilities.options.VideoOptions
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.color.BuiltInLooks
import com.fgcine.core.color.Lut
import com.fgcine.core.help.HelpCatalog
import com.fgcine.core.help.HelpIds
import com.fgcine.core.pipeline.ImageVerdict
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.thermal.VitalsReader
import com.fgcine.feature.video.ClipIntegrity
import com.fgcine.feature.video.ClipResult
import com.fgcine.feature.video.RouteFeature
import com.fgcine.feature.video.RouteHealth
import com.fgcine.feature.video.RouteState
import com.fgcine.feature.teleprompter.engine.AlignEvent
import com.fgcine.feature.teleprompter.engine.Aligner
import com.fgcine.feature.teleprompter.engine.ScriptParser
import com.fgcine.feature.teleprompter.speech.VoskSpeech
import com.fgcine.feature.video.VideoEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

enum class CheckStatus(val label: String) { OK("ok"), AVISO("aviso"), FALHA("falha"), INFO("informação") }

data class CheckItem(val area: String, val name: String, val status: CheckStatus, val detail: String)

class DiagnosticReport(val items: List<CheckItem>, val durationMs: Long, val raw: JsonObject, val savedAs: String?, val savedUri: Uri?) {
    val failures: Int get() = items.count { it.status == CheckStatus.FALHA }
    val warnings: Int get() = items.count { it.status == CheckStatus.AVISO }
}

/**
 * O autodiagnóstico: grava de verdade em cada combinação que o aparelho oferece e confere o arquivo
 * (imagem igual à da câmera, taxa, saltos, som, rotação, cor), abre cada câmera, testa os caminhos de
 * gravação arriscados e os microfones ligados. O relatório diz o que está errado em português, para
 * ninguém precisar descrever o defeito.
 */
class DiagnosticRunner(private val app: Application, private val crashLog: CrashLog) {
    private val items = ArrayList<CheckItem>()
    private val clipRows = ArrayList<JsonObject>()
    private val vitals = VitalsReader(app)
    private var clipNumber = 0

    private fun add(area: String, name: String, status: CheckStatus, detail: String) {
        items += CheckItem(area, name, status, detail)
    }

    suspend fun run(progress: (String, Float) -> Unit): DiagnosticReport {
        val started = System.currentTimeMillis()
        val store = DeviceProfileStore(app)
        val profile = runCatching { store.load() }.getOrDefault(DeviceProfile())
        val overrides = runCatching { store.overrides() }.getOrDefault(DeviceOverrides())
        val health = RouteHealth(app)

        progress("Ambiente", 0.02f)
        environment(profile, health)
        val plan = recordingPlan(profile, overrides, health)
        val cameras = profile.cameras.filter { it.usable }
        val totalSteps = (cameras.size + plan.size + 6).coerceAtLeast(1)
        var step = 0
        fun advance(title: String) {
            step++
            progress(title, (step.toFloat() / totalSteps).coerceAtMost(0.99f))
        }

        val engine = VideoEngine(app)
        try {
            for (camera in cameras) {
                advance("Câmera ${camera.id}")
                if (!coolEnough()) break
                previewCheck(engine, profile, camera, overrides.videoFpsTag.takeIf { health.state(RouteFeature.FPS_KEY) != RouteState.REPROVADO })
            }
            advance("Foto")
            if (coolEnough()) photoCheck(engine, cameras)
            if (coolEnough()) naturalPhotoCheck(engine, cameras)
            for (planned in plan) {
                advance(planned.label)
                if (!coolEnough()) {
                    add("Gravação", "parada por calor", CheckStatus.AVISO, "O aparelho chegou ao nível de calor ${vitals.read().thermalStatus}; o resto das gravações ficou para depois.")
                    break
                }
                recordCheck(engine, profile, planned, health)
            }
        } finally {
            runCatching { engine.stopCamera() }
            engine.release()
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
                    })
                }
            })
            put("clipes", buildJsonArray { clipRows.forEach { add(it) } })
            put("falhas_do_app", buildJsonArray {
                crashLog.read().forEach { (name, text) ->
                    add(buildJsonObject {
                        put("arquivo", name)
                        put("texto", text.take(MAX_CRASH_TEXT))
                    })
                }
            })
            put("saude_dos_caminhos", buildJsonObject { RouteFeature.entries.forEach { put(it.key, health.state(it).name) } })
        }
        val saved = save(raw)
        if (saved != null) crashLog.clear()
        progress("Concluído", 1f)
        return DiagnosticReport(items.toList(), duration, raw, saved?.first, saved?.second)
    }

    private fun coolEnough(): Boolean = vitals.read().thermalStatus < HOT_LIMIT

    private fun environment(profile: DeviceProfile, health: RouteHealth) {
        val v = vitals.read()
        add("Ambiente", "versão do app", CheckStatus.INFO, appVersion())
        add("Ambiente", "aparelho", CheckStatus.INFO, "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        add("Ambiente", "calor e bateria", CheckStatus.INFO, "nível de calor ${v.thermalStatus}, bateria ${v.batteryPercent ?: "?"}%, ${v.batteryTempC ?: "?"} °C")
        val camera = granted(Manifest.permission.CAMERA)
        val mic = granted(Manifest.permission.RECORD_AUDIO)
        add("Ambiente", "permissão de câmera", if (camera) CheckStatus.OK else CheckStatus.FALHA, if (camera) "concedida" else "negada: o app não consegue filmar")
        add("Ambiente", "permissão de microfone", if (mic) CheckStatus.OK else CheckStatus.AVISO, if (mic) "concedida" else "negada: os vídeos saem sem som")
        val free = ClipStore(app).freeBytes()
        add("Ambiente", "espaço livre", if (free > MIN_FREE) CheckStatus.OK else CheckStatus.AVISO, "%.1f GB".format(Locale.ROOT, free / 1e9))
        add("Ambiente", "perfil do aparelho", if (profile.cameras.isNotEmpty()) CheckStatus.OK else CheckStatus.FALHA, "${profile.cameras.size} câmeras conhecidas; sonda feita: ${profile.durationMs > 0}")
        RouteFeature.entries.forEach { add("Caminhos", it.label, CheckStatus.INFO, health.state(it).name.lowercase(Locale.ROOT)) }
        val crashes = crashLog.read()
        if (crashes.isEmpty()) {
            add("Estabilidade", "fechamentos inesperados", CheckStatus.OK, "nenhum desde o último diagnóstico")
        } else {
            crashes.forEach { (name, text) ->
                add("Estabilidade", "o app fechou sozinho ($name)", CheckStatus.FALHA, text.lineSequence().take(3).joinToString(" | "))
            }
        }
    }

    /**
     * @param beyond teste de um tamanho ou taxa que a câmera não anuncia: dando certo, vira opção no app;
     * dando errado, só fica registrado que o aparelho não libera.
     */
    private class Planned(
        val label: String,
        val camera: CameraFacts,
        val settings: VideoSettings,
        val direct: Boolean,
        val fpsTag: String?,
        val sessionTags: Map<String, Int>,
        val features: Set<RouteFeature>,
        val probing: RouteFeature? = null,
        val beyond: Boolean = false,
    )

    /** Tudo que o app oferece na câmera principal, mais a frontal e as variantes arriscadas da Huawei. */
    private fun recordingPlan(profile: DeviceProfile, overrides: DeviceOverrides, health: RouteHealth): List<Planned> {
        val plan = ArrayList<Planned>()
        val main = profile.mainBack ?: profile.mainFront ?: return plan
        val measured = overrides.measuredRates[main.id].orEmpty()
        val fpsTag = overrides.videoFpsTag.takeIf { health.state(RouteFeature.FPS_KEY) != RouteState.REPROVADO }
        for (resolution in VideoOptions.resolutions(profile, main)) {
            for (rate in VideoOptions.frameRates(main, resolution.width, resolution.height, measured = measured)) {
                val settings = VideoSettings(width = resolution.width, height = resolution.height, fps = rate.fps, mime = Mime.HEVC)
                val direct = VideoOptions.usesDirectPath(settings, measured)
                val features = buildSet {
                    if (direct) add(RouteFeature.DIRECT)
                    if (fpsTag != null) add(RouteFeature.FPS_KEY)
                }
                plan += Planned("${resolution.label} ${rate.fps} fps HEVC", main, settings, direct, fpsTag, emptyMap(), features)
            }
        }
        if (VideoOptions.codecs(profile).any { it.mime == Mime.AVC }) {
            val avc = VideoOptions.coerce(VideoSettings(width = 1920, height = 1080, fps = 30, mime = Mime.AVC), profile, main)
            plan += Planned("1080p 30 fps H.264", main, avc, false, fpsTag, emptyMap(), setOfNotNull(RouteFeature.FPS_KEY.takeIf { fpsTag != null }))
        }
        profile.mainFront?.takeIf { it.id != main.id }?.let { front ->
            val settings = VideoOptions.coerce(VideoSettings(width = 1920, height = 1080, fps = 30), profile, front)
            plan += Planned("frontal ${settings.height}p ${settings.fps} fps", front, settings, false, fpsTag, emptyMap(), setOfNotNull(RouteFeature.FPS_KEY.takeIf { fpsTag != null }))
        }
        // Variantes que só entram em uso depois de aprovadas aqui.
        if (overrides.directSessionTags.isNotEmpty()) {
            measured.entries.firstOrNull()?.let { (size, rates) ->
                val (w, h) = size.split("x").map { it.toInt() }
                rates.forEach { fps ->
                    val settings = VideoSettings(width = w, height = h, fps = fps)
                    plan += Planned(
                        "${h}p $fps fps direto com chaves de sessão", main, settings, true, fpsTag, overrides.directSessionTags,
                        setOf(RouteFeature.DIRECT, RouteFeature.DIRECT_SESSION_TAGS) + setOfNotNull(RouteFeature.FPS_KEY.takeIf { fpsTag != null }),
                        probing = RouteFeature.DIRECT_SESSION_TAGS,
                    )
                }
            }
        }
        // Além do anúncio: a frontal grava 4K a 60 no app nativo, e a traseira pode ter mais taxas do que diz.
        val beyondTargets = buildList {
            profile.mainFront?.takeIf { it.id != main.id }?.let { front ->
                add(front to (3840 to 2160))
                add(front to (2720 to 1536))
                add(front to (1920 to 1080))
            }
            add(main to (2720 to 1536))
        }
        val provenRates = com.fgcine.feature.video.ProvenRates(app)
        for ((camera, size) in beyondTargets) {
            val (w, h) = size
            val known = ProvenRatesMerge.measuredFor(overrides, provenRates, camera.id)
            val announced = VideoOptions.frameRates(camera, w, h, measured = known).any { it.fps == BEYOND_FPS } &&
                camera.hasVideoSize(w, h)
            if (announced) continue
            val settings = VideoSettings(width = w, height = h, fps = BEYOND_FPS)
            val where = if (camera.isFront) "frontal" else "traseira"
            plan += Planned(
                "$where ${w}x$h $BEYOND_FPS fps (além do anúncio)", camera, settings, true, fpsTag, emptyMap(),
                setOf(RouteFeature.DIRECT) + setOfNotNull(RouteFeature.FPS_KEY.takeIf { fpsTag != null }),
                beyond = true,
            )
        }
        if (overrides.videoFpsTag != null && health.state(RouteFeature.FPS_KEY) == RouteState.REPROVADO) {
            val settings = VideoOptions.coerce(VideoSettings(fps = 30), profile, main)
            plan += Planned("nova tentativa da chave de taxa", main, settings, false, overrides.videoFpsTag, emptyMap(), setOf(RouteFeature.FPS_KEY), probing = RouteFeature.FPS_KEY)
        }
        return plan
    }

    private suspend fun previewCheck(engine: VideoEngine, profile: DeviceProfile, camera: CameraFacts, fpsTag: String?) {
        val settings = VideoOptions.coerce(VideoSettings(width = 1920, height = 1080, fps = 30), profile, camera)
        try {
            engine.startCamera(camera.id, settings, 1f, fpsTag)
            delay(PREVIEW_MS)
            val fps = engine.inputFps
            val status = when {
                fps <= 0.0 -> CheckStatus.FALHA
                fps < settings.fps * FPS_OK -> CheckStatus.AVISO
                else -> CheckStatus.OK
            }
            add("Câmeras", "câmera ${camera.id} (${if (camera.isFront) "frontal" else "traseira"})", status, "%.1f fps no visor, pedido %d".format(Locale.ROOT, fps, settings.fps))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Câmeras", "câmera ${camera.id}", CheckStatus.FALHA, "não abriu: ${t.message}")
        }
    }

    private suspend fun recordCheck(engine: VideoEngine, profile: DeviceProfile, planned: Planned, health: RouteHealth) {
        val settings = planned.settings
        var result: ClipResult? = null
        var peak = 0f
        try {
            engine.startCamera(planned.camera.id, settings, 1f, planned.fpsTag, planned.direct, planned.sessionTags)
            delay(WARMUP_MS)
            val bitrate = VideoOptions.bitrateBps(settings, VideoOptions.maxBitrateBps(profile, settings.mime))
            clipNumber++
            engine.startRecording(settings, bitrate, PROJECT, ROLL to clipNumber, granted(Manifest.permission.RECORD_AUDIO), 0, null, planned.features)
            val until = System.currentTimeMillis() + RECORD_MS
            while (System.currentTimeMillis() < until) {
                delay(100)
                peak = maxOf(peak, engine.peakLeft, engine.peakRight)
            }
            result = engine.stopRecording()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            runCatching { engine.stopRecording() }
            if (planned.beyond) {
                com.fgcine.feature.video.ProvenRates(app).set(planned.camera.id, settings.width, settings.height, settings.fps, false)
                add("Além do anúncio", planned.label, CheckStatus.INFO, "o aparelho não libera para apps (${t.message})")
            } else {
                add("Gravação", planned.label, CheckStatus.FALHA, "não gravou: ${t.message}")
            }
            return
        }
        val clip = result ?: return add("Gravação", planned.label, CheckStatus.FALHA, "a gravação não devolveu resultado")
        val uri = clip.uri
        if (!clip.saved || uri == null) {
            if (planned.beyond) return add("Além do anúncio", planned.label, CheckStatus.INFO, "não salvou: ${clip.problem.orEmpty()}")
            return add("Gravação", planned.label, CheckStatus.FALHA, "não salvou: ${clip.problem.orEmpty()}")
        }

        val problems = ArrayList<String>()
        val notes = ArrayList<String>()
        var worst = CheckStatus.OK
        fun flag(status: CheckStatus, text: String) {
            if (status == CheckStatus.FALHA || (status == CheckStatus.AVISO && worst == CheckStatus.OK)) worst = status
            problems += text
        }

        val integrity = runCatching { ClipIntegrity.check(app, uri, clip.references) }.getOrNull()
        if (integrity?.verdict != ImageVerdict.CONFERE) saveEvidence(uri, planned.label)?.let { notes += "quadro salvo em $it" }
        when (integrity?.verdict) {
            ImageVerdict.CONFERE -> notes += "imagem confere"
            ImageVerdict.INCONCLUSIVA, null -> flag(CheckStatus.AVISO, "imagem não pôde ser conferida")
            ImageVerdict.CORROMPIDA, ImageVerdict.SEM_QUADRO -> flag(CheckStatus.FALHA, "IMAGEM CORROMPIDA: o arquivo não mostra o que a câmera viu")
        }
        planned.probing?.let { feature ->
            when (integrity?.verdict) {
                ImageVerdict.CONFERE -> if (clip.averageFps >= settings.fps * FPS_OK && clip.lostFrames == 0) health.set(feature, RouteState.APROVADO)
                ImageVerdict.CORROMPIDA, ImageVerdict.SEM_QUADRO -> health.set(feature, RouteState.REPROVADO)
                else -> Unit
            }
            notes += "${feature.label}: ${health.state(feature).name.lowercase(Locale.ROOT)}"
        }
        if (planned.beyond) {
            // Só vira opção com imagem conferida, tamanho certo e a taxa de verdade.
            val ok = integrity?.verdict == ImageVerdict.CONFERE && clip.averageFps >= settings.fps * FPS_OK && clip.gaps <= MAX_BEYOND_GAPS && clip.lostFrames == 0
            val rates = com.fgcine.feature.video.ProvenRates(app)
            rates.set(planned.camera.id, settings.width, settings.height, settings.fps, ok)
            // A taxa pedida não veio, mas um tamanho que a câmera não anuncia gravou certo numa taxa padrão menor
            // (o 4K da frontal do Pura 80 Pro, a 30): esse tamanho vira opção nessa taxa, em vez de ficar de fora.
            val clean = integrity?.verdict == ImageVerdict.CONFERE && clip.gaps <= MAX_BEYOND_GAPS && clip.lostFrames == 0
            val steady = STEADY_RATES.firstOrNull { abs(clip.averageFps - it) <= it * (1 - FPS_OK) }
            val sizeOnly = !ok && clean && steady != null && !planned.camera.hasVideoSize(settings.width, settings.height)
            if (sizeOnly) rates.set(planned.camera.id, settings.width, settings.height, checkNotNull(steady), true)
            notes += when {
                ok -> "liberado no app"
                sizeOnly -> "tamanho liberado no app a $steady fps"
                else -> "não liberado"
            }
        } else if (planned.probing == null && integrity != null) {
            health.record(planned.features, integrity.verdict)
        }

        val tracks = tracks(uri)
        val video = tracks[settings.mime]
        if (video == null) {
            flag(CheckStatus.FALHA, "sem trilha de vídeo ${settings.mime}")
        } else {
            val w = video.getIntegerOrNull(MediaFormat.KEY_WIDTH)
            val h = video.getIntegerOrNull(MediaFormat.KEY_HEIGHT)
            if (w != settings.width || h != settings.height) flag(CheckStatus.FALHA, "tamanho ${w}x$h em vez de ${settings.width}x${settings.height}")
            val standard = video.getIntegerOrNull(MediaFormat.KEY_COLOR_STANDARD)
            if (standard != null && standard != MediaFormat.COLOR_STANDARD_BT709) flag(CheckStatus.AVISO, "marcação de cor $standard, não BT.709")
        }
        if (granted(Manifest.permission.RECORD_AUDIO)) {
            if (MediaFormat.MIMETYPE_AUDIO_AAC !in tracks) flag(CheckStatus.FALHA, "sem trilha de som")
            else if (peak < SILENT_PEAK) flag(CheckStatus.AVISO, "som em silêncio total (microfone tampado ou mudo?)")
        }
        val ratio = clip.averageFps / settings.fps
        when {
            ratio < 0.8 -> flag(CheckStatus.FALHA, "%.1f fps em vez de %d".format(Locale.ROOT, clip.averageFps, settings.fps))
            ratio < FPS_OK -> flag(CheckStatus.AVISO, "%.1f fps em vez de %d".format(Locale.ROOT, clip.averageFps, settings.fps))
            else -> notes += "%.2f fps".format(Locale.ROOT, clip.averageFps)
        }
        if (clip.gaps > 0) flag(CheckStatus.AVISO, "${clip.gaps} saltos de quadro")
        if (clip.lostFrames > 0) flag(CheckStatus.FALHA, "só ${clip.fileFrames} de ${clip.frames} quadros entraram no arquivo (o codificador não acompanhou)")
        if (abs(clip.durationSeconds - RECORD_MS / 1000.0) > 1.2) flag(CheckStatus.AVISO, "duração %.1f s".format(Locale.ROOT, clip.durationSeconds))
        clip.problem?.let { flag(CheckStatus.FALHA, it) }

        val detail = (problems + notes).joinToString("; ")
        add(if (planned.beyond) "Além do anúncio" else "Gravação", planned.label, if (planned.beyond && worst != CheckStatus.OK) CheckStatus.INFO else worst, detail)
        clipRows += buildJsonObject {
            put("nome", planned.label)
            put("camera", planned.camera.id)
            put("largura", settings.width)
            put("altura", settings.height)
            put("fps_pedido", settings.fps)
            put("fps_real", clip.averageFps)
            put("quadros", clip.frames)
            put("quadros_no_arquivo", clip.fileFrames)
            put("saltos", clip.gaps)
            put("caminho", if (planned.direct) "direto" else "gpu")
            put("recursos", buildJsonArray { planned.features.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.key)) } })
            put("imagem", integrity?.verdict?.label ?: "não conferida")
            put("correlacoes", buildJsonArray { integrity?.checks?.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.correlation)) } })
            put("pico_de_som", peak.toDouble())
            put("resultado", worst.label)
        }
        // Os clipes de teste são do próprio diagnóstico: saem para não encher a galeria.
        runCatching { app.contentResolver.delete(uri, null, null) }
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
        add("Microfones", "entradas encontradas", CheckStatus.INFO, inputs.joinToString { "${it.kind.label} ${it.name}".trim() }.ifEmpty { "nenhuma" })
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
                add("Microfones", input.kind.label, CheckStatus.FALHA, "não abriu: ${t.message}")
                continue
            } finally {
                capture.stop()
            }
            val status = when {
                blocks == 0 -> CheckStatus.FALHA
                peak < SILENT_PEAK -> CheckStatus.AVISO
                else -> CheckStatus.OK
            }
            add("Microfones", "${input.kind.label} ${input.name}".trim(), status, "$blocks blocos de som, pico ${"%.4f".format(Locale.ROOT, peak)}")
        }
    }


    /** Tira uma foto de verdade na câmera principal e confere se a imagem tem conteúdo e a proporção 4:3. */
    private suspend fun photoCheck(engine: VideoEngine, cameras: List<CameraFacts>) {
        val camera = cameras.firstOrNull { !it.isFront } ?: cameras.firstOrNull() ?: return
        var uri: Uri? = null
        try {
            engine.startPhotoCamera(camera.id, 1f)
            delay(PREVIEW_MS)
            uri = engine.takePhoto("diagnostico_foto_${System.currentTimeMillis()}", 0)
            if (uri == null) {
                add("Foto", "foto na câmera ${camera.id}", CheckStatus.FALHA, "a câmera não entregou a foto")
                return
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val small = app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 16 }) }
            if (small == null || bounds.outWidth <= 0) {
                add("Foto", "foto na câmera ${camera.id}", CheckStatus.FALHA, "o arquivo salvo não abre como imagem")
                return
            }
            // Desvio do brilho: uma foto toda preta, toda cinza ou de chuvisco uniforme fica perto de zero.
            var sum = 0.0
            var sumSq = 0.0
            val n = small.width * small.height
            for (y in 0 until small.height) for (x in 0 until small.width) {
                val c = small[x, y]
                val l = 0.299 * (c shr 16 and 0xFF) + 0.587 * (c shr 8 and 0xFF) + 0.114 * (c and 0xFF)
                sum += l
                sumSq += l * l
            }
            small.recycle()
            val mean = sum / n
            val spread = sqrt((sumSq / n - mean * mean).coerceAtLeast(0.0))
            val longSide = maxOf(bounds.outWidth, bounds.outHeight).toDouble()
            val shortSide = minOf(bounds.outWidth, bounds.outHeight).toDouble()
            val ratioOk = abs(longSide / shortSide - 4.0 / 3.0) < 0.05
            val status = when {
                spread < 2.0 -> CheckStatus.FALHA
                !ratioOk -> CheckStatus.AVISO
                else -> CheckStatus.OK
            }
            add(
                "Foto",
                "foto na câmera ${camera.id}",
                status,
                "%dx%d, brilho médio %.0f, variação %.1f%s".format(Locale.ROOT, bounds.outWidth, bounds.outHeight, mean, spread, if (spread < 2.0) " (imagem sem conteúdo)" else ""),
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Foto", "foto na câmera ${camera.id}", CheckStatus.FALHA, "falhou: ${t.message}")
        } finally {
            uri?.let { runCatching { app.contentResolver.delete(it, null, null) } }
            runCatching { engine.stopCamera() }
        }
    }

    /**
     * A foto natural muda alguma coisa neste aparelho? Duas fotos da mesma cena, normal e natural, e a
     * nitidez artificial de cada uma (energia das bordas finas no centro). Muitos aparelhos ignoram o
     * pedido de "sem nitidez extra"; aqui a pessoa fica sabendo com o próprio celular.
     */
    private suspend fun naturalPhotoCheck(engine: VideoEngine, cameras: List<CameraFacts>) {
        val camera = cameras.firstOrNull { !it.isFront } ?: return
        val shots = ArrayList<Uri>()
        try {
            suspend fun shoot(natural: Boolean): Pair<Double, Long>? {
                engine.startPhotoCamera(camera.id, 1f, natural = natural)
                delay(PREVIEW_MS)
                val uri = engine.takePhoto("diagnostico_natural_${System.currentTimeMillis()}", 0) ?: return null
                shots += uri
                val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return null
                val energy = edgeEnergy(bitmap)
                bitmap.recycle()
                return energy to bytes.size.toLong()
            }
            val normal = shoot(natural = false)
            val natural = shoot(natural = true)
            val (edgeMode, noiseMode) = engine.appliedProcessing
            if (normal == null || natural == null) {
                add("Foto", "foto natural", CheckStatus.AVISO, "não foi possível tirar as duas fotos para comparar")
                return
            }
            val ratio = if (normal.first > 0) natural.first / normal.first else 1.0
            val echo = "a câmera informa nitidez ${modeName(edgeMode, edge = true)} e redução de ruído ${modeName(noiseMode, edge = false)}"
            val verdict = if (ratio < NATURAL_RESPECTED_RATIO) {
                "este aparelho respeita: a foto natural tem %.0f%% da nitidez artificial da normal".format(Locale.ROOT, ratio * 100)
            } else {
                "este aparelho ignora o pedido: a foto natural sai praticamente igual à normal (%.0f%% da nitidez)".format(Locale.ROOT, ratio * 100)
            }
            add("Foto", "foto natural", CheckStatus.INFO, "$verdict; $echo; arquivo ${natural.second / 1024} KB contra ${normal.second / 1024} KB")
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            add("Foto", "foto natural", CheckStatus.AVISO, "falhou: ${t.message}")
        } finally {
            shots.forEach { runCatching { app.contentResolver.delete(it, null, null) } }
            runCatching { engine.stopCamera() }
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

    /** Os números dos modos de nitidez (EDGE_MODE) e de redução de ruído (NOISE_REDUCTION_MODE) do Camera2. */
    private fun modeName(mode: Int?, edge: Boolean): String = when (mode) {
        null -> "não informada"
        0 -> "desligada"
        1 -> "rápida"
        2 -> "alta qualidade"
        3 -> if (edge) "sem atraso" else "mínima"
        4 -> "sem atraso"
        else -> "modo $mode"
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
            add("Teleprompter", "modelo de voz", CheckStatus.FALHA, error)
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
                "modelo de voz",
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
            "alinhamento numa leitura perfeita",
            if (ok) CheckStatus.OK else CheckStatus.FALHA,
            "chegou à palavra $reached de ${script.size}, saltos errados: $wrong",
        )
    }

    private fun storageAndHelp() {
        val wrote = runCatching { ClipStore(app).writeMetadata("teste_de_escrita_${System.currentTimeMillis()}", PROJECT, "{}") }.getOrDefault(false)
        add("Armazenamento", "escrever em Documents/FGCine", if (wrote) CheckStatus.OK else CheckStatus.FALHA, if (wrote) "funciona" else "não conseguiu escrever")
        removeWriteTests()
        val catalog = runCatching { HelpCatalog.load(app) }.getOrNull()
        val missing = HelpIds.all.filter { catalog?.get(it) == null }
        add("Ajuda", "texto para cada controle", if (missing.isEmpty()) CheckStatus.OK else CheckStatus.FALHA, if (missing.isEmpty()) "${HelpIds.all.size} controles com ajuda" else "faltando: ${missing.joinToString()}")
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
        const val ROLL = 902
        const val PREVIEW_MS = 1_800L
        /** Abaixo disto, a foto natural tem claramente menos nitidez artificial que a normal. */
        const val NATURAL_RESPECTED_RATIO = 0.85
        const val WARMUP_MS = 1_200L
        const val RECORD_MS = 3_000L
        const val MIC_MS = 1_500L
        const val HOT_LIMIT = 5
        const val MIN_FREE = 2_000_000_000L
        const val SILENT_PEAK = 0.0003f
        const val FPS_OK = 0.97
        const val MAX_CRASH_TEXT = 4_000
        const val EVIDENCE_AT_US = 1_500_000L
        const val BEYOND_FPS = 60
        val STEADY_RATES = listOf(30, 25, 24)
        const val MAX_BEYOND_GAPS = 2
        const val SAMPLE_SCRIPT = "# Abertura\nBom dia a todos. Hoje vamos testar o teleprompter do aparelho.\n\n" +
            "O texto precisa acompanhar cada palavra lida, do começo ao fim, sem pular nenhuma frase. [PAUSA]\n" +
            "# Fim\nSe tudo der certo, o diagnóstico mostra que o alinhamento chegou ao final. Obrigado."
    }
}
