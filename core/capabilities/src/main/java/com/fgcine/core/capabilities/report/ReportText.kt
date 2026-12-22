package com.fgcine.core.capabilities.report

import com.fgcine.core.capabilities.model.CameraFacts
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.FeatureLevel
import com.fgcine.core.capabilities.model.FeatureVerdict
import com.fgcine.core.capabilities.model.IspTest
import com.fgcine.core.capabilities.model.TestStatus
import com.fgcine.core.capabilities.model.VideoTest
import com.fgcine.core.capabilities.model.label
import com.fgcine.core.capabilities.probe.ProbeJournal
import java.util.Locale

/** Resumo legível em português. A lista de recursos no final é o que decide as próximas fases. */
object ReportText {

    fun build(
        profile: DeviceProfile,
        verdicts: List<FeatureVerdict>,
        skippedByCrash: Set<String> = emptySet(),
        interruptedStep: String? = null,
    ): String = buildString {
        val s = profile.system
        appendLine("FG Cine — Relatório da sonda de capacidades")
        appendLine("Gerado em: ${profile.generatedAtIso}")
        appendLine("Duração: ${"%.0f".format(Locale.ROOT, profile.durationMs / 1000.0)} s")
        appendLine()
        if (interruptedStep != null) {
            if (interruptedStep == ProbeJournal.BETWEEN_STEPS) {
                appendLine("ATENÇÃO: a execução anterior não chegou ao fim.")
            } else {
                appendLine("ATENÇÃO: a execução anterior parou durante \"$interruptedStep\".")
            }
        }
        if (skippedByCrash.isNotEmpty()) {
            appendLine("Testes pulados porque derrubaram o app antes: ${skippedByCrash.joinToString()}")
        }
        if (interruptedStep != null || skippedByCrash.isNotEmpty()) appendLine()

        if (profile.cameraServiceDrops.isNotEmpty()) {
            appendLine("ATENÇÃO: a câmera do sistema caiu durante a sonda.")
            for (drop in profile.cameraServiceDrops) {
                val result = if (drop.recovered) "voltou em ${drop.waitedMs / 1000} s" else "não voltou em ${drop.waitedMs / 1000} s"
                val reason = if (drop.reason.isBlank()) "" else " (${drop.reason})"
                appendLine("  Em \"${drop.afterTest}\"$reason: $result.")
            }
            appendLine("  O que não deu para medir aparece como \"a câmera do sistema caiu\", não como falta de suporte.")
            appendLine()
        }

        appendLine("== APARELHO ==")
        appendLine("${s.manufacturer} ${s.model} (${s.device})")
        append("Android ${s.androidRelease}, API ${s.sdkInt}, patch ${s.securityPatch}")
        s.emuiVersion?.let { append(", EMUI: $it") }
        s.harmonyVersion?.let { append(", HarmonyOS: $it") }
        appendLine()
        s.socModel?.let { appendLine("Processador: $it") }
        appendLine("GPU: ${s.glRenderer ?: "não identificada"} (${s.glVersion ?: "?"})")
        appendLine("Tela: ${s.displayWidth}x${s.displayHeight}, HDR: ${s.displayHdrTypes.ifEmpty { listOf("não") }.joinToString()}, recorte: ${s.cutoutRects.ifEmpty { listOf("não informado") }.joinToString()}")
        appendLine("Giroscópio: ${s.gyroscopeName ?: "não tem"}${s.gyroscopeMeasuredHz?.let { " a ${it.toInt()} Hz medidos" }.orEmpty()}")
        appendLine("Serviços: HMS ${yesNo(s.hmsCorePresent)}, Google ${yesNo(s.googleServicesPresent)}")
        appendLine("Motor de câmera da Huawei: pacotes ${s.huaweiCameraEnginePackages.ifEmpty { listOf("nenhum") }.joinToString()}; bibliotecas ${s.huaweiEngineLibraries.ifEmpty { listOf("nenhuma") }.joinToString()}; ${s.huaweiCameraEngineClasses.size} classes; modos ${s.huaweiEngineModes.ifEmpty { listOf("não lidos") }.joinToString()}")
        appendLine()

        appendLine("== CÂMERAS (${profile.cameras.size}) ==")
        if (!profile.cameraPermission) appendLine("Sem permissão de câmera: os testes ativos não rodaram.")
        for (camera in profile.cameras) appendCamera(camera)
        if (profile.hiddenOpenableIds.isNotEmpty()) appendLine("IDs fora da lista que abrem: ${profile.hiddenOpenableIds.joinToString()}")
        if (profile.concurrentCameraSets.isNotEmpty()) appendLine("Câmeras simultâneas: ${profile.concurrentCameraSets.joinToString { it.joinToString("+") }}")
        appendLine()

        appendLine("== CODIFICADORES ==")
        for (encoder in profile.encoders.filter { it.hardware }) {
            appendLine("${encoder.mime} ${encoder.name}: até ${encoder.maxWidth}x${encoder.maxHeight}, ${encoder.maxBitrateBps / 1_000_000} Mbps, ${encoder.maxInstances} instâncias; perfis ${encoder.profiles.joinToString()}; modos ${encoder.bitrateModes.joinToString()}")
        }
        val softwareCount = profile.encoders.count { !it.hardware }
        if (softwareCount > 0) appendLine("Mais $softwareCount por software (detalhes no JSON).")
        appendLine()

        appendLine("== TESTE REAL DE CODIFICAÇÃO ==")
        for (result in profile.stress) {
            appendLine("${result.label}: ${statusName(result.status)}. ${result.detail}")
            if (result.batteryTempBeforeC != null && result.batteryTempAfterC != null) {
                appendLine("  Bateria ${result.batteryTempBeforeC} °C → ${result.batteryTempAfterC} °C; estado térmico ${result.thermalStatusBefore} → ${result.thermalStatusAfter}")
            }
        }
        appendLine()

        appendLine("== ÁUDIO ==")
        val audio = profile.audio
        if (!audio.permissionGranted) appendLine("Sem permissão de microfone: as capturas não rodaram.")
        appendLine("Entradas: ${audio.inputDeviceTypes.joinToString()}")
        appendLine("Microfones: ${audio.microphones.joinToString { "${it.description} (${it.location}, ${it.directionality})" }.ifEmpty { "não informados" }}")
        appendLine("Áudio cru garantido pelo sistema: ${audio.unprocessedProperty?.let(::yesNo) ?: "não informado"}")
        for (capture in audio.captures) {
            val result = if (capture.opened) {
                "abriu, ${capture.bytesRead} bytes, pico ${capture.peak?.let { "%.3f".format(Locale.ROOT, it) } ?: "?"}"
            } else {
                "não abriu (${capture.error})"
            }
            appendLine("  ${capture.label}: $result")
        }
        appendLine()

        appendLine("== RECURSOS NESTE APARELHO ==")
        val counts = verdicts.groupingBy { it.level }.eachCount()
        appendLine("${FeatureLevel.DISPONIVEL.icon} ${counts[FeatureLevel.DISPONIVEL] ?: 0}   ${FeatureLevel.LIMITADO.icon} ${counts[FeatureLevel.LIMITADO] ?: 0}   ${FeatureLevel.INDISPONIVEL.icon} ${counts[FeatureLevel.INDISPONIVEL] ?: 0}")
        appendLine()
        for ((section, items) in verdicts.groupBy { it.section }.toSortedMap(compareBy { it.toIntOrNull() ?: 0 })) {
            appendLine("Seção $section")
            for (item in items) {
                val why = if (item.reason.isBlank()) "" else " — ${item.reason}"
                appendLine("  ${item.level.icon} ${item.name}: ${item.level.label}$why")
            }
            appendLine()
        }
    }

