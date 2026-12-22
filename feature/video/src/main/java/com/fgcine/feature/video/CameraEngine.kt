package com.fgcine.feature.video

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import com.fgcine.core.audio.AudioHub
import com.fgcine.core.audio.MicRoute
import com.fgcine.core.camera.CameraController
import com.fgcine.core.camera.CameraUnavailable
import com.fgcine.core.camera.CaptureInfo
import com.fgcine.core.camera.FocusEvent
import com.fgcine.core.camera.ManualControls
import com.fgcine.core.camera.SessionSpec
import com.fgcine.core.camera.StillFlash
import com.fgcine.core.camera.StreamRequest
import com.fgcine.core.camera.VendorRecipe
import com.fgcine.core.camera.WhiteBalance
import com.fgcine.core.capabilities.options.Aspects
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.RouteKind
import com.fgcine.core.encoder.VideoClock
import com.fgcine.core.encoder.VideoEncoder
import com.fgcine.core.encoder.VideoEncoderConfig
import com.fgcine.core.pipeline.ColorTemperature
import com.fgcine.core.pipeline.FrameBook
import com.fgcine.core.pipeline.FrameFacts
import com.fgcine.core.pipeline.GlVideoPipeline
import com.fgcine.core.pipeline.LensFit
import com.fgcine.core.pipeline.LightMode
import com.fgcine.core.pipeline.StillFrame
import com.fgcine.core.pipeline.TextureMath
import com.fgcine.core.pipeline.ZoomMove
import com.fgcine.core.storage.ClipStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** O que a câmera deve estar pronta para fazer. Mudar isto remonta a sessão. */
sealed interface CameraJob {
    /** Largura sobre altura do que sai no arquivo, com o celular deitado. */
    val aspect: Float

    data class Video(
        val width: Int,
        val height: Int,
        val fps: Int,
        val mime: String,
        val bitrateBps: Int,
        val route: FormatRoute,
        val recipe: VendorRecipe,
        val stabilization: Boolean,
        override val aspect: Float,
    ) : CameraJob {
        /** A estabilização foi pedida e este formato existe com ela. */
        val steady: Boolean get() = stabilization && recipe.steady
    }

    data class Slow(val width: Int, val height: Int, val fps: Int, val mime: String, val bitrateBps: Int) : CameraJob {
        override val aspect: Float get() = width.toFloat() / height
    }

    data class Photo(val highRes: Boolean, val natural: Boolean, val portrait: Boolean, override val aspect: Float) : CameraJob

    /** Noite e luz longa: a foto é feita na GPU, somando quadros grandes. */
    data class Stacked(override val aspect: Float) : CameraJob
}

/** O enquadramento e a luz: mudam sem remontar nada. */
data class CameraFraming(
    /** O zoom na régua do app, o mesmo para todas as lentes. */
    val zoom: Float = 1f,
    /** Quanto esta câmera vale na régua sem zoom nenhum: 1 na principal, uns 0,65 na ultra-angular. */
    val factor: Float = 1f,
    /** É outra lente do mesmo lado: a imagem de antes fica na tela e a nova entra encaixada nela. */
    val fromLens: Boolean = false,
    /** A partir de que zoom a câmera troca de lente sozinha; nulo se ela tem uma só. */
    val switchesFrom: Float? = null,
    val manual: ManualControls? = null,
    val macro: Boolean = false,
    val torch: Boolean = false,
    val exposureBias: Int = 0,
)

/**
 * Uma foto recém-tirada, antes do acabamento.
 * @param turnDegrees quanto girar o [frame] para a direita até ficar em pé. O [jpeg] traz isso dentro dele.
 */
class RawPhoto(
    val jpeg: ByteArray?,
    val frame: StillFrame?,
    val turnDegrees: Int,
    val front: Boolean,
    val crop: Float,
    val gains: FloatArray?,
    val info: CaptureInfo,
    val takenAtMs: Long = System.currentTimeMillis(),
)

