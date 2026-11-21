package com.fgcine.feature.video

import android.content.Context
import android.net.Uri
import com.fgcine.core.audio.AudioCapture
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.MicKind
import com.fgcine.core.audio.MicRoute
import com.fgcine.core.audio.MicRouter
import com.fgcine.core.camera.CaptureInfo
import com.fgcine.core.capabilities.options.VideoSettings
import com.fgcine.core.encoder.AudioEncoder
import com.fgcine.core.encoder.ClipMuxer
import com.fgcine.core.encoder.VideoEncoder
import com.fgcine.core.encoder.VideoClock
import com.fgcine.core.encoder.VideoEncoderConfig
import com.fgcine.core.pipeline.FrameRateMeter
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.RateChange
import com.fgcine.core.pipeline.RateTimeline
import com.fgcine.core.storage.ClipHandle
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.thermal.DeviceVitals
import com.fgcine.core.thermal.VitalsReader
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** O resultado de uma gravação, com o que foi medido de verdade. */
data class ClipResult(
    val uri: Uri?,
    val name: String,
    val saved: Boolean,
    val frames: Int,
    val averageFps: Double,
    val gaps: Int,
    val durationSeconds: Double,
    val problem: String?,
    val rateChanges: List<RateChange> = emptyList(),
    val endThermalStatus: Int = 0,
    /** Miniaturas do que a câmera viu, para conferir o arquivo depois. */
    val references: List<ClipReference> = emptyList(),
    /** Os recursos de gravação usados, para aprovar ou reprovar o caminho. */
    val features: Set<RouteFeature> = emptySet(),
    /** Escreve o arquivo de metadados, já com a conferência da imagem. Chamado uma vez, depois dela. */
    val writeMetadata: (ClipIntegrityResult?) -> Unit = {},
    /** Quadros que entraram de fato no arquivo (contados ao gravar o MP4); -1 se não medido. */
    val fileFrames: Int = -1,
    /** O aviso da conferência de sincronia (som e imagem, e imagem contra o relógio); nulo se está certo. */
    val syncProblem: String? = null,
) {
    /**
     * Quadros que a câmera entregou mas não entraram no arquivo (o codificador não acompanhou). Uma folga
     * de 1% (mínimo 2) cobre os quadros que chegam no instante de parar.
     */
    val lostFrames: Int
        get() = if (fileFrames < 0) 0 else (frames - fileFrames).takeIf { it > maxOf(LOST_TOLERANCE, frames / 100) } ?: 0

    private companion object {
        const val LOST_TOLERANCE = 2
    }
}

