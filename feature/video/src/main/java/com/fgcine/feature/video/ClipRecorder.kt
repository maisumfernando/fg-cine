package com.fgcine.feature.video

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.fgcine.core.audio.AudioCapture
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.MicKind
import com.fgcine.core.audio.MicRoute
import com.fgcine.core.audio.MicRouter
import com.fgcine.core.camera.CaptureInfo
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.encoder.AudioEncoder
import com.fgcine.core.encoder.ClipMuxer
import com.fgcine.core.encoder.VideoClock
import com.fgcine.core.encoder.VideoEncoder
import com.fgcine.core.encoder.VideoEncoderConfig
import com.fgcine.core.pipeline.FrameRateMeter
import com.fgcine.core.pipeline.FrameSelector
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.RateChange
import com.fgcine.core.pipeline.RateTimeline
import com.fgcine.core.storage.ClipHandle
import com.fgcine.core.storage.ClipStore
import com.fgcine.core.thermal.DeviceVitals
import com.fgcine.core.thermal.VitalsReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * O que gravar e como.
 * @param fps a taxa que o arquivo guarda: a da câmera, na câmera lenta; a de tocar, no time-lapse.
 * @param cameraFps a taxa que a câmera entrega.
 * @param direct a câmera alimenta o codificador, sem passar pela GPU.
 * @param playbackFactor quantas vezes mais lento o vídeo toca (câmera lenta).
 * @param lapseIntervalNs de quanto em quanto tempo sai um quadro (time-lapse); zero não é time-lapse.
 */
data class ClipPlan(
    val cameraId: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val cameraFps: Int,
    val mime: String,
    val bitrateBps: Int,
    val gopSeconds: Double,
    val rotationDegrees: Int,
    val route: RouteKind,
    val recipe: String,
    val withAudio: Boolean,
    val audioKbps: Int,
    val baseName: String,
    val project: String,
    val private: Boolean,
    val flat: Boolean = false,
    val playbackFactor: Double = 1.0,
    val lapseIntervalNs: Long = 0L,
    /** A câmera não anuncia este formato: se a imagem sair estragada, ele sai da lista. */
    val beyondAnnounced: Boolean = false,
) {
    val direct: Boolean get() = route == RouteKind.DIRETO
    val lapse: Boolean get() = lapseIntervalNs > 0
    val slow: Boolean get() = playbackFactor > 1.0

    /** O tempo do arquivo não é o do relógio: som e conferência de sincronia não fazem sentido. */
    val timeIsReal: Boolean get() = !lapse && !slow
}