    private fun StringBuilder.appendCamera(camera: CameraFacts) {
        appendLine()
        val lens = camera.focalLengthsMm.joinToString { "%.1f mm".format(Locale.ROOT, it) }
        val aperture = camera.apertures.joinToString { "f/%.1f".format(Locale.ROOT, it) }
        appendLine("Câmera ${camera.id}${if (camera.listed) "" else " (fora da lista)"} — ${camera.facing}, nível ${camera.hardwareLevel}${if (camera.isLogical) ", lógica" else ""}")
        appendLine("  Lente: $lens $aperture${camera.horizontalFovDeg?.let { ", campo de visão %.0f°".format(Locale.ROOT, it) }.orEmpty()}")
        if (camera.physicalIds.isNotEmpty()) appendLine("  Lentes físicas: ${camera.physicalIds.joinToString()}")
        appendLine("  Capacidades: ${camera.capabilities.joinToString()}")
        if (camera.isoMin != null) appendLine("  ISO ${camera.isoMin}–${camera.isoMax}; exposição ${ms(camera.exposureMinNs)}–${ms(camera.exposureMaxNs)} ms")
        camera.zoomRatioMax?.let { appendLine("  Zoom ${camera.zoomRatioMin}× a $it×") }
        appendLine("  Taxas: ${camera.fpsRanges.joinToString()}")
        if (camera.highSpeed.isNotEmpty()) {
            appendLine("  Alta velocidade: ${camera.highSpeed.joinToString { "${it.width}x${it.height}@${it.fpsMax}" }}")
        }
        appendLine("  Vídeo: ${camera.videoSizes.take(10).joinToString()}")
        appendLine("  Faixa dinâmica: ${camera.dynamicRangeProfiles.ifEmpty { listOf("não informada") }.joinToString()}")
        appendLine("  Estabilização: OIS ${camera.opticalStabilization.joinToString()}; EIS ${camera.videoStabilization.joinToString()}")
        appendLine("  Tom: ${camera.tonemapModes.joinToString()}; nitidez: ${camera.edgeModes.joinToString()}; ruído: ${camera.noiseReductionModes.joinToString()}")
        if (camera.extensions.isNotEmpty()) appendLine("  Extensões oficiais: ${camera.extensions.joinToString()}")
        if (camera.vendorKeyCount > 0) appendLine("  Chaves de fabricante: ${camera.vendorKeyCount} (lista no JSON)")
        if (camera.tests.video.isNotEmpty()) appendLine("  Gravações de teste:")
        for (test in camera.tests.video) appendLine("    ${videoLine(test)}")
        appendIsp("Curva de tom", camera.tests.tonemapCurve)
        appendIsp("Gama", camera.tests.tonemapGamma)
        appendIsp("Nitidez desligada", camera.tests.edgeOff)
        appendIsp("Redução de ruído desligada", camera.tests.noiseReductionOff)
        appendIsp("Balanço de branco por matriz", camera.tests.manualWhiteBalance)
        appendIsp("Obturador manual", camera.tests.manualExposure)
        appendIsp("ISO manual", camera.tests.manualIso)
        appendIsp("10 bits (HLG)", camera.tests.tenBit)
        for (physical in camera.tests.physicalStreams) {
            appendLine("  Lente física ${physical.physicalId}: ${statusName(physical.status)} ${physical.detail}".trimEnd())
        }
        for (pair in camera.tests.lensPairs) {
            appendLine("  Principal e lente ${pair.physicalId} ao mesmo tempo${if (pair.withPhoto) ", com foto" else ""}: ${statusName(pair.status)} ${pair.fps.joinToString(" e ") { "%.0f".format(it) }} ${pair.detail}".trimEnd())
        }
        if (camera.tests.zoomSteps.isNotEmpty()) {
            appendLine("  Zoom → lente: ${camera.tests.zoomSteps.joinToString { "${it.ratio}×=${it.activePhysicalId ?: it.focalLengthMm ?: "?"}" }}")
        }
    }