/** Uma gravação: do codificador ao arquivo publicado. */
internal class ClipRecorder(
    context: Context,
    private val store: ClipStore,
    private val pipeline: GlVideoPipeline,
    private val settings: VideoSettings,
    private val bitrateBps: Int,
    private val baseName: String,
    private val project: String,
    private val rotationDegrees: Int,
    private val withAudio: Boolean,
    private val sensorClockIsBootTime: Boolean,
    private val cameraId: String,
    private val direct: Boolean,
    private val features: Set<RouteFeature>,
    private var mic: MicRoute?,
    private val audioHub: AudioHub,
    private val sensorTimestamps: () -> LongArray,
    private val captureInfo: () -> CaptureInfo,
) {
    private val vitals = VitalsReader(context)
    private val meter = FrameRateMeter()
    private lateinit var clip: ClipHandle
    private lateinit var muxer: ClipMuxer
    private lateinit var video: VideoEncoder
    private var audioEncoder: AudioEncoder? = null
    private var audioAttached = false
    private val markers = ArrayList<Pair<Double, String>>()
    private lateinit var startVitals: DeviceVitals
    private var audioProblem: String? = null
    private var startMs = 0L
    private var startedAtNs = 0L
    private val micChanges = ArrayList<String>()
    private var routedAtEnd: MicKind? = null
    private val references = ArrayList<ClipReference>()
    private val timeline = RateTimeline()
    private var syncSpans: VideoClock.Spans? = null
    private val audioFlowing = CountDownLatch(1)

    /** O carimbo do primeiro bloco de som desta gravação, no relógio do sensor; 0 sem som. */
    @Volatile private var firstAudioPtsUs = 0L
    @Volatile private var firstFrameAtNs = 0L
    @Volatile private var lastFrameAtNs = 0L
    @Volatile private var firstFrameStampNs = 0L
    @Volatile private var lastFrameStampNs = 0L
    private val sampler = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "fg-linha-do-tempo").apply { isDaemon = true } }

    val recentFps: Double get() = meter.recentFps()
    val elapsedNs: Long get() = meter.durationNs
    val gaps: Int get() = meter.gaps
    val frames: Int get() = meter.frames

    /** Troca de microfone no meio da tomada. A gravação segue, e o arquivo de metadados registra o momento. */
    fun switchMic(next: MicRoute) {
        mic = next
        audioHub.switchTo(next)
        val second = (System.nanoTime() - startedAtNs) / 1_000_000_000
        synchronized(micChanges) { micChanges += "$second s: ${MicSelector.describe(next.input)}" }
    }

    /** Para o caminho direto: a superfície que a câmera deve alimentar. */
    val encoderSurface get() = video.inputSurface
    val peakLeft: Float get() = if (audioAttached) audioHub.peakLeft else 0f
    val peakRight: Float get() = if (audioAttached) audioHub.peakRight else 0f

    /** Marca um momento do clipe (retomada, seção, improviso), para a edição achar depois. */
    fun addMarker(label: String) {
        val seconds = meter.durationNs / 1_000_000_000.0
        synchronized(markers) { markers += seconds to label }
    }

    /** Falha que aconteceu durante a gravação, para avisar na hora. */
    val runtimeProblem: String? get() = video.error ?: muxer.error ?: audioEncoder?.error ?: (if (audioAttached) audioHub.error else null)

    fun start() {
        val began = System.nanoTime()
        startVitals = vitals.read()
        clip = store.create(baseName, project, private = settings.privateCapture)
        try {
            // Só no caminho direto o carimbo da imagem pode vir em outro relógio: pela GPU é o app que carimba.
            muxer = ClipMuxer(clip.file.fileDescriptor, rotationDegrees, hasAudio = withAudio, audioShiftFor = if (direct) ::audioShiftFor else null)
            video = VideoEncoder(
                VideoEncoderConfig(settings.mime, settings.width, settings.height, settings.fps, bitrateBps, settings.gopSeconds),
                muxer,
                if (direct) { timestamp -> onFrame(timestamp) } else null,
            )
            video.start()
            if (withAudio) {
                startAudio()
                // O som precisa estar chegando antes do primeiro quadro: assim o arquivo começa com som e imagem
                // juntos de verdade, sem depender de o programa que abre o vídeo respeitar um "começo atrasado"
                // da trilha de som (muitos editores ignoram, e a fala sairia fora do lugar).
                val waited = System.nanoTime()
                val flowing = audioFlowing.await(AUDIO_LEAD_MS, TimeUnit.MILLISECONDS)
                android.util.Log.i("FGCine", "som ${if (flowing) "chegando" else "NAO chegou"} ${(System.nanoTime() - waited) / 1_000_000} ms depois de pedido")
            }
            if (!direct) pipeline.setEncoder(video.inputSurface, settings.width, settings.height, notBeforeNs = firstFrameNotBeforeNs()) { onFrame(it) }
            startMs = (System.nanoTime() - began) / 1_000_000
            val startedAt = System.nanoTime()
            startedAtNs = startedAt
            sampler.schedule({ reference() }, FIRST_REFERENCE_MS, TimeUnit.MILLISECONDS)
            sampler.scheduleWithFixedDelay({ reference() }, REFERENCE_EVERY_S, REFERENCE_EVERY_S, TimeUnit.SECONDS)
            sampler.scheduleWithFixedDelay({
                runCatching {
                    val now = vitals.read()
                    val seconds = ((System.nanoTime() - startedAt) / 1_000_000_000).toInt()
                    synchronized(timeline) { timeline.add(seconds, meter.frames, now.thermalStatus, now.batteryTempC) }
                }
            }, TIMELINE_SECONDS, TIMELINE_SECONDS, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            cleanUp()
            store.discard(clip)
            throw t
        }
    }

    /** Pede uma miniatura do próximo quadro e guarda com o instante dele no arquivo. */
    private fun reference(done: CountDownLatch? = null) {
        if (synchronized(references) { references.size } >= MAX_REFERENCES) {
            done?.countDown()
            return
        }
        pipeline.requestThumbnail { thumbnail ->
            val first = muxer.firstVideoPtsUs
            if (first >= 0) {
                val at = thumbnail.timestampNs / 1_000 - first
                if (at >= 0) synchronized(references) { references += ClipReference(at, thumbnail) }
            }
            done?.countDown()
        }
    }

    /**
     * O arquivo começa no primeiro quadro captado depois de o som começar: os quadros que já estavam a
     * caminho são de antes. Nunca espera um instante que ainda não chegou (um carimbo de som errado não pode
     * segurar a gravação), e só vale quando o relógio do sensor é o do sistema, que dá para comparar.
     */
    private fun firstFrameNotBeforeNs(): Long {
        val audio = firstAudioPtsUs
        if (!withAudio || audio <= 0L || !sensorClockIsBootTime) return 0L
        return minOf(audio * 1_000, android.os.SystemClock.elapsedRealtimeNanos())
    }

    /**
     * Cada quadro da gravação: pela GPU, no instante em que vai para o codificador; no caminho direto, quando
     * sai dele. Guarda o carimbo e a hora de verdade do primeiro e do último, para conferir um contra o outro.
     */
    private fun onFrame(timestampNs: Long) {
        val now = System.nanoTime()
        if (firstFrameAtNs == 0L) {
            firstFrameAtNs = now
            firstFrameStampNs = timestampNs
        }
        lastFrameAtNs = now
        lastFrameStampNs = timestampNs
        meter.add(timestampNs, settings.fps)
    }

    /** Descobre em que relógio chegou o primeiro quadro e quanto o som precisa andar para acompanhar. */
    private fun audioShiftFor(firstVideoPtsUs: Long): Long {
        var tightest = Long.MAX_VALUE
        var bootMinusMono = 0L
        var boot = 0L
        repeat(5) {
            val before = System.nanoTime()
            val now = android.os.SystemClock.elapsedRealtimeNanos()
            val after = System.nanoTime()
            if (after - before < tightest) {
                tightest = after - before
                bootMinusMono = now - (before + after) / 2
                boot = now
            }
        }
        val shift = VideoClock.audioShiftUs(firstVideoPtsUs, runCatching { sensorTimestamps() }.getOrDefault(LongArray(0)), bootMinusMono, boot, sensorClockIsBootTime)
        android.util.Log.i("FGCine", "relogio da imagem no caminho direto: som ajustado em ${shift / 1000} ms (diferenca entre os relogios: ${bootMinusMono / 1_000_000} ms)")
        return shift
    }

    private fun startAudio() {
        val encoder = AudioEncoder(AudioCapture.SAMPLE_RATE, AudioCapture.CHANNELS, settings.audioKbps * 1_000, muxer)
        audioEncoder = encoder
        // A captura é dividida com o teleprompter: se ele já estava ouvindo, o som do vídeo começa na hora.
        if (!audioHub.running) mic?.let { audioHub.route = it } else mic?.let { audioHub.switchTo(it) }
        audioHub.attach(HUB_KEY, sensorClockIsBootTime) { samples, count, pts ->
            if (audioFlowing.count > 0L) {
                firstAudioPtsUs = pts
                audioFlowing.countDown()
            }
            encoder.encode(samples, count, pts)
        }
        audioAttached = true
    }

    fun stop(): ClipResult {
        // Uma miniatura do último instante, antes de a câmera parar de alimentar o codificador.
        val last = CountDownLatch(1)
        runCatching { reference(last) }.onFailure { last.countDown() }
        last.await(LAST_REFERENCE_WAIT_MS, TimeUnit.MILLISECONDS)
        sampler.shutdownNow()
        routedAtEnd = (if (audioAttached) audioHub.routedDevice else null)?.let { MicRouter.kindOf(it.type) }
        runCatching { pipeline.setEncoder(null, 0, 0, onFrame = null) }
        // O som para junto com a imagem: se ficasse ligado enquanto o codificador esvazia, o arquivo
        // terminaria com som sobrando depois do último quadro.
        detachAudio()
        video.finish()
        audioEncoder?.finish()
        val ok = muxer.stop()
        val problem = video.error ?: muxer.error ?: audioEncoder?.error ?: audioProblem
        val endVitals = vitals.read()
        cleanUp()
        val uri = if (ok) {
            runCatching { store.publish(clip) }.getOrNull()
        } else {
            store.discard(clip)
            null
        }
        val spans = VideoClock.Spans(
            videoUs = muxer.videoDurationUs,
            stampUs = (lastFrameStampNs - firstFrameStampNs) / 1_000,
            wallUs = (lastFrameAtNs - firstFrameAtNs) / 1_000,
            audioFirstUs = muxer.firstAudioPtsUs,
            audioEndUs = if (muxer.lastAudioPtsUs >= 0) muxer.lastAudioPtsUs + AAC_FRAME_US else -1,
            hasAudio = withAudio,
        )
        val syncProblem = if (ok) VideoClock.problem(spans) else null
        android.util.Log.i(
            "FGCine",
            "clipe ${clip.displayName}: imagem ${spans.videoUs / 1000} ms (carimbos ${spans.stampUs / 1000} ms em ${spans.wallUs / 1000} ms de relogio), som de ${spans.audioFirstUs / 1000} a ${spans.audioEndUs / 1000} ms, " +
                "quadros ${meter.frames}/${muxer.videoSamples}, saltos ${meter.gaps}, caminho ${if (direct) "direto" else "gpu"}${syncProblem?.let { " | $it" }.orEmpty()}",
        )
        syncSpans = spans
        val result = ClipResult(
            syncProblem = syncProblem,
            uri = uri,
            name = clip.displayName,
            saved = uri != null,
            frames = meter.frames,
            averageFps = meter.averageFps(),
            gaps = meter.gaps,
            durationSeconds = meter.durationNs / 1_000_000_000.0,
            problem = problem ?: if (ok) null else "O arquivo não pôde ser fechado.",
            rateChanges = synchronized(timeline) { timeline.rateChanges() },
            endThermalStatus = endVitals.thermalStatus,
            references = synchronized(references) { references.toList() },
            features = features,
            fileFrames = muxer.videoSamples,
        )
        return result.copy(
            writeMetadata = { integrity ->
                if (uri != null) runCatching { store.writeMetadata(baseName, project, metadata(result, endVitals, integrity).toString(), clip.privateTarget) }
            },
        )
    }

    private fun cleanUp() {
        sampler.shutdownNow()
        detachAudio()
        runCatching { audioEncoder?.release() }
        if (::video.isInitialized) runCatching { video.release() }
    }

    private fun detachAudio() {
        if (audioAttached) runCatching { audioHub.detach(HUB_KEY) }
        audioAttached = false
    }

    private companion object {
        const val HUB_KEY = "gravacao"

        /** Um bloco de som AAC: 1024 amostras a 48 kHz. */
        const val AAC_FRAME_US = 21_333L

        /** Quanto esperar o microfone começar a entregar som antes de soltar a imagem para o arquivo. */
        const val AUDIO_LEAD_MS = 800L
        const val TIMELINE_SECONDS = 15L
        const val FIRST_REFERENCE_MS = 1_500L
        const val REFERENCE_EVERY_S = 120L
        const val MAX_REFERENCES = 6
        const val LAST_REFERENCE_WAIT_MS = 400L
    }

    /** O arquivo .json do clipe (seção 21.1). É também o que permite conferir um teste longo no PC. */
    private fun metadata(result: ClipResult, end: DeviceVitals, integrity: ClipIntegrityResult?): JsonObject {
        val info = captureInfo()
        val format = muxer.videoFormat
        return buildJsonObject {
            put("arquivo", result.name)
            put("camera", cameraId)
            put("lente_mm", info.focalLengthMm?.toDouble())
            put("lente_ativa", info.activeLens)
            put("iso", info.iso)
            put("obturador_ms", info.exposureNs?.let { it / 1_000_000.0 })
            put("largura", settings.width)
            put("altura", settings.height)
            put("rotacao", rotationDegrees)
            put("fps_pedido", settings.fps)
            put("caminho", if (direct) "direto" else "gpu")
            put("recursos", buildJsonArray { features.forEach { add(JsonPrimitive(it.key)) } })
            put("imagem", integrity?.verdict?.label ?: "não conferida")
            put("perfil_de_cor", if (settings.logVideo && !direct) "FG Flat (desfazer com Documents/FGCine/LUTs/FG-Flat-para-Rec709.cube)" else "normal")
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
            put("manter_taxa", settings.keepRateWhenHot)
            put("fps_real_medio", result.averageFps)
            put("quadros", result.frames)
            put("quadros_no_arquivo", result.fileFrames)
            put("saltos", result.gaps)
            put("duracao_s", result.durationSeconds)
            put("codec", video.codecName)
            put("mime", settings.mime)
            put("taxa_pedida_bps", bitrateBps)
            put("taxa_usada_bps", video.bitrateBps)
            put("taxa_real_bps", if (result.durationSeconds > 0) (muxer.videoBytes * 8 / result.durationSeconds) else 0.0)
            put("gop_s", settings.gopSeconds)
            put("marcas_de_cor", video.colorTagged)
            put("formato_de_saida", format?.toString().orEmpty())
            put("audio", withAudio)
            put("audio_kbps", settings.audioKbps)
            put("microfone", MicSelector.describe(mic?.input))
            put("microfone_no_fim", routedAtEnd?.label)
            put("trocas_de_microfone", buildJsonArray {
                synchronized(micChanges) { micChanges.toList() }.forEach { add(JsonPrimitive(it)) }
            })
            put("audio_amostras", muxer.audioSamples)
            put("audio_blocos_perdidos", audioEncoder?.droppedBlocks ?: 0)
            syncSpans?.let { spans ->
                put("sincronia", buildJsonObject {
                    put("imagem_s", spans.videoUs / 1_000_000.0)
                    put("carimbos_s", spans.stampUs / 1_000_000.0)
                    put("tempo_real_s", spans.wallUs / 1_000_000.0)
                    put("som_comeca_s", if (spans.audioFirstUs >= 0) spans.audioFirstUs / 1_000_000.0 else null)
                    put("som_termina_s", if (spans.audioEndUs >= 0) spans.audioEndUs / 1_000_000.0 else null)
                    put("ajuste_do_relogio_do_som_ms", muxer.audioShiftUs / 1_000.0)
                    put("aviso", result.syncProblem)
                })
            }
            put("termico_inicio", startVitals.thermalStatus)
            put("termico_fim", end.thermalStatus)
            put("bateria_inicio", startVitals.batteryPercent)
            put("bateria_fim", end.batteryPercent)
            put("temperatura_inicio_c", startVitals.batteryTempC)
            put("temperatura_fim_c", end.batteryTempC)
            put("inicio_ms", startMs)
            put("marcadores", buildJsonArray {
                synchronized(markers) { markers.toList() }.forEach { (s, label) ->
                    add(buildJsonObject {
                        put("s", s)
                        put("tipo", label)
                    })
                }
            })
            put("linha_do_tempo", buildJsonArray {
                synchronized(timeline) { timeline.points }.forEach { point ->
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
        }
    }
}