/** Câmera, GPU e gravação juntas. Quem chama garante uma operação por vez. */
class CameraEngine(private val context: Context, val audioHub: AudioHub = AudioHub()) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val camera = CameraController(manager)
    private val pipeline = GlVideoPipeline()
    private val store = ClipStore(context)

    /** Câmeras e tamanhos que recusaram abrir com dois fluxos (chave "id|LxA"). */
    private val refusedStreams = context.getSharedPreferences("fluxos_recusados", Context.MODE_PRIVATE)
    private var pipelineStarted = false
    private var recorder: ClipRecorder? = null

    private var cameraId: String? = null
    private var job: CameraJob? = null
    @Volatile private var framing = CameraFraming()

    /** Até onde vai o zoom desta câmera, na conta dela. */
    @Volatile private var maxRatio = 1f

    /** O zoom que a câmera precisa ter agora: o da régua ou, em movimento, um pouco à frente dele. */
    @Volatile private var steered = 1f
    private var steeredAtMs = 0L

    /** O zoom que se vê mudou. Na thread da GPU, a cada quadro da tela enquanto ele anda. */
    @Volatile var onZoom: ((shown: Float, moving: Boolean) -> Unit)? = null

    /** Duas lentes foram encaixadas numa troca: diz o quanto a medida do aparelho errava. Na thread da GPU. */
    @Volatile var onLensFit: ((LensFit) -> Unit)? = null

    /** O fluxo do visor, sempre ligado. */
    private var viewSurface: Surface? = null

    /** O fluxo grande, em espera na sessão enquanto o visor usa o pequeno. Nulo se há um fluxo só. */
    private var bigSurface: Surface? = null

    /** A entrada do codificador que já está na sessão (caminho direto). Nulo se o aparelho não aceitou. */
    private var encoderInput: Surface? = null
    private var jpegReader: ImageReader? = null
    private var jpegs = Channel<ByteArray>(Channel.UNLIMITED)
    private val photoThread = HandlerThread("fg-foto").apply { start() }
    private val photoHandler = Handler(photoThread.looper)

    private var sensorOrientation = 90
    private var isFront = false
    private var sensorClockIsBootTime = true

    /** Recorte atual (fração da largura e da altura do quadro da câmera), para o toque focar no lugar certo. */
    private var cropS = 1f
    private var cropT = 1f

    /** No caminho direto, a parte do visor que o arquivo mostra (ver [FormatRoute.viewCrop]). */
    private var viewCrop = 1f

    /** Como a última foto noturna foi feita: vai para o autodiagnóstico. */
    var nightNote: String? = null
        private set

    @Volatile private var halfAuto: HalfAutoExposure? = null
    @Volatile private var brightness = 0f

    val previewRotation: Int get() = sensorOrientation
    val previewMirrored: Boolean get() = isFront
    val isRecording: Boolean get() = recorder != null
    val isPaused: Boolean get() = recorder?.paused == true

    /** O relógio dos carimbos da câmera, medido pelos últimos quadros: é nele que o som precisa ser carimbado. */
    val clockIsBootTime: Boolean
        // Gravando, vale o relógio com que a gravação começou: trocá-lo no meio tiraria o som do lugar.
        get() = recorder?.clockIsBootTime ?: VideoClock.isBootTime(camera.recentSensorTimestampsNs().lastOrNull() ?: 0L, SystemClock.elapsedRealtimeNanos(), System.nanoTime(), sensorClockIsBootTime)

    /** Os quadros por segundo que a câmera está entregando ao visor. */
    val inputFps: Double get() = pipeline.inputMeter.recentFps()
    val sensorFps: Double get() = camera.sensorFps()
    val recordingFps: Double get() = recorder?.recentFps ?: 0.0
    val recordingElapsedNs: Long get() = recorder?.elapsedNs ?: 0
    val recordingFileNs: Long get() = recorder?.fileDurationNs ?: 0
    val recordingGaps: Int get() = recorder?.gaps ?: 0
    val recordingProblem: String? get() = recorder?.runtimeProblem
    val pipelineProblem: String? get() = pipeline.lastError
    val lastCapture: CaptureInfo get() = camera.lastCapture
    val hasFlash: Boolean get() = camera.hasFlash
    val controller: CameraController get() = camera

    /** A GPU do visor e do arquivo: looks, realce de foco, zebra, histograma e retrato. */
    val pipelineControls: GlVideoPipeline get() = pipeline

    var onCameraFailure: ((String) -> Unit)?
        get() = camera.onFailure
        set(value) {
            camera.onFailure = value
        }

    var onFocus: ((FocusEvent) -> Unit)?
        get() = camera.onFocus
        set(value) {
            camera.onFocus = value
        }

    fun freeBytes(): Long = store.freeBytes()

    /** A captura mais nova do app (pública ou privada), para a miniatura que leva à galeria. */
    fun latestCapture(): Uri? = store.latestCapture()

    @Synchronized
    private fun ensurePipeline() {
        if (!pipelineStarted) {
            pipeline.start()
            pipeline.book = object : FrameBook {
                override fun of(timestamp: Long): FrameFacts? = camera.noteOf(timestamp)?.let { FrameFacts(it.zoom * framing.factor, it.lens) }
                override fun knowsAfter(timestamp: Long): Boolean = camera.knowsAfter(timestamp)
            }
            pipeline.onZoom = ::steer
            pipeline.onLensFit = { onLensFit?.invoke(it) }
            pipelineStarted = true
        }
    }

    fun attachPreview(surface: Surface?) {
        ensurePipeline()
        pipeline.setPreview(surface)
    }

    // ---------- sessão ----------

    /**
     * Deixa a câmera pronta para o trabalho. Na mesma câmera, só a sessão é remontada; o visor segura a última imagem,
     * desfocada, até a nova chegar.
     *
     * Uma câmera que trava ou cai no meio da troca é fechada e aberta de novo, uma vez: é o que a pessoa faria.
     */
    suspend fun open(id: String, wanted: CameraJob, look: CameraFraming) {
        ensurePipeline()
        check(recorder == null) { "Pare a gravação antes." }
        try {
            openOnce(id, wanted, look)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            val fell = t is CameraAccessException || camera.openId == null && t !is CameraUnavailable
            if (!fell) throw t
            Log.w(LOG_TAG, "a câmera $id caiu ao abrir; tentando de novo", t)
            camera.close()
            openOnce(id, wanted, look)
        }
    }

    private suspend fun openOnce(id: String, wanted: CameraJob, look: CameraFraming) {
        val chars = camera.awaitService(id)
        val held = look.fromLens && pipeline.holdForLens()
        if (!held) pipeline.veil()
        camera.stop()
        val oldReader = jpegReader
        val oldInput = encoderInput
        jpegReader = null
        encoderInput = null
        bigSurface = null
        viewCrop = 1f
        try {
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
            sensorClockIsBootTime = chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
            pipeline.setPreviewTransform(previewRotation, previewMirrored)
            cameraId = id
            job = wanted
            framing = look
            maxRatio = zoomReach(chars)
            // Vindo de outra lente, o zoom continua de onde estava; de resto, a câmera já abre no lugar.
            if (!held) {
                steered = look.zoom
                pipeline.zoomTo(look.zoom, ZoomMove.JUMP)
            }
            pipeline.watchLensFrom = look.switchesFrom
            pipeline.fillsZoom = !(wanted is CameraJob.Slow || wanted is CameraJob.Video && wanted.route.kind == RouteKind.DIRETO)
            camera.open(id)
            when (wanted) {
                is CameraJob.Video -> if (wanted.route.kind == RouteKind.DIRETO) openDirect(chars, wanted) else openThroughGpu(id, chars, wanted)
                is CameraJob.Slow -> openSlow(wanted)
                is CameraJob.Photo -> openPhoto(chars, wanted)
                is CameraJob.Stacked -> openStacked(id, chars, wanted)
            }
            applyWhiteBalance()
        } finally {
            // Só depois que a sessão nova existe (ou falhou) as saídas da antiga deixam de ser usadas.
            oldReader?.close()
            oldInput?.release()
            pipeline.closeOldBridge()
        }
    }

    private fun request(fps: Int, aspect: Float): StreamRequest = StreamRequest(
        fps = fps,
        streamAspect = aspect,
        zoomRatio = ratioFor(steered),
        manual = framing.manual,
        macro = framing.macro,
        torch = framing.torch,
        exposureBias = framing.exposureBias,
    )

    private fun applyCrop(streamAspect: Float, wantedAspect: Float) {
        val (s, t) = Aspects.crop(streamAspect, wantedAspect)
        cropS = s * viewCrop
        cropT = t * viewCrop
        pipeline.setCrop(cropS, cropT)
    }

    /**
     * O caminho comum. Parada, a câmera só precisa encher o visor: produzir 4K sem gravar é o que mais esquenta. Por
     * isso as traseiras abrem com dois fluxos (visor pequeno e gravação grande). A frontal abre com um só: no Pura 80
     * Pro ela travava com os dois. Uma câmera que recusou os dois fluxos uma vez não é tentada de novo.
     *
     * Pela ponte, o fluxo grande chega à câmera como o de um codificador, e com ele a frontal sempre aceitou o do visor.
     */
    private suspend fun openThroughGpu(id: String, chars: CameraCharacteristics, wanted: CameraJob.Video) {
        val fast = wanted.route.kind == RouteKind.ALTA_VELOCIDADE
        val bridged = wanted.route.bridged
        val aspect = wanted.width.toFloat() / wanted.height
        val cameraFps = if (fast) wanted.route.cameraFps else wanted.fps
        applyCrop(aspect, wanted.aspect)
        val big = pipeline.configureInput(
            wanted.width, wanted.height, if (fast) HIGH_SPEED_VIEW_FPS else wanted.fps,
            sensorClock = if (bridged) ({ camera.recentSensorTimestampsNs().lastOrNull() ?: 0L }) else null,
        )
        val params = request(cameraFps, aspect).copy(stabilization = wanted.steady && !fast, recipe = if (fast) VendorRecipe.PLAIN else wanted.recipe)
        val small = if (fast || isFront && !bridged) null else viewSize(chars, wanted.width, wanted.height)
        openWithView(id, small, big, params, "${wanted.width}x${wanted.height}" + if (bridged) "_ponte" else "", fast)
    }

    private suspend fun openWithView(id: String, small: Size?, big: Surface, params: StreamRequest, sizeKey: String, highSpeed: Boolean = false) {
        val key = "$id|$sizeKey"
        if (small != null && !refusedStreams.getBoolean(key, false)) {
            val view = pipeline.configureViewInput(small.width, small.height)
            try {
                camera.configure(SessionSpec(listOf(view), listOf(big), params))
                viewSurface = view
                bigSurface = big
                return
            } catch (t: IllegalStateException) {
                // Se foi a câmera que caiu, ela não recusou nada: quem chamou tenta de novo.
                if (camera.openId == null) throw t
                // O aparelho recusou os dois fluxos juntos: fica anotado e volta ao fluxo único.
                refusedStreams.edit().putBoolean(key, true).apply()
                reopen(id)
            }
        }
        viewSurface = big
        bigSurface = null
        camera.configure(SessionSpec(listOf(big), emptyList(), params, highSpeed))
    }

    /** Depois de uma sessão recusada, algumas câmeras só voltam a responder se forem fechadas. */
    private suspend fun reopen(id: String) {
        camera.close()
        camera.open(id)
    }

    /** Da câmera direto ao codificador, com um fluxo pequeno para o visor. Não há como recortar nem pôr look. */
    private suspend fun openDirect(chars: CameraCharacteristics, wanted: CameraJob.Video) {
        val aspect = wanted.width.toFloat() / wanted.height
        viewCrop = wanted.route.viewCrop.coerceIn(0.4f, 1f)
        applyCrop(aspect, aspect)
        val view = viewSize(chars, wanted.width, wanted.height) ?: Size(wanted.width / 2, wanted.height / 2)
        val surface = pipeline.configureInput(view.width, view.height, wanted.fps)
        val params = request(wanted.fps, aspect).copy(stabilization = wanted.steady, recipe = wanted.recipe)
        openWithEncoder(surface, params, VideoEncoderConfig(wanted.mime, wanted.width, wanted.height, wanted.fps, wanted.bitrateBps, 1.0), highSpeed = false)
    }

    private suspend fun openSlow(wanted: CameraJob.Slow) {
        applyCrop(wanted.aspect, wanted.aspect)
        // Em alta velocidade o visor precisa do mesmo tamanho da gravação.
        val surface = pipeline.configureInput(wanted.width, wanted.height, HIGH_SPEED_VIEW_FPS)
        openWithEncoder(surface, request(wanted.fps, wanted.aspect), VideoEncoderConfig(wanted.mime, wanted.width, wanted.height, wanted.fps, wanted.bitrateBps, 1.0), highSpeed = true)
    }

    /** Com a entrada do codificador já na sessão, começar a gravar não reabre nada e o visor não pisca. */
    private suspend fun openWithEncoder(view: Surface, params: StreamRequest, config: VideoEncoderConfig, highSpeed: Boolean) {
        viewSurface = view
        bigSurface = null
        val input = VideoEncoder.createPersistentInput(config)
        if (input != null) {
            try {
                camera.configure(SessionSpec(listOf(view), listOf(input), params, highSpeed))
                encoderInput = input
                return
            } catch (t: IllegalStateException) {
                input.release()
                if (camera.openId == null) throw t
                reopen(checkNotNull(cameraId))
            }
        }
        encoderInput = null
        camera.configure(SessionSpec(listOf(view), emptyList(), params, highSpeed))
    }

    private suspend fun openPhoto(chars: CameraCharacteristics, wanted: CameraJob.Photo) {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty().toList()
        val large = PhotoSizes.largest(sizes.map { it.width to it.height } + map?.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty().map { it.width to it.height })
        val normal = PhotoSizes.standard(sizes.map { it.width to it.height })
        val (width, height) = (if (wanted.highRes) large else normal) ?: (1920 to 1440)
        val aspect = width.toFloat() / height
        applyCrop(aspect, wanted.aspect)
        val view = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            .filter { abs(it.width.toFloat() / it.height - aspect) < 0.02f && it.width <= MAX_VIEW_WIDTH }
            .maxByOrNull { it.width * it.height } ?: Size(1440, 1080)
        val reader = ImageReader.newInstance(width, height, ImageFormat.JPEG, if (wanted.highRes) 2 else 4)
        val queue = Channel<ByteArray>(Channel.UNLIMITED)
        jpegs = queue
        reader.setOnImageAvailableListener({ r ->
            runCatching {
                r.acquireNextImage()?.use { image ->
                    val buffer = image.planes[0].buffer
                    queue.trySend(ByteArray(buffer.remaining()).also { buffer.get(it) })
                }
            }.onFailure { Log.w(LOG_TAG, "a foto chegou, mas não pôde ser lida", it) }
        }, photoHandler)
        jpegReader = reader
        val surface = pipeline.configureInput(view.width, view.height, PHOTO_FPS)
        viewSurface = surface
        bigSurface = null
        camera.configure(SessionSpec(listOf(surface), listOf(reader.surface), request(PHOTO_FPS, aspect).copy(photo = true, natural = wanted.natural, faces = true)))
    }

    private suspend fun openStacked(id: String, chars: CameraCharacteristics, wanted: CameraJob.Stacked) {
        val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java).orEmpty().map { it.width to it.height }
        val (width, height) = PhotoSizes.standard(sizes) ?: (1920 to 1440)
        val aspect = width.toFloat() / height
        applyCrop(aspect, wanted.aspect)
        val big = pipeline.configureInput(width, height, PHOTO_FPS)
        openWithView(id, viewSize(chars, width, height), big, request(PHOTO_FPS, aspect).copy(photo = true), "pilha_${width}x$height")
    }

    /** O maior tamanho de mesma proporção que caiba no visor e seja menor que o do arquivo. */
    private fun viewSize(chars: CameraCharacteristics, width: Int, height: Int): Size? {
        if (width <= MAX_VIEW_WIDTH) return null
        val aspect = width.toFloat() / height
        return chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            .filter { it.width <= MAX_VIEW_WIDTH && it.width < width && abs(it.width.toFloat() / it.height - aspect) < 0.01f }
            .maxByOrNull { it.width * it.height }
    }

    suspend fun close() {
        camera.close()
        cameraId = null
        job = null
        bigSurface = null
        viewSurface = null
        jpegReader?.close()
        jpegReader = null
        encoderInput?.release()
        encoderInput = null
    }

    // ---------- enquadramento e luz ----------

    private fun zoomReach(chars: CameraCharacteristics): Float {
        val range = if (Build.VERSION.SDK_INT >= 30) chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper else null
        return (range ?: chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceAtLeast(1f)
    }

    private fun ratioFor(zoom: Float): Float = (zoom / framing.factor).coerceIn(1f, maxRatio)

    /** O que falta ao zoom da câmera para chegar ao da régua: além do alcance dela, é recorte. */
    private val digitalCrop: Float get() = (framing.zoom / framing.factor / ratioFor(framing.zoom)).coerceAtLeast(1f)

    /** Leva o zoom até [zoom], na régua do app. A câmera e a GPU dividem o trabalho (ver [steer]). */
    fun setZoom(zoom: Float, how: ZoomMove) {
        framing = framing.copy(zoom = zoom)
        pipeline.zoomTo(zoom, how)
    }

    /**
     * O zoom andou na tela. Quem dá a qualidade é a câmera, e ela é avisada a cada quadro dela; quem dá a suavidade é a GPU, que
     * recorta o que falta. Abrindo a imagem, o pedido vai na frente: a GPU recorta, mas não inventa o que ficou de fora.
     */
    private fun steer(shown: Float, lowestSoon: Float, moving: Boolean) {
        onZoom?.invoke(shown, moving)
        val wanted = if (moving && pipeline.fillsZoom) lowestSoon else shown
        val now = SystemClock.elapsedRealtime()
        if (moving && now - steeredAtMs < STEER_EVERY_MS) return
        steeredAtMs = now
        steered = wanted
        val ratio = ratioFor(wanted)
        camera.update { it.copy(zoomRatio = ratio) }
    }

    /** Uma foto não espera o zoom chegar devagar: ele vai direto. */
    private suspend fun settleZoom() {
        if (!moving()) return
        pipeline.zoomTo(framing.zoom, ZoomMove.JUMP)
        // O pedido da foto sai com o mesmo zoom; o visor o alcança em alguns quadros.
        delay(STEER_EVERY_MS)
    }

    private fun moving() = abs(steered - framing.zoom) > 0.001f

    fun setTorch(on: Boolean) {
        framing = framing.copy(torch = on)
        camera.update { it.copy(torch = on) }
    }

    /** Clareia ou escurece a imagem automática (toque no visor e arraste). */
    fun setExposureBias(steps: Int) {
        framing = framing.copy(exposureBias = steps)
        camera.update { it.copy(exposureBias = steps) }
    }

    fun setManual(manual: ManualControls?) {
        framing = framing.copy(manual = manual)
        camera.update { it.copy(manual = manual) }
        applyWhiteBalance()
    }

    /** O branco em Kelvin: a câmera usa o modo pronto mais próximo e a GPU completa a diferença. */
    private fun applyWhiteBalance() = pipeline.setWhiteBalance(currentGains())

    private fun currentGains(): FloatArray? {
        val kelvin = framing.manual?.kelvin ?: return null
        val id = cameraId ?: return null
        val modes = camera.characteristics(id).get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
        val preset = WhiteBalance.nearest(kelvin, modes) ?: return null
        return ColorTemperature.gains(preset.second, kelvin)
    }

    /**
     * Com só o ISO ou só o obturador na mão, o app cuida do outro pela luz da imagem.
     * @param active a medição custa pouco, mas só roda quando um modo manual está na tela.
     */
    fun setLightMeter(active: Boolean, isoRange: IntRange?, exposureRangeNs: LongRange?) {
        if (!active || isoRange == null || exposureRangeNs == null) {
            pipeline.onBrightness = null
            halfAuto = null
            return
        }
        halfAuto = HalfAutoExposure(isoRange, exposureRangeNs)
        pipeline.onBrightness = ::meter
    }

    private fun meter(value: Float) {
        brightness = value
        val loop = halfAuto ?: return
        val manual = framing.manual
        val info = camera.lastCapture
        if (manual == null || !manual.halfAutomatic) {
            if (manual?.manualExposure != true) loop.startFrom(value)
            return
        }
        val iso = info.iso ?: return
        val exposure = info.exposureNs ?: return
        val ev = manual.evSteps * exposureCompensation().second
        if (manual.iso == null) {
            loop.nextIso(value, iso, ev)?.let { next -> camera.update { it.copy(meteredIso = next) } }
        } else {
            val longest = if (job is CameraJob.Video) 1_000_000_000L / (job as CameraJob.Video).fps.coerceAtLeast(1) else MAX_PHOTO_METERED_NS
            loop.nextExposure(value, exposure, ev, longest)?.let { next -> camera.update { it.copy(meteredExposureNs = next) } }
        }
    }

    /** Faixa da compensação de exposição em passos, e o tamanho de cada passo em pontos. */
    fun exposureCompensation(): Pair<IntRange, Float> {
        val chars = cameraId?.let { runCatching { camera.characteristics(it) }.getOrNull() } ?: return 0..0 to 0f
        val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return 0..0 to 0f
        return range.lower..range.upper to (chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f)
    }

    /** Foca no ponto tocado do visor (0 a 1). @param lock trava foco e luz depois de acertar. */
    fun focusAtView(x: Float, y: Float, lock: Boolean) {
        val k = pipeline.zoomCrop
        val (sx, sy) = TextureMath.viewToSensor(previewRotation, previewMirrored, x, y, cropS * k, cropT * k)
        camera.focusAt(sx, sy, lock)
    }

    fun releaseFocus() = camera.releaseFocus()

    /** Os rostos na imagem, em frações do visor em pé: esquerda, alto, direita, base. */
    fun facesInView(): List<FloatArray> = camera.lastCapture.faces.map { face ->
        val k = pipeline.zoomCrop
        val a = TextureMath.sensorToView(previewRotation, previewMirrored, face.left, face.top, cropS * k, cropT * k)
        val b = TextureMath.sensorToView(previewRotation, previewMirrored, face.right, face.bottom, cropS * k, cropT * k)
        floatArrayOf(minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second))
    }

    /** A cena está escura a ponto de pedir flash: o aviso da própria câmera, ou ISO alto com obturador longo. */
    val sceneIsDark: Boolean
        get() {
            val info = camera.lastCapture
            if (info.aeState == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED) return true
            return lightProduct(info) >= DARK_SCENE_ISO_MS
        }

    private fun lightProduct(info: CaptureInfo): Double = (info.iso ?: 0) * (info.exposureNs ?: 0L) / 1e6

    // ---------- fotos ----------

    /** Quanto girar a imagem do sensor, no sentido do relógio, para ela ficar em pé com o celular nesta posição. */
    fun uprightTurn(deviceOrientation: Int): Int = turnFor(deviceOrientation)

    private fun turnFor(deviceOrientation: Int) = TextureMath.recordingRotation(sensorOrientation, deviceOrientation, isFront)

    private fun raw(jpeg: ByteArray?, frame: StillFrame?, turn: Int) = RawPhoto(jpeg, frame, turn, isFront, digitalCrop, currentGains(), camera.lastCapture)

    /**
     * Uma foto da câmera. O acabamento (look, recorte, retrato) vem depois, fora daqui: o disparador fica livre assim
     * que a câmera entrega.
     */
    suspend fun shoot(deviceOrientation: Int, flash: StillFlash, onExposure: () -> Unit): RawPhoto? {
        val reader = jpegReader ?: return null
        val turn = turnFor(deviceOrientation)
        settleZoom()
        while (jpegs.tryReceive().isSuccess) Unit
        if (flash != StillFlash.OFF) camera.prepareFlash(flash)
        try {
            val measured = camera.captureStill(listOf(reader.surface), turn, onExposure)
            return receivePhoto(measured != null)?.let { raw(it, null, turn) }
        } finally {
            if (flash != StillFlash.OFF) camera.finishFlash()
        }
    }

    /** Fotos seguidas enquanto [keepGoing]. @return quantas saíram. */
    suspend fun burst(deviceOrientation: Int, limit: Int, keepGoing: () -> Boolean, onShot: suspend (RawPhoto) -> Unit): Int {
        val reader = jpegReader ?: return 0
        val turn = turnFor(deviceOrientation)
        settleZoom()
        while (jpegs.tryReceive().isSuccess) Unit
        var taken = 0
        while (keepGoing() && taken < limit) {
            val measured = camera.captureStill(listOf(reader.surface), turn)
            val jpeg = receivePhoto(measured != null) ?: break
            taken++
            onShot(raw(jpeg, null, turn))
        }
        return taken
    }

    /**
     * A foto que a câmera entregou. O que vale é ela: há câmeras que mandam a foto e se perdem nas medidas, e essa foto
     * não pode ser jogada fora.
     * @param measured as medidas da foto chegaram, então ela está a caminho com certeza.
     */
    private suspend fun receivePhoto(measured: Boolean): ByteArray? {
        val jpeg = withTimeoutOrNull(if (measured) PHOTO_TIMEOUT_MS else LATE_PHOTO_MS) { jpegs.receive() }
        if (jpeg == null) Log.w(LOG_TAG, "a foto não chegou (medidas: $measured)") else if (!measured) Log.w(LOG_TAG, "a foto chegou sem as medidas")
        return jpeg
    }

    /** Uma foto do que está sendo gravado, sem parar a gravação. */
    suspend fun snapshot(deviceOrientation: Int): RawPhoto? {
        val done = CompletableDeferred<StillFrame?>()
        pipeline.requestStill { done.complete(it) }
        val frame = withTimeoutOrNull(PHOTO_TIMEOUT_MS) { done.await() } ?: return null
        return RawPhoto(null, frame, turnFor(deviceOrientation), isFront, 1f, null, camera.lastCapture)
    }

    /**
     * Foto noturna: vários quadros longos somados e alinhados.
     * @param steady o celular está apoiado: cada quadro pode durar mais.
     */
    suspend fun shootNight(deviceOrientation: Int, steady: Boolean, onProgress: (taken: Int, total: Int) -> Unit): RawPhoto? {
        val light = lightProduct(camera.lastCapture)
        val plan = NightPlan.of(light, steady, isoTop = isoRange()?.last ?: 3_200, isoBottom = isoRange()?.first ?: 50)
        val turn = turnFor(deviceOrientation)
        val done = CompletableDeferred<StillFrame?>()
        val before = framing.manual
        bigSurface?.let { big -> camera.setLive(listOf(big, checkNotNull(viewSurface))) }
        // Uma câmera que não obedece soma os quadros do automático mesmo: já é menos ruído do que um só.
        val byHand = takeControl(ManualControls(iso = plan.iso, exposureNs = plan.exposureNs, kelvin = before?.kelvin, focusDiopters = before?.focusDiopters))
        nightNote = if (byHand) "${plan.frames} quadros de ${plan.exposureNs / 1_000_000} ms somados, ISO ${plan.iso}." else "${plan.frames} quadros do automático somados: a câmera não aceitou a exposição pedida."
        val movedAt = AtomicLong(SystemClock.elapsedRealtime())
        try {
            pipeline.stack(
                plan.frames,
                // A correção de brilho do plano só vale para a exposição dele.
                if (byHand) plan.lift else 1f,
                accepts = { !byHand || abs((camera.lastCapture.exposureNs ?: 0L) - plan.exposureNs) < plan.exposureNs / 10 },
                onProgress = {
                    movedAt.set(SystemClock.elapsedRealtime())
                    onProgress(it, plan.frames)
                },
                onDone = { done.complete(it) },
            )
            // Enquanto os quadros se somam, vale esperar, por mais devagar que seja; só a falta deles encerra.
            val patience = NIGHT_PATIENCE_MS + plan.exposureNs / 1_000_000 * 4
            while (!done.isCompleted && SystemClock.elapsedRealtime() - movedAt.get() < patience) delay(40)
            if (!done.isCompleted) pipeline.cancelStack()
            val frame = withTimeoutOrNull(PHOTO_TIMEOUT_MS) { done.await() }
            return frame?.let { raw(null, it, turn) }
        } finally {
            camera.update { it.copy(manual = before) }
            bigSurface?.let { runCatching { camera.setLive(listOf(checkNotNull(viewSurface))) } }
        }
    }

    /**
     * Pede uma exposição exata e confere nos quadros seguintes se a câmera obedeceu. O Pura 80 Pro obedece sem anunciar que
     * sabe: perguntar só pela lista de recursos o deixaria sem foto noturna de verdade.
     * @return falso se ela seguiu no automático; o pedido é desfeito.
     */
    private suspend fun takeControl(manual: ManualControls): Boolean {
        val exposure = manual.exposureNs ?: return false
        if (isoRange() == null || exposureRange() == null) return false
        camera.update { it.copy(manual = manual) }
        val until = SystemClock.elapsedRealtime() + OBEY_MS + exposure / 1_000_000 * OBEY_FRAMES
        while (SystemClock.elapsedRealtime() < until) {
            delay(OBEY_STEP_MS)
            if (abs((camera.lastCapture.exposureNs ?: 0L) - exposure) < exposure / 10) return true
        }
        Log.i(LOG_TAG, "a câmera $cameraId não obedeceu à exposição pedida ($manual); veio ${camera.lastCapture.exposureNs} ns")
        camera.update { it.copy(manual = framing.manual) }
        return false
    }

    private fun exposureRange() = cameraId?.let { camera.characteristics(it).get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) }

    private fun isoRange(): IntRange? = cameraId?.let { camera.characteristics(it).get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) }?.let { it.lower..it.upper }

    /** Começa a somar luz; o visor mostra a foto se formando. */
    suspend fun startLight(scene: LightScene) {
        val light = lightProduct(camera.lastCapture)
        val manual = LightPlan.exposure(scene, light, isoRange() ?: 50..3_200)
        bigSurface?.let { big -> camera.setLive(listOf(big)) }
        if (manual != null && takeControl(manual)) {
            // Os quadros a caminho ainda são da exposição de antes.
            delay(LIGHT_SETTLE_MS + checkNotNull(manual.exposureNs) / 1_000_000 * 2)
        }
        pipeline.startLight(if (scene == LightScene.AGUA) LightMode.SILK else LightMode.TRAILS)
    }

    suspend fun finishLight(deviceOrientation: Int): RawPhoto? {
        val done = CompletableDeferred<StillFrame?>()
        pipeline.finishLight { done.complete(it) }
        val frame = withTimeoutOrNull(PHOTO_TIMEOUT_MS) { done.await() }
        camera.update { it.copy(manual = framing.manual) }
        bigSurface?.let { runCatching { camera.setLive(listOf(checkNotNull(viewSurface))) } }
        return frame?.let { raw(null, it, turnFor(deviceOrientation)) }
    }

    // ---------- gravação ----------

    /** O que falta para montar o plano de um clipe além do que a sessão já sabe. */
    class ClipRequest(
        val baseName: String,
        val project: String,
        val private: Boolean,
        val withAudio: Boolean,
        val audioKbps: Int,
        val gopSeconds: Double,
        val flat: Boolean,
        /** Time-lapse: quantas vezes mais rápido; zero é vídeo comum. */
        val lapseSpeed: Int = 0,
        val mic: MicRoute? = null,
    )

    /**
     * Começa a gravar. A sessão da câmera já tem tudo de que precisa: a imagem não para nem pisca. Só no aparelho que
     * não aceita a entrada do codificador na sessão ela é remontada aqui.
     */
    suspend fun startRecording(request: ClipRequest, deviceOrientation: Int) {
        check(recorder == null) { "Já está gravando." }
        val id = checkNotNull(cameraId) { "A câmera está fechada." }
        val plan = planFor(id, checkNotNull(job), request, turnFor(deviceOrientation))
        val created = ClipRecorder(context, store, pipeline, plan, clockIsBootTime, request.mic, audioHub, encoderInput.takeIf { plan.direct }, { camera.recentSensorTimestampsNs() }) { camera.lastCapture }
        created.start()
        val view = checkNotNull(viewSurface)
        try {
            when {
                plan.direct && encoderInput != null -> camera.setLive(listOf(view, created.encoderSurface))
                plan.direct -> camera.configure(SessionSpec(listOf(view, created.encoderSurface), emptyList(), directRequest(), job is CameraJob.Slow))
                plan.route == RouteKind.ALTA_VELOCIDADE -> camera.update { it.copy(fullRate = true) }
                bigSurface != null -> {
                    camera.setLive(listOf(checkNotNull(bigSurface)))
                    pipeline.onStreamSwitched()
                }
            }
        } catch (t: Throwable) {
            created.stop()
            runCatching { camera.setLive(listOf(view)) }
            throw t
        }
        recorder = created
    }

    private fun directRequest(): StreamRequest = when (val wanted = checkNotNull(job)) {
        is CameraJob.Video -> request(wanted.fps, wanted.width.toFloat() / wanted.height).copy(stabilization = wanted.steady, recipe = wanted.recipe)
        is CameraJob.Slow -> request(wanted.fps, wanted.aspect)
        else -> error("Este modo não grava vídeo.")
    }

    private fun planFor(id: String, wanted: CameraJob, request: ClipRequest, rotation: Int): ClipPlan = when (wanted) {
        is CameraJob.Video -> {
            val direct = wanted.route.kind == RouteKind.DIRETO
            // Pela GPU, o arquivo tem o tamanho do recorte da proporção escolhida; no caminho direto, o quadro inteiro.
            val (width, height) = if (direct) wanted.width to wanted.height else Aspects.croppedSize(wanted.width, wanted.height, wanted.aspect)
            ClipPlan(
                id, width, height,
                fps = if (request.lapseSpeed > 0) FormatRules.PLAYBACK_RATE else wanted.fps,
                cameraFps = if (wanted.route.kind == RouteKind.ALTA_VELOCIDADE) wanted.route.cameraFps else wanted.fps,
                wanted.mime, wanted.bitrateBps, request.gopSeconds, rotation, wanted.route.kind, wanted.recipe.id,
                withAudio = request.withAudio && request.lapseSpeed == 0, request.audioKbps, request.baseName, request.project, request.private, request.flat && !direct,
                lapseIntervalNs = if (request.lapseSpeed > 0) FormatRules.lapseIntervalNs(request.lapseSpeed) else 0L,
                beyondAnnounced = wanted.route.beyondAnnounced,
            )
        }
        is CameraJob.Slow -> ClipPlan(
            id, wanted.width, wanted.height, wanted.fps, wanted.fps, wanted.mime, wanted.bitrateBps, request.gopSeconds, rotation, RouteKind.DIRETO, "",
            withAudio = false, request.audioKbps, request.baseName, request.project, request.private,
            playbackFactor = wanted.fps.toDouble() / FormatRules.PLAYBACK_RATE,
        )
        else -> error("Este modo não grava vídeo.")
    }

    suspend fun pauseRecording() {
        val active = recorder ?: return
        active.pause()
        if (active.plan.direct) camera.setLive(listOf(checkNotNull(viewSurface)))
    }

    suspend fun resumeRecording() {
        val active = recorder ?: return
        active.resume()
        if (active.plan.direct) camera.setLive(listOf(checkNotNull(viewSurface), active.encoderSurface))
    }

    /** Marca um momento no clipe que está sendo gravado. */
    fun addMarker(label: String) {
        recorder?.addMarker(label)
    }

    /** Troca de microfone no meio da gravação. */
    fun switchMic(next: MicRoute) {
        recorder?.switchMic(next)
    }

    suspend fun stopRecording(): ClipResult? {
        val active = recorder ?: return null
        recorder = null
        val view = viewSurface
        // A câmera para de alimentar o codificador antes de ele fechar.
        if (active.plan.direct && view != null) {
            if (encoderInput != null) runCatching { camera.setLive(listOf(view)) } else runCatching { camera.configure(SessionSpec(listOf(view), emptyList(), directRequest(), job is CameraJob.Slow)) }
        }
        val result = active.stop()
        if (active.plan.route == RouteKind.ALTA_VELOCIDADE) camera.update { it.copy(fullRate = false) }
        // De volta ao fluxo pequeno: a referência final do arquivo já foi tirada do fluxo grande.
        if (!active.plan.direct && bigSurface != null && view != null) {
            runCatching { camera.setLive(listOf(view)) }
            pipeline.onStreamSwitched()
        }
        return result
    }

    fun release() {
        camera.release()
        if (pipelineStarted) pipeline.release()
        jpegReader?.close()
        photoThread.quitSafely()
    }

    private companion object {
        /** Um pedido de zoom por quadro da câmera: mais que isso só a ocuparia. */
        const val STEER_EVERY_MS = 30L
        const val LOG_TAG = "FGCine"
        const val PHOTO_FPS = 30
        const val HIGH_SPEED_VIEW_FPS = 30
        const val MAX_VIEW_WIDTH = 1_920
        const val PHOTO_TIMEOUT_MS = 8_000L

        /** Quanto ainda esperar por uma foto cujas medidas não vieram. */
        const val LATE_PHOTO_MS = 1_500L
        const val NIGHT_PATIENCE_MS = 4_000L
        const val LIGHT_SETTLE_MS = 250L

        /** Quanto esperar a câmera mostrar a exposição pedida: um tempo fixo mais alguns quadros dela. */
        const val OBEY_MS = 1_000L
        const val OBEY_FRAMES = 6
        const val OBEY_STEP_MS = 40L

        /** ISO vezes obturador (em ms) a partir do qual a cena é considerada escura: ISO 800 a 1/30 s. */
        const val DARK_SCENE_ISO_MS = 26_000.0
        const val MAX_PHOTO_METERED_NS = 125_000_000L
    }
}
