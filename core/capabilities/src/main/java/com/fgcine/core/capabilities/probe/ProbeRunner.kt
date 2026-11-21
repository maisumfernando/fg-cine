package com.fgcine.core.capabilities.probe

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.fgcine.core.capabilities.model.AudioFacts
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.EncoderFacts
import com.fgcine.core.capabilities.model.EncoderStressResult
import com.fgcine.core.capabilities.model.FeatureCatalog
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.model.ServiceDrop
import com.fgcine.core.capabilities.model.StressLabels
import com.fgcine.core.capabilities.model.SystemFacts
import com.fgcine.core.capabilities.model.TestStatus
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ProbeReport(
    val profile: DeviceProfile,
    val verdicts: List<FeatureVerdict>,
    val raw: JsonObject,
    val skippedByPreviousCrash: Set<String>,
    val interruptedPreviousRun: String?,
)

/** Orquestra a sonda inteira. Cada seção é isolada: uma falha vira resultado, nunca travamento. */
class ProbeRunner(
    private val context: Context,
    private val snapshot: DisplaySnapshot,
    private val journal: ProbeJournal = ProbeJournal(context.filesDir),
) {
    suspend fun run(onEvent: (ProbeEvent) -> Unit): ProbeReport {
        val interrupted = runCatching { journal.interruptedStep() }.getOrNull()
        val skip = runCatching { journal.beginRun() }.getOrDefault(emptySet())
        val budget = ProbeBudget()
        val cameraGranted = granted(Manifest.permission.CAMERA)
        val audioGranted = granted(Manifest.permission.RECORD_AUDIO)
        val ctx = ProbeContext(context, budget, journal, skip, cameraGranted, audioGranted, onEvent)
        val manager = context.getSystemService(CameraManager::class.java)
        val sections = LinkedHashMap<String, JsonElement>()

        fun save() {
            runCatching { journal.savePartial(probeJson.encodeToString(JsonObject.serializer(), JsonObject(sections))) }
        }

        // 1. Sistema
        var system = SystemFacts()
        when (val outcome = ctx.step("sistema", "Lendo o aparelho, a GPU e os sensores", 0, 20_000) { SystemProbe(context, snapshot).probe() }) {
            is StepOutcome.Done -> {
                system = outcome.value.first
                sections["sistema"] = outcome.value.second
            }
            else -> sections["sistema"] = outcomeJson(outcome)
        }
        save()

        // 2. Câmeras: leitura de tudo o que elas declaram
        val staticRaw = LinkedHashMap<String, JsonElement>()
        val listed = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        var cameras = ArrayList<CameraFacts>()
        when (
            val outcome = ctx.step("cameras.leitura", "Lendo as câmeras (${listed.size} na lista oficial)", 0, 20_000) {
                val found = ArrayList<CameraFacts>()
                for (id in listed) readCamera(manager, id, listed = true, staticRaw)?.let(found::add)
                found
            }
        ) {
            is StepOutcome.Done -> cameras = outcome.value
            else -> staticRaw["erro"] = outcomeJson(outcome)
        }

        // 3. Câmeras escondidas: IDs de 0 a 20 fora da lista e lentes físicas
        val hiddenRaw = ArrayList<JsonElement>()
        val hiddenOpenable = ArrayList<String>()
        if (cameraGranted) {
            val outcome = ctx.step("cameras.ocultas", "Procurando câmeras fora da lista", 0, 25_000) {
                val rig = CameraRig(manager)
                try {
                    val physical = cameras.flatMap { it.physicalIds }
                    val candidates = ((0..20).map { it.toString() } + physical).distinct() - listed.toSet()
                    for (id in candidates) {
                        val attempt = tryHiddenCamera(manager, rig, id)
                        hiddenRaw += attempt.json
                        if (attempt.opened) {
                            hiddenOpenable += id
                            readCamera(manager, id, listed = false, staticRaw)?.let { facts ->
                                if (cameras.none { it.id == id }) cameras = ArrayList(cameras + facts)
                            }
                        }
                    }
                } finally {
                    rig.release()
                }
            }
            if (outcome !is StepOutcome.Done) hiddenRaw += outcomeJson(outcome)
        } else {
            hiddenRaw += JsonPrimitive("sem permissão de câmera")
        }

        val concurrent = if (Build.VERSION.SDK_INT >= 30) {
            runCatching { manager.concurrentCameraIds.map { it.toList() } }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        cameras = ArrayList(cameras.map { camera ->
            if (Build.VERSION.SDK_INT >= 31) {
                val found = runCatching { CameraStaticProbe.extensions(manager, camera.id) }.getOrDefault(emptyList())
                camera.copy(extensions = found)
            } else {
                camera
            }
        })
        sections["cameras"] = JsonObject(staticRaw)
        sections["cameras_fora_da_lista"] = JsonArray(hiddenRaw)
        sections["cameras_simultaneas"] = JsonValues.toJson(concurrent)
        save()

        // 4. Codificadores
        var encoders = emptyList<EncoderFacts>()
        when (val outcome = ctx.step("codecs.leitura", "Lendo os codificadores de vídeo", 0, 15_000) { CodecStaticProbe.probe() }) {
            is StepOutcome.Done -> {
                encoders = outcome.value.first
                sections["codecs"] = outcome.value.second
            }
            else -> sections["codecs"] = outcomeJson(outcome)
        }
        save()

        // 5. Áudio
        var audio = AudioFacts(permissionGranted = audioGranted)
        when (val outcome = ctx.step("audio", "Testando os microfones", 0, 20_000) { guarded("audio", 18_000) { AudioProbe(context, audioGranted).probe() } }) {
            is StepOutcome.Done -> {
                audio = outcome.value.first
                sections["audio"] = outcome.value.second
            }
            else -> sections["audio"] = outcomeJson(outcome)
        }
        save()

        // 6. Motor de câmera da Huawei
        when (
            val outcome = ctx.step("huawei.motor", "Procurando o motor de câmera da Huawei", 0, 12_000) {
                guarded("motor-huawei", 10_000) { HuaweiEngineProbe(context).probe() }
            }
        ) {
            is StepOutcome.Done -> {
                val engine = outcome.value
                system = system.copy(
                    huaweiEngineLibraries = engine.libraries,
                    huaweiEngineModes = engine.modes,
                    huaweiCameraEngineClasses = (system.huaweiCameraEngineClasses + engine.classes).distinct(),
                )
                sections["motor_huawei"] = engine.raw
            }
            else -> sections["motor_huawei"] = outcomeJson(outcome)
        }
        save()

        // 7. Testes de câmera, 8. codificação e 9. alta velocidade. O teste que pode derrubar a
        // câmera do sistema fica por último, para não levar os outros resultados junto.
        var testedCameras: List<CameraFacts> = cameras
        var stress: List<EncoderStressResult> = emptyList()
        var drops: List<ServiceDrop> = emptyList()
        val tested = LinkedHashMap<String, JsonElement>()
        val extras = HashMap<String, JsonObject>()
        fun saveCamera(camera: CameraFacts) {
            tested[camera.id] = buildJsonObject {
                put("testes", probeJson.encodeToJsonElement(camera.tests))
                extras[camera.id]?.let { put("extras", it) }
            }
            sections["testes_de_camera"] = JsonObject(tested.toMap())
            save()
        }
        fun runEncoding() {
            sections["teste_de_codificacao"] = probeJson.encodeToJsonElement(ListSerializer(EncoderStressResult.serializer()), stress)
            save()
        }
        if (cameraGranted && cameras.isNotEmpty()) {
            val rig = CameraRig(manager)
            try {
                val active = CameraActiveProbe(ctx, manager, rig, ::thermalStatus)
                testedCameras = active.runSafe(cameras) { camera, extra ->
                    if (extra.isNotEmpty()) extras[camera.id] = extra
                    saveCamera(camera)
                }
                stress = runStress(ctx)
                runEncoding()
                testedCameras = active.runHighSpeed(testedCameras, ::saveCamera)
                active.finish()
                drops = active.serviceDrops
            } finally {
                rig.release()
            }
        } else {
            if (!cameraGranted) sections["testes_de_camera"] = JsonPrimitive("sem permissão de câmera")
            stress = runStress(ctx)
            runEncoding()
        }

        val profile = DeviceProfile(
            generatedAtIso = isoNow(),
            durationMs = budget.elapsedMs,
            cameraPermission = cameraGranted,
            system = system,
            cameras = testedCameras,
            hiddenOpenableIds = hiddenOpenable,
            concurrentCameraSets = concurrent,
            encoders = encoders,
            stress = stress,
            audio = audio,
            cameraServiceDrops = drops,
        )
        val verdicts = FeatureCatalog.evaluate(profile)
        val previousCrash = runCatching { journal.crashFile.takeIf(File::exists)?.readText() }.getOrNull()

        val raw = buildJsonObject {
            put("app", "FG Cine — Sonda de capacidades")
            put("formato", 2)
            put("gerado_em", profile.generatedAtIso)
            put("duracao_ms", budget.elapsedMs)
            put("permissao_camera", cameraGranted)
            put("permissao_microfone", audioGranted)
            put("interrompida_antes_em", interrupted.orEmpty())
            previousCrash?.let { put("erro_da_execucao_anterior", it) }
            put("testes_pulados_por_travamento", buildJsonArray { skip.forEach { add(JsonPrimitive(it)) } })
            put("perfil", probeJson.encodeToJsonElement(profile))
            put("vereditos", probeJson.encodeToJsonElement(ListSerializer(FeatureVerdict.serializer()), verdicts))
            for ((name, section) in sections) put(name, section)
        }
        runCatching { journal.finishRun() }
        return ProbeReport(profile, verdicts, raw, skip, interrupted)
    }

    private fun readCamera(manager: CameraManager, id: String, listed: Boolean, out: MutableMap<String, JsonElement>): CameraFacts? =
        try {
            val (facts, raw) = CameraStaticProbe.probe(manager, id, listed)
            out[id] = raw
            facts
        } catch (t: Throwable) {
            out[id] = buildJsonObject { put("erro", t.describe()) }
            null
        }

    private class HiddenAttempt(val json: JsonElement, val opened: Boolean)

    @SuppressLint("MissingPermission")
    private suspend fun tryHiddenCamera(manager: CameraManager, rig: CameraRig, id: String): HiddenAttempt {
        val hasCharacteristics = runCatching { manager.getCameraCharacteristics(id) }
        var openError: String? = null
        var opened = false
        try {
            val open = rig.open(id, timeoutMs = 2_000)
            opened = true
            open.closeAndWait()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            openError = t.describe()
        }
        return HiddenAttempt(
            buildJsonObject {
                put("id", id)
                put("tem_caracteristicas", hasCharacteristics.isSuccess)
                put("abre", opened)
                openError?.let { put("erro_ao_abrir", it) }
            },
            opened,
        )
    }

    private suspend fun runStress(ctx: ProbeContext): List<EncoderStressResult> {
        val results = ArrayList<EncoderStressResult>()
        val probe = CodecStressProbe(context)
        val single = ctx.step("codecs.teste_4k", "Codificando 4K30 a 150 Mbps por 10 s", CodecStressProbe.ESTIMATE_MS, CodecStressProbe.HARD_TIMEOUT_MS) {
            guarded("teste-4k", CodecStressProbe.HARD_TIMEOUT_MS - 1_000) { probe.runSingle() }
        }
        when (single) {
            is StepOutcome.Done -> results += single.value
            is StepOutcome.Skipped -> results += EncoderStressResult(StressLabels.SINGLE, single.status, detail = single.reason)
            is StepOutcome.Failed -> results += EncoderStressResult(StressLabels.SINGLE, TestStatus.FALHOU, detail = single.message)
        }
        val dual = ctx.step("codecs.teste_duplo", "Dois codificadores em paralelo por 10 s", CodecStressProbe.ESTIMATE_MS, CodecStressProbe.HARD_TIMEOUT_MS) {
            guarded("teste-duplo", CodecStressProbe.HARD_TIMEOUT_MS - 1_000) { probe.runDual() }
        }
        when (dual) {
            is StepOutcome.Done -> results += dual.value
            is StepOutcome.Skipped -> results += EncoderStressResult(StressLabels.DUAL, dual.status, detail = dual.reason)
            is StepOutcome.Failed -> results += EncoderStressResult(StressLabels.DUAL, TestStatus.FALHOU, detail = dual.message)
        }
        return results
    }

    private fun outcomeJson(outcome: StepOutcome<*>): JsonElement = when (outcome) {
        is StepOutcome.Done -> JsonPrimitive("ok")
        is StepOutcome.Skipped -> buildJsonObject {
            put("status", outcome.status.name)
            put("motivo", outcome.reason)
        }
        is StepOutcome.Failed -> buildJsonObject {
            put("status", TestStatus.FALHOU.name)
            put("erro", outcome.message)
        }
    }

    private fun thermalStatus(): Int? = runCatching {
        context.getSystemService(android.os.PowerManager::class.java).currentThermalStatus
    }.getOrNull()

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())
}
