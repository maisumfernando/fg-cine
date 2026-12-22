package com.fgcine.core.capabilities.probe

import android.hardware.camera2.CameraManager
import android.os.Build
import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.CameraTests
import com.fgcine.core.capabilities.model.IspTest
import com.fgcine.core.capabilities.model.LensPairTest
import com.fgcine.core.capabilities.model.PhysicalStreamTest
import com.fgcine.core.capabilities.model.ServiceDrop
import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.model.VideoTest
import com.fgcine.core.capabilities.model.ZoomStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Roda os testes ativos em duas passagens. A primeira faz os testes seguros em todas as câmeras;
 * a segunda, alta velocidade, que derrubou a câmera do sistema no Pura 80 Pro.
 *
 * Antes de cada teste a câmera do sistema é conferida. Se ela caiu, a sonda espera voltar e marca
 * o que não deu para medir como tal: "a câmera caiu" nunca vira "este aparelho não suporta".
 */
internal class CameraActiveProbe(
    private val ctx: ProbeContext,
    private val manager: CameraManager,
    private val rig: CameraRig,
    private val thermalStatus: () -> Int?,
) {
    private val videoTests = CameraVideoTests(rig, thermalStatus)
    private val ispTests = CameraIspTests(rig)
    private val multiLens = CameraMultiLensTests(rig)

    private val drops = ArrayList<ServiceDrop>()
    private var healthId: String? = null
    private var lastStep = ""
    private var lastStepBroughtItDown = false
    private var serviceLost = false

    val serviceDrops: List<ServiceDrop> get() = drops

    private fun serviceAlive(): Boolean {
        val id = healthId ?: return true
        return runCatching { manager.getCameraCharacteristics(id) }.isSuccess
    }

    /** Se a câmera do sistema caiu, espera voltar. O teste culpado entra na lista dos que serão pulados. */
    private suspend fun ensureServiceAlive(): Boolean {
        if (serviceLost) return false
        if (serviceAlive()) return true
        ctx.report("A câmera do sistema caiu. Esperando voltar")
        val started = ctx.budget.elapsedMs
        runCatching { ctx.journal.addSkip(lastStep) }
        while (ctx.budget.elapsedMs - started < RECOVERY_MS) {
            delay(RECOVERY_POLL_MS)
            if (serviceAlive()) {
                drops += ServiceDrop(lastStep, recovered = true, waitedMs = ctx.budget.elapsedMs - started, reason = rig.lastLossReason)
                delay(AFTER_RECOVERY_MS)
                return true
            }
        }
        drops += ServiceDrop(lastStep, recovered = false, waitedMs = ctx.budget.elapsedMs - started, reason = rig.lastLossReason)
        serviceLost = true
        return false
    }

    private suspend fun <T> cameraStep(
        id: String,
        title: String,
        estimateMs: Long,
        hardTimeoutMs: Long,
        block: suspend () -> T,
    ): StepOutcome<T> {
        lastStepBroughtItDown = false
        if (!ensureServiceAlive()) {
            return StepOutcome.Skipped(TestStatus.CAMERA_CAIU, "A câmera do sistema caiu em \"$lastStep\" e não voltou a tempo.")
        }
        val lostBefore = rig.deviceLostEvents.get()
        val outcome = ctx.step(id, title, estimateMs, hardTimeoutMs, block)
        if (outcome !is StepOutcome.Skipped) {
            lastStep = id
            val lost = rig.deviceLostEvents.get() > lostBefore
            val stillDown = !serviceAlive()
            lastStepBroughtItDown = lost || stillDown
            // Caiu e já voltou: a conferência antes do próximo teste não veria nada.
            if (lost && !stillDown) {
                drops += ServiceDrop(id, recovered = true, waitedMs = 0, reason = rig.lastLossReason)
                runCatching { ctx.journal.addSkip(id) }
                delay(AFTER_RECOVERY_MS)
            }
        }
        return outcome
    }

    /** Primeira passagem: tudo o que não é alta velocidade, em todas as câmeras. */
    suspend fun runSafe(cameras: List<CameraFacts>, onCameraDone: (CameraFacts, JsonObject) -> Unit): List<CameraFacts> {
        val usable = cameras.filter { it.usable }
        val mainBackId = usable.filter { it.isBack }.minByOrNull { it.id.toIntOrNull() ?: Int.MAX_VALUE }?.id
        val mainFrontId = usable.filter { it.isFront }.minByOrNull { it.id.toIntOrNull() ?: Int.MAX_VALUE }?.id
        healthId = mainBackId ?: usable.firstOrNull()?.id
        val weights = usable.associate { it.id to if (it.id == mainBackId) 2 else 1 }
        var remainingWeight = weights.values.sum()

        val tested = HashMap<String, CameraFacts>()
        val order = usable.sortedWith(compareBy({ it.id != mainBackId }, { !it.isFront }, { !it.listed }, { it.id.toIntOrNull() ?: Int.MAX_VALUE }))
        for (camera in order) {
            val weight = weights.getValue(camera.id)
            val available = (ctx.budget.remainingMs - LATER_PHASES_RESERVE_MS).coerceAtLeast(0)
            val allot = available * weight / remainingWeight.coerceAtLeast(1)
            remainingWeight -= weight
            val includeGpu = camera.id == mainBackId || camera.id == mainFrontId
            val (tests, extra) = testCamera(camera, allot, includeGpu)
            val done = camera.copy(tests = tests)
            tested[camera.id] = done
            onCameraDone(done, JsonObject(extra))
        }
        // Por último: nessa hora o aparelho já está morno, que é quando os 30 fps caem.
        tested[mainBackId]?.let { main ->
            val diagnosis = VideoCombos.planThirtyFpsDiagnosis(main).map { runCombo(main, it, Long.MAX_VALUE) }
            val done = main.copy(tests = main.tests.copy(video = main.tests.video + diagnosis))
            tested[main.id] = done
            onCameraDone(done, JsonObject(emptyMap()))
        }
        return cameras.map { tested[it.id] ?: it }
    }

    /** Segunda passagem: alta velocidade. Na primeira queda, os testes restantes não rodam. */
    suspend fun runHighSpeed(cameras: List<CameraFacts>, onCameraDone: (CameraFacts) -> Unit): List<CameraFacts> {
        val updated = ArrayList<CameraFacts>()
        for (camera in cameras) {
            val combos = if (camera.usable) VideoCombos.planHighSpeed(camera) else emptyList()
            if (combos.isEmpty()) {
                updated += camera
                continue
            }
            val results = combos.map { combo ->
                if (drops.isNotEmpty()) {
                    VideoTest(
                        combo.label, combo.width, combo.height, combo.fps, combo.mode.name, TestStatus.CAMERA_CAIU,
                        detail = "Pulado por segurança: a câmera do sistema já caiu em \"${drops.first().afterTest}\".",
                        route = combo.route.name,
                    )
                } else {
                    runCombo(camera, combo, Long.MAX_VALUE)
                }
            }
            val done = camera.copy(tests = camera.tests.copy(video = camera.tests.video + results))
            updated += done
            onCameraDone(done)
        }
        return updated
    }

    /** Última conferência: o relatório precisa dizer se a câmera do sistema terminou de pé. */
    suspend fun finish() {
        ensureServiceAlive()
    }

    private suspend fun testCamera(camera: CameraFacts, allotMs: Long, includeGpu: Boolean): Pair<CameraTests, Map<String, JsonElement>> {
        val deadline = ctx.budget.elapsedMs + allotMs
        val extra = HashMap<String, JsonElement>()
        fun timeLeft() = deadline - ctx.budget.elapsedMs

        val combos = VideoCombos.plan(camera, includeGpu)
        val video = ArrayList<VideoTest>()
        var isp: CameraTests

        // A gravação mais importante vem primeiro: mesmo sem tempo, ela responde se a câmera grava.
        combos.firstOrNull()?.let { first -> video += runCombo(camera, first, timeLeft()) }

        val ispOutcome = cameraStep(
            id = "camera.${camera.id}.isp",
            title = "Câmera ${camera.id}: testando o ISP",
            estimateMs = ISP_ESTIMATE_MS,
            hardTimeoutMs = ISP_HARD_TIMEOUT_MS,
        ) {
            val chars = manager.getCameraCharacteristics(camera.id)
            withCamera(camera.id) { open -> ispTests.run(open, camera, chars, extra) }
        }
        isp = when (ispOutcome) {
            is StepOutcome.Done -> if (lastStepBroughtItDown) ispOutcome.value.failuresAsDown() else ispOutcome.value
            is StepOutcome.Skipped -> allIsp(IspTest(ispOutcome.status, detail = ispOutcome.reason))
            is StepOutcome.Failed -> allIsp(failedIsp(ispOutcome.message))
        }

        val tenBit = runTenBit(camera)

        for (combo in combos.drop(1)) {
            video += runCombo(camera, combo, timeLeft())
        }

        val physical = ArrayList<PhysicalStreamTest>()
        val pairs = ArrayList<LensPairTest>()
        var zoom = emptyList<ZoomStep>()
        if (camera.isLogical) {
            for (id in camera.physicalIds) physical += runPhysical(camera, id)
            if (camera.isBack) for (test in physical.toList()) if (test.status == TestStatus.OK) pairs += runPair(camera, test.physicalId)
        }
        if (Build.VERSION.SDK_INT >= 30 && camera.isBack && (camera.zoomRatioMax ?: 0f) > 1f) {
            val outcome = cameraStep("camera.${camera.id}.zoom", "Câmera ${camera.id}: percorrendo o zoom", ZOOM_ESTIMATE_MS, ZOOM_HARD_TIMEOUT_MS) {
                withCamera(camera.id) { multiLens.zoomSweep(it, camera) }
            }
            if (outcome is StepOutcome.Done) zoom = outcome.value
        }

        return isp.copy(video = video, tenBit = tenBit, physicalStreams = physical, lensPairs = pairs, zoomSteps = zoom) to extra
    }

    /** Teste que falhou porque a câmera caiu não pode virar "este aparelho não faz". */
    private fun CameraTests.failuresAsDown(): CameraTests {
        fun IspTest.down() = if (status == TestStatus.FALHOU) IspTest(TestStatus.CAMERA_CAIU, detail = "A câmera do sistema caiu durante este teste.") else this
        return copy(
            tonemapCurve = tonemapCurve.down(),
            tonemapGamma = tonemapGamma.down(),
            edgeOff = edgeOff.down(),
            noiseReductionOff = noiseReductionOff.down(),
            manualWhiteBalance = manualWhiteBalance.down(),
            manualExposure = manualExposure.down(),
            manualIso = manualIso.down(),
        )
    }

    private fun failedIsp(message: String): IspTest =
        if (lastStepBroughtItDown) {
            IspTest(TestStatus.CAMERA_CAIU, detail = "A câmera do sistema caiu durante este teste.")
        } else {
            IspTest(TestStatus.FALHOU, detail = message)
        }

    private fun allIsp(test: IspTest) = CameraTests(
        tonemapCurve = test,
        tonemapGamma = test,
        edgeOff = test,
        noiseReductionOff = test,
        manualWhiteBalance = test,
        manualExposure = test,
        manualIso = test,
    )

    private suspend fun runCombo(camera: CameraFacts, combo: VideoCombo, timeLeft: Long): VideoTest {
        fun skipped(status: TestStatus, reason: String) =
            VideoTest(combo.label, combo.width, combo.height, combo.fps, combo.mode.name, status, detail = reason, route = combo.route.name)
        if (timeLeft < VideoCombos.COMBO_ESTIMATE_MS) {
            return skipped(TestStatus.PULADO_TEMPO, "Pulado para a sonda terminar em menos de 3 minutos.")
        }
        val outcome = cameraStep(
            id = "camera.${camera.id}.video.${combo.label}",
            title = "Câmera ${camera.id}: gravando ${combo.label} por 3 s",
            estimateMs = VideoCombos.COMBO_ESTIMATE_MS,
            hardTimeoutMs = VIDEO_HARD_TIMEOUT_MS,
        ) {
            withCamera(camera.id) { videoTests.run(it, combo) }
        }
        val result = when (outcome) {
            is StepOutcome.Done -> outcome.value
            is StepOutcome.Skipped -> skipped(outcome.status, outcome.reason)
            is StepOutcome.Failed -> skipped(TestStatus.FALHOU, outcome.message)
        }
        return if (lastStepBroughtItDown) {
            result.copy(status = TestStatus.CAMERA_CAIU, detail = "A câmera do sistema caiu durante este teste. ${result.detail}".trim())
        } else {
            result
        }
    }

    private suspend fun runTenBit(camera: CameraFacts): IspTest {
        if (Build.VERSION.SDK_INT < 33) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "Perfis de faixa dinâmica exigem Android 13 (API ${Build.VERSION.SDK_INT} neste aparelho).")
        }
        if ("HLG10" !in camera.dynamicRangeProfiles) {
            return IspTest(TestStatus.NAO_SUPORTADO, detail = "A câmera não anuncia HLG10.")
        }
        val outcome = cameraStep("camera.${camera.id}.10bits", "Câmera ${camera.id}: testando 10 bits", TEN_BIT_ESTIMATE_MS, TEN_BIT_HARD_TIMEOUT_MS) {
            withCamera(camera.id) { ispTests.tenBitTest(it, camera) }
        }
        return when (outcome) {
            is StepOutcome.Done -> outcome.value
            is StepOutcome.Skipped -> IspTest(outcome.status, detail = outcome.reason)
            is StepOutcome.Failed -> failedIsp(outcome.message)
        }
    }

    /** Duas lentes ao mesmo tempo: com a saída de foto junto e, se não der, sem ela. */
    private suspend fun runPair(camera: CameraFacts, physicalId: String): LensPairTest {
        var last = LensPairTest(physicalId, TestStatus.NAO_EXECUTADO)
        for (photo in listOf(true, false)) {
            val outcome = cameraStep(
                "camera.${camera.id}.dupla.$physicalId.$photo",
                "Câmera ${camera.id}: duas lentes ao mesmo tempo ($physicalId)",
                PAIR_ESTIMATE_MS,
                PAIR_HARD_TIMEOUT_MS,
            ) {
                withCamera(camera.id) { multiLens.pair(it, physicalId, photo) }
            }
            last = when (outcome) {
                is StepOutcome.Done -> outcome.value
                is StepOutcome.Skipped -> LensPairTest(physicalId, outcome.status, withPhoto = photo, detail = outcome.reason)
                is StepOutcome.Failed -> LensPairTest(physicalId, if (lastStepBroughtItDown) TestStatus.CAMERA_CAIU else TestStatus.FALHOU, withPhoto = photo, detail = outcome.message)
            }
            if (last.status == TestStatus.OK || last.status == TestStatus.CAMERA_CAIU) return last
        }
        return last
    }

    private suspend fun runPhysical(camera: CameraFacts, physicalId: String): PhysicalStreamTest {
        val outcome = cameraStep(
            "camera.${camera.id}.fisica.$physicalId",
            "Câmera ${camera.id}: abrindo a lente física $physicalId",
            PHYSICAL_ESTIMATE_MS,
            PHYSICAL_HARD_TIMEOUT_MS,
        ) {
            withCamera(camera.id) { multiLens.physicalStream(it, physicalId) }
        }
        return when (outcome) {
            is StepOutcome.Done -> outcome.value
            is StepOutcome.Skipped -> PhysicalStreamTest(physicalId, outcome.status, detail = outcome.reason)
            is StepOutcome.Failed -> PhysicalStreamTest(
                physicalId,
                if (lastStepBroughtItDown) TestStatus.CAMERA_CAIU else TestStatus.FALHOU,
                detail = outcome.message,
            )
        }
    }

    private suspend fun <T> withCamera(id: String, block: suspend (OpenCamera) -> T): T {
        // Logo depois de uma queda, ou de fechar a mesma câmera, o aparelho pode recusar uma vez.
        val open = try {
            rig.open(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            delay(OPEN_RETRY_MS)
            rig.open(id)
        }
        try {
            return block(open)
        } finally {
            open.closeAndWait()
        }
    }

    private companion object {
        const val ISP_ESTIMATE_MS = 8_000L
        const val ISP_HARD_TIMEOUT_MS = 30_000L
        const val VIDEO_HARD_TIMEOUT_MS = 16_000L
        const val TEN_BIT_ESTIMATE_MS = 2_000L
        const val TEN_BIT_HARD_TIMEOUT_MS = 12_000L
        const val PHYSICAL_ESTIMATE_MS = 1_500L
        const val PAIR_ESTIMATE_MS = 4_000L
        const val PAIR_HARD_TIMEOUT_MS = 12_000L
        const val PHYSICAL_HARD_TIMEOUT_MS = 10_000L
        const val ZOOM_ESTIMATE_MS = 3_500L
        const val ZOOM_HARD_TIMEOUT_MS = 15_000L

        /** Tempo guardado para o diagnóstico de 30 fps, o teste de codificação e a alta velocidade. */
        const val LATER_PHASES_RESERVE_MS = 72_000L
        const val RECOVERY_MS = 25_000L
        const val RECOVERY_POLL_MS = 500L
        const val AFTER_RECOVERY_MS = 2_000L
        const val OPEN_RETRY_MS = 1_500L
    }
}