/** O resultado de uma gravação, com o que foi medido de verdade. */
data class ClipResult(
    val plan: ClipPlan,
    val uri: Uri?,
    val name: String,
    val saved: Boolean,
    val frames: Int,
    val averageFps: Double,
    val gaps: Int,
    /** Quanto o vídeo dura ao tocar. */
    val durationSeconds: Double,
    val problem: String?,
    val rateChanges: List<RateChange> = emptyList(),
    val endThermalStatus: Int = 0,
    /** Miniaturas do que a câmera viu, para conferir o arquivo depois. */
    val references: List<ClipReference> = emptyList(),
    /** Escreve o arquivo de metadados, já com a conferência da imagem. Chamado uma vez, depois dela. */
    val writeMetadata: (ClipIntegrityResult?) -> Unit = {},
    /** Quadros que entraram de fato no arquivo (contados ao gravar o MP4); -1 se não medido. */
    val fileFrames: Int = -1,
    /** O aviso da conferência de sincronia (som e imagem, e imagem contra o relógio); nulo se está certo. */
    val syncProblem: String? = null,
) {
    /**
     * Quadros que a câmera entregou mas não entraram no arquivo (o codificador não acompanhou). Uma folga de 1%
     * (mínimo 2) cobre os quadros que chegam no instante de parar.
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
    val plan: ClipPlan,
    /** O relógio em que a câmera carimba os quadros é o que conta o sono do aparelho. */
    val clockIsBootTime: Boolean,
    private var mic: MicRoute?,
    private val audioHub: AudioHub,
    /** A superfície que já está na sessão da câmera (caminho direto), se o aparelho aceita. */
    private val persistentInput: Surface?,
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
    @Volatile private var pausedAtNs = 0L
    @Volatile private var pausedTotalNs = 0L
    private val sampler = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "fg-linha-do-tempo").apply { isDaemon = true } }

    val paused: Boolean get() = pausedAtNs != 0L

    /** A taxa em que os quadros estão entrando no arquivo. */
    val recentFps: Double get() = meter.recentFps()
    val gaps: Int get() = meter.gaps

    /** Há quanto tempo grava, sem as pausas. */
    val elapsedNs: Long
        get() {
            if (startedAtNs == 0L) return 0L
            val now = if (paused) pausedAtNs else System.nanoTime()
            return (now - startedAtNs - pausedTotalNs).coerceAtLeast(0L)
        }

    /** Quanto o vídeo já dura ao tocar. */
    val fileDurationNs: Long get() = if (plan.lapse) meter.frames * 1_000_000_000L / plan.fps else (muxer.videoDurationUs * 1_000 * plan.playbackFactor).toLong()

    /** Troca de microfone no meio da tomada. A gravação segue, e o arquivo de metadados registra o momento. */
    fun switchMic(next: MicRoute) {
        mic = next
        audioHub.switchTo(next)
        synchronized(micChanges) { micChanges += "${elapsedNs / 1_000_000_000} s: ${MicSelector.describe(next.input)}" }
    }

    /** Para o caminho direto: a superfície que a câmera deve alimentar. */
    val encoderSurface: Surface get() = video.inputSurface

    /** Marca um momento do clipe (retomada, seção, improviso), para a edição achar depois. */
    fun addMarker(label: String) {
        synchronized(markers) { markers += elapsedNs / 1e9 to label }
    }

    /** Falha que aconteceu durante a gravação, para avisar na hora. */
    val runtimeProblem: String? get() = video.error ?: muxer.error ?: audioEncoder?.error ?: (if (audioAttached) audioHub.error else null)

    fun start() {
        val began = System.nanoTime()
        startVitals = vitals.read()
        clip = store.create(plan.baseName, plan.project, private = plan.private)
        try {
            muxer = ClipMuxer(
                clip.file.fileDescriptor, plan.width, plan.height, plan.rotationDegrees, plan.fps, hasAudio = plan.withAudio, speed = plan.playbackFactor,
                // Só no caminho direto o carimbo da imagem pode vir em outro relógio: pela GPU é o app que carimba.
                audioShiftFor = if (plan.direct) ::audioShiftFor else null,
            )
            video = VideoEncoder(
                VideoEncoderConfig(plan.mime, plan.width, plan.height, plan.fps, plan.bitrateBps, plan.gopSeconds),
                muxer,
                persistentInput,
                if (plan.direct) { timestamp -> onFrame(timestamp) } else null,
            )
            video.start()
            if (plan.withAudio) startAudio()
            if (!plan.direct) {
                pipeline.setEncoder(video.inputSurface, plan.width, plan.height, notBeforeNs = firstFrameNotBeforeNs(), frames = selector()) { onFrame(it) }
            }
            startMs = (System.nanoTime() - began) / 1_000_000
            startedAtNs = System.nanoTime()
            if (!plan.lapse) {
                sampler.schedule({ reference() }, FIRST_REFERENCE_MS, TimeUnit.MILLISECONDS)
                sampler.scheduleWithFixedDelay({ reference() }, REFERENCE_EVERY_S, REFERENCE_EVERY_S, TimeUnit.SECONDS)
            }
            sampler.scheduleWithFixedDelay({ sampleTimeline() }, TIMELINE_SECONDS, TIMELINE_SECONDS, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            cleanUp()
            store.discard(clip)
            throw t
        }
    }

    private fun selector(): FrameSelector = when {
        plan.lapse -> FrameSelector.timeLapse(plan.lapseIntervalNs, plan.fps)
        plan.cameraFps > plan.fps -> FrameSelector.oneIn(plan.cameraFps / plan.fps)
        else -> FrameSelector.all()
    }

    private fun sampleTimeline() {
        if (paused) return
        runCatching {
            val now = vitals.read()
            synchronized(timeline) { timeline.add((elapsedNs / 1_000_000_000).toInt(), meter.frames, now.thermalStatus, now.batteryTempC) }
        }
    }

    /** Pede uma miniatura do próximo quadro e guarda com o instante dele no arquivo. */
    private fun reference(done: CountDownLatch? = null) {
        if (paused || synchronized(references) { references.size } >= MAX_REFERENCES) {
            done?.countDown()
            return
        }
        pipeline.requestThumbnail { thumbnail ->
            val first = muxer.firstVideoPtsUs
            // A pausa tira tempo do arquivo; a câmera lenta estica.
            val at = ((thumbnail.timestampNs / 1_000 - first - muxer.pausedUs) * plan.playbackFactor).toLong()
            if (first >= 0 && at >= 0 && !paused) synchronized(references) { references += ClipReference(at, thumbnail) }
            done?.countDown()
        }
    }

    /**
     * O arquivo começa no primeiro quadro captado depois de o som começar: os quadros que já estavam a caminho são de
     * antes. Nunca espera um instante que ainda não chegou: um carimbo de som errado não pode segurar a gravação.
     */
    private fun firstFrameNotBeforeNs(): Long {
        val audio = firstAudioPtsUs
        if (!plan.withAudio || audio <= 0L) return 0L
        return minOf(audio * 1_000, if (clockIsBootTime) SystemClock.elapsedRealtimeNanos() else System.nanoTime())
    }

    /**
     * Cada quadro da gravação: pela GPU, no instante em que vai para o codificador; no caminho direto, quando sai
     * dele. Guarda o carimbo e a hora de verdade do primeiro e do último, para conferir um contra o outro.
     */
    private fun onFrame(timestampNs: Long) {
        val now = System.nanoTime()
        if (firstFrameAtNs == 0L) {
            firstFrameAtNs = now
            firstFrameStampNs = timestampNs
        }
        lastFrameAtNs = now
        lastFrameStampNs = timestampNs
        meter.add(timestampNs, plan.fps)
    }

    /** Descobre em que relógio chegou o primeiro quadro e quanto o som precisa andar para acompanhar. */
    private fun audioShiftFor(firstVideoPtsUs: Long): Long {
        var tightest = Long.MAX_VALUE
        var bootMinusMono = 0L
        var boot = 0L
        repeat(5) {
            val before = System.nanoTime()
            val now = SystemClock.elapsedRealtimeNanos()
            val after = System.nanoTime()
            if (after - before < tightest) {
                tightest = after - before
                bootMinusMono = now - (before + after) / 2
                boot = now
            }
        }
        val shift = VideoClock.audioShiftUs(firstVideoPtsUs, runCatching { sensorTimestamps() }.getOrDefault(LongArray(0)), bootMinusMono, boot, clockIsBootTime)
        Log.i(LOG_TAG, "relogio da imagem no caminho direto: som ajustado em ${shift / 1000} ms (diferenca entre os relogios: ${bootMinusMono / 1_000_000} ms)")
        return shift
    }

    private fun startAudio() {
        val encoder = AudioEncoder(AudioCapture.SAMPLE_RATE, AudioCapture.CHANNELS, plan.audioKbps * 1_000, muxer)
        audioEncoder = encoder
        // A captura é dividida com o teleprompter: se ele já estava ouvindo, o som do vídeo começa na hora.
        mic?.let { if (audioHub.running) audioHub.switchTo(it) else audioHub.route = it }
        audioHub.attach(HUB_KEY, clockIsBootTime) { samples, count, pts ->
            if (audioFlowing.count > 0L) {
                firstAudioPtsUs = pts
                audioFlowing.countDown()
            }
            encoder.encode(samples, count, pts)
        }
        audioAttached = true
        // O som precisa estar chegando antes do primeiro quadro: assim o arquivo começa com som e imagem juntos de
        // verdade, sem depender de o programa que abre o vídeo respeitar um "começo atrasado" da trilha de som (muitos
        // editores ignoram, e a fala sairia fora do lugar).
        audioFlowing.await(AUDIO_LEAD_MS, TimeUnit.MILLISECONDS)
    }

    /** A imagem e o som param de entrar no arquivo. Quem grava direto da câmera precisa também parar de alimentá-lo. */
    fun pause() {
        if (paused) return
        pausedAtNs = System.nanoTime()
        pipeline.encoderPaused = true
        muxer.pause()
    }

    fun resume() {
        if (!paused) return
        pausedTotalNs += System.nanoTime() - pausedAtNs
        pausedAtNs = 0L
        meter.afterPause()
        video.requestSyncFrame()
        muxer.resume()
        pipeline.encoderPaused = false
    }

    fun stop(): ClipResult {
        // Uma miniatura do último instante, antes de a câmera parar de alimentar o codificador.
        if (!plan.lapse && !paused) {
            val last = CountDownLatch(1)
            runCatching { reference(last) }.onFailure { last.countDown() }
            last.await(LAST_REFERENCE_WAIT_MS, TimeUnit.MILLISECONDS)
        }
        val wasPausedNs = pausedTotalNs + if (paused) System.nanoTime() - pausedAtNs else 0L
        sampler.shutdownNow()
        routedAtEnd = (if (audioAttached) audioHub.routedDevice else null)?.let { MicRouter.kindOf(it.type) }
        runCatching { pipeline.setEncoder(null) }
        // O som para junto com a imagem: se ficasse ligado enquanto o codificador esvazia, o arquivo terminaria com som
        // sobrando depois do último quadro.
        detachAudio()
        video.finish()
        audioEncoder?.finish()
        val ok = muxer.stop()
        val problem = video.error ?: muxer.error ?: audioEncoder?.error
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
            stampUs = (lastFrameStampNs - firstFrameStampNs - wasPausedNs) / 1_000,
            wallUs = (lastFrameAtNs - firstFrameAtNs - wasPausedNs) / 1_000,
            audioFirstUs = muxer.firstAudioPtsUs,
            audioEndUs = if (muxer.lastAudioPtsUs >= 0) muxer.lastAudioPtsUs + AAC_FRAME_US else -1,
            hasAudio = plan.withAudio,
        )
        syncSpans = spans
        val syncProblem = if (ok && plan.timeIsReal) VideoClock.problem(spans) else null
        Log.i(
            LOG_TAG,
            "clipe ${clip.displayName}: imagem ${spans.videoUs / 1000} ms (carimbos ${spans.stampUs / 1000} ms em ${spans.wallUs / 1000} ms de relogio), som de ${spans.audioFirstUs / 1000} a ${spans.audioEndUs / 1000} ms, " +
                "quadros ${meter.frames}/${muxer.videoSamples}, saltos ${meter.gaps}, caminho ${plan.route}${syncProblem?.let { " | $it" }.orEmpty()}",
        )
        val result = ClipResult(
            plan = plan,
            uri = uri,
            name = clip.displayName,
            saved = uri != null,
            frames = meter.frames,
            averageFps = if (plan.lapse) plan.fps.toDouble() else averageFps(wasPausedNs),
            gaps = if (plan.lapse) 0 else meter.gaps,
            durationSeconds = fileDurationNs / 1e9,
            problem = problem ?: if (ok) null else "O arquivo não pôde ser fechado.",
            rateChanges = if (plan.timeIsReal) synchronized(timeline) { timeline.rateChanges() } else emptyList(),
            endThermalStatus = endVitals.thermalStatus,
            references = synchronized(references) { references.toList() },
            fileFrames = muxer.videoSamples,
            syncProblem = syncProblem,
        )
        return result.copy(
            writeMetadata = { integrity ->
                if (uri != null) runCatching { store.writeMetadata(plan.baseName, plan.project, metadata(result, endVitals, integrity), clip.privateTarget) }
            },
        )
    }

    private fun averageFps(pausedNs: Long): Double {
        val span = meter.durationNs - pausedNs
        return if (meter.frames > 1 && span > 0) (meter.frames - 1) * 1e9 / span else 0.0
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

    /** O arquivo .json do clipe: as medidas da gravação. É o que permite conferir um teste longo no computador. */
    private fun metadata(result: ClipResult, end: DeviceVitals, integrity: ClipIntegrityResult?): String = ClipMetadata.write(
        result = result,
        integrity = integrity,
        info = captureInfo(),
        codecName = video.codecName,
        usedBitrateBps = video.bitrateBps,
        videoBytes = muxer.videoBytes,
        colorTagged = video.colorTagged,
        outputFormat = muxer.videoFormat?.toString().orEmpty(),
        mic = MicSelector.describe(mic?.input),
        micAtEnd = routedAtEnd?.label,
        micChanges = synchronized(micChanges) { micChanges.toList() },
        audioBlocks = muxer.audioSamples,
        lostAudioBlocks = audioEncoder?.droppedBlocks ?: 0,
        spans = syncSpans,
        audioShiftUs = muxer.audioShiftUs,
        pausedSeconds = muxer.pausedUs / 1e6,
        start = startVitals,
        end = end,
        startMs = startMs,
        markers = synchronized(markers) { markers.toList() },
        timeline = synchronized(timeline) { timeline.points },
        diskBacklogBytes = muxer.peakPendingBytes,
    )

    private companion object {
        const val LOG_TAG = "FGCine"
        const val HUB_KEY = "gravacao"

        /** Um bloco de som AAC: 1024 amostras a 48 kHz. */
        const val AAC_FRAME_US = 21_333L

        /** Quanto esperar o microfone começar a entregar som antes de soltar a imagem para o arquivo. */
        const val AUDIO_LEAD_MS = 800L
        const val TIMELINE_SECONDS = 15L
        const val FIRST_REFERENCE_MS = 1_000L
        const val REFERENCE_EVERY_S = 120L
        const val MAX_REFERENCES = 6
        const val LAST_REFERENCE_WAIT_MS = 400L
    }
}