    private fun StringBuilder.appendIsp(name: String, test: IspTest) {
        if (test.status == TestStatus.NAO_EXECUTADO) return
        val verdict = when {
            test.honored == true -> "funciona"
            test.status == TestStatus.OK && test.honored == false -> "o aparelho ignora"
            else -> statusName(test.status)
        }
        appendLine("  $name: $verdict. ${test.detail}".trimEnd())
    }

    private fun videoLine(test: VideoTest): String {
        val fps = test.captureFps?.let { "%.1f fps na câmera".format(Locale.ROOT, it) }
        val encoded = test.encodedFps?.let {
            "%.1f fps entregues (%d de %d quadros)".format(Locale.ROOT, it, test.encodedFrames, test.capturedFrames)
        }
        val sensor = listOfNotNull(
            test.medianFrameDurationMs?.let { "quadro %.1f ms".format(Locale.ROOT, it) },
            test.medianExposureMs?.let { "exposição %.1f ms".format(Locale.ROOT, it) },
            test.medianIso?.let { "ISO $it" },
            test.gpuDrawP95Ms?.let { "GPU %.1f ms".format(Locale.ROOT, it) },
            test.thermalStatus?.let { "térmico $it" },
        ).joinToString(", ").ifBlank { null }
        val parts = listOfNotNull(fps, encoded, sensor, test.codec, test.detail.ifBlank { null })
        return "${test.label}: ${statusName(test.status)}${if (parts.isEmpty()) "" else " — ${parts.joinToString(", ")}"}"
    }

    private fun statusName(status: TestStatus): String = status.label

    private fun yesNo(value: Boolean) = if (value) "sim" else "não"

    private fun ms(ns: Long?): String = ns?.let { "%.3f".format(Locale.ROOT, it / 1_000_000.0) } ?: "?"
}
