package com.fgcine.feature.video

import com.fgcine.core.camera.CaptureInfo
import com.fgcine.core.encoder.VideoClock
import com.fgcine.core.pipeline.TimelinePoint
import com.fgcine.core.thermal.DeviceVitals
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Monta o arquivo de medidas que acompanha cada clipe. */
internal object ClipMetadata {
    fun write(
        result: ClipResult,
        integrity: ClipIntegrityResult?,
        info: CaptureInfo,
        codecName: String,
        usedBitrateBps: Int,
        videoBytes: Long,
        colorTagged: Boolean,
        outputFormat: String,
        mic: String,
        micAtEnd: String?,
        micChanges: List<String>,
        audioBlocks: Int,
        lostAudioBlocks: Int,
        spans: VideoClock.Spans?,
        audioShiftUs: Long,
        pausedSeconds: Double,
        start: DeviceVitals,
        end: DeviceVitals,
        startMs: Long,
        markers: List<Pair<Double, String>>,
        timeline: List<TimelinePoint>,
        diskBacklogBytes: Long,
    ): String {
        val plan = result.plan
        return buildJsonObject {
            put("arquivo", result.name)
            put("camera", plan.cameraId)
            put("lente_mm", info.focalLengthMm?.toDouble())
            put("lente_ativa", info.activeLens)
            put("iso", info.iso)
            put("obturador_ms", info.exposureNs?.let { it / 1_000_000.0 })
            put("largura", plan.width)
            put("altura", plan.height)
            put("rotacao", plan.rotationDegrees)
            put("fps_pedido", plan.fps)
            put("fps_da_camera", plan.cameraFps)
            put("caminho", plan.route.name.lowercase())
            put("pedido_do_fabricante", plan.recipe)
            put("camera_lenta", plan.playbackFactor)
            put("time_lapse_intervalo_s", plan.lapseIntervalNs / 1e9)
            put("imagem", integrity?.verdict?.label ?: "não conferida")
            put("perfil_de_cor", if (plan.flat) "FG Flat (desfazer com Documents/FGCine/LUTs/FG-Flat-para-Rec709.cube)" else "normal")
            put("conferencia", buildJsonArray {
                integrity?.checks?.forEach { check ->
                    add(buildJsonObject {
                        put("ms", check.atMs)
                        put("resultado", check.verdict.label)
                        put("correlacao", check.correlation)
                        put("detalhe_camera", check.referenceSpread)
                        put("detalhe_arquivo", check.decodedSpread)
                    })
                }
            })
            put("fps_real_medio", result.averageFps)
            put("quadros", result.frames)
            put("quadros_no_arquivo", result.fileFrames)
            put("saltos", result.gaps)
            put("duracao_s", result.durationSeconds)
            put("pausas_s", pausedSeconds)
            put("codec", codecName)
            put("mime", plan.mime)
            put("taxa_pedida_bps", plan.bitrateBps)
            put("taxa_usada_bps", usedBitrateBps)
            put("taxa_real_bps", if (result.durationSeconds > 0) videoBytes * 8 / result.durationSeconds else 0.0)
            put("gop_s", plan.gopSeconds)
            put("marcas_de_cor", colorTagged)
            put("formato_de_saida", outputFormat)
            put("maior_espera_do_disco_mb", diskBacklogBytes / 1e6)
            put("audio", plan.withAudio)
            put("audio_kbps", plan.audioKbps)
            put("microfone", mic)
            put("microfone_no_fim", micAtEnd)
            put("trocas_de_microfone", buildJsonArray { micChanges.forEach { add(JsonPrimitive(it)) } })
            put("audio_amostras", audioBlocks)
            put("audio_blocos_perdidos", lostAudioBlocks)
            if (spans != null && plan.timeIsReal) {
                put("sincronia", buildJsonObject {
                    put("imagem_s", spans.videoUs / 1e6)
                    put("carimbos_s", spans.stampUs / 1e6)
                    put("tempo_real_s", spans.wallUs / 1e6)
                    put("som_comeca_s", if (spans.audioFirstUs >= 0) spans.audioFirstUs / 1e6 else null)
                    put("som_termina_s", if (spans.audioEndUs >= 0) spans.audioEndUs / 1e6 else null)
                    put("ajuste_do_relogio_do_som_ms", audioShiftUs / 1e3)
                    put("aviso", result.syncProblem)
                })
            }
            put("termico_inicio", start.thermalStatus)
            put("termico_fim", end.thermalStatus)
            put("bateria_inicio", start.batteryPercent)
            put("bateria_fim", end.batteryPercent)
            put("temperatura_inicio_c", start.batteryTempC)
            put("temperatura_fim_c", end.batteryTempC)
            put("inicio_ms", startMs)
            put("marcadores", buildJsonArray {
                markers.forEach { (second, label) ->
                    add(buildJsonObject {
                        put("s", second)
                        put("tipo", label)
                    })
                }
            })
            put("linha_do_tempo", buildJsonArray {
                timeline.forEach { point ->
                    add(buildJsonObject {
                        put("s", point.seconds)
                        put("quadros", point.frames)
                        put("fps", point.fps)
                        put("termico", point.thermalStatus)
                        put("temperatura_c", point.batteryTempC)
                    })
                }
            })
            put("mudancas_de_taxa", buildJsonArray {
                result.rateChanges.forEach { change ->
                    add(buildJsonObject {
                        put("s", change.atSeconds)
                        put("de_fps", change.fromFps)
                        put("para_fps", change.toFps)
                    })
                }
            })
            put("problema", result.problem)
        }.toString()
    }
}
