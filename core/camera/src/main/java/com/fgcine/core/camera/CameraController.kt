package com.fgcine.core.camera

import android.annotation.SuppressLint
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

/**
 * Controles manuais do modo Pro. Nulo deixa o automático cuidar daquilo.
 * @param awbMode um dos CONTROL_AWB_MODE_* da Camera2.
 * @param focusDiopters 0 é infinito; quanto maior, mais perto.
 */
data class ManualControls(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val evSteps: Int = 0,
    val awbMode: Int? = null,
    val focusDiopters: Float? = null,
) {
    val manualExposure: Boolean get() = iso != null || exposureNs != null
}

/** O que se pede à câmera durante a transmissão para a GPU. */
data class StreamRequest(
    val fps: Int,
    val stabilization: Boolean,
    val zoomRatio: Float = 1f,
    val vendorFpsTag: String? = null,
    val sessionTags: Map<String, Int> = emptyMap(),
    val manual: ManualControls? = null,
    /** Foto: a sessão usa o modelo de prévia, que responde mais rápido ao enquadrar. */
    val photo: Boolean = false,
    /** Lente macro: o foco automático procura de perto primeiro. */
    val macro: Boolean = false,
    /** Foto natural: sem nitidez extra, redução de ruído mínima, JPEG na qualidade máxima. */
    val natural: Boolean = false,
    /** Luz contínua (lanterna), se a câmera tiver flash. */
    val torch: Boolean = false,
    /** Compensação de exposição do toque no visor, em passos da câmera. Não vale com exposição manual. */
    val exposureBias: Int = 0,
)

/**
 * Medidas do último quadro, para o arquivo de metadados do clipe e para o macro automático.
 * @param focusDiopters distância do foco em dioptrias (1 / metros): quanto maior, mais perto.
 * @param afState um dos CONTROL_AF_STATE_*.
 */
data class CaptureInfo(
    val iso: Int?,
    val exposureNs: Long?,
    val focalLengthMm: Float?,
    val activeLens: String?,
    val focusDiopters: Float? = null,
    val afState: Int? = null,
    /** O que a câmera diz ter aplicado de nitidez e de redução de ruído (para conferir a foto natural). */
    val edgeMode: Int? = null,
    val noiseMode: Int? = null,
    /** Um dos CONTROL_AE_STATE_*: diz, entre outras coisas, se a cena pede flash. */
    val aeState: Int? = null,
)

/**
 * Sessão Camera2. No caminho normal há uma única saída, a textura da GPU: a gravação não muda
 * a sessão, então começar a gravar não interrompe nem atrasa a imagem. No caminho direto, o
 * codificador entra como segunda saída ao começar a gravar.
 *
 * Os retornos da câmera usam CompletableDeferred porque podem chegar mais de um: a sonda
 * mostrou no emulador que retomar uma corrotina duas vezes derruba o app.
 */
private const val SENSOR_STAMPS = 256

class CameraController(private val manager: CameraManager) {
    private val thread = HandlerThread("fg-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    private var device: CameraDevice? = null
    private var closed: CompletableDeferred<Unit>? = null
    private var session: CameraCaptureSession? = null
    private var targets: List<Surface> = emptyList()
    private var extraOutputs: List<Surface> = emptyList()
    private var stream: StreamRequest? = null
    private var characteristics: CameraCharacteristics? = null
    private var focusRegion: FloatArray? = null
    private var locked = false

    /** Chamado na thread da câmera quando ela cai ou fica indisponível. */
    @Volatile var onFailure: ((String) -> Unit)? = null

    @Volatile var lastCapture = CaptureInfo(null, null, null, null, null, null)
        private set

    private val resetFocus = Runnable {
        focusRegion = null
        applyRequest()
    }

    private val sensorStamps = LongArray(SENSOR_STAMPS)
    @Volatile private var sensorStampCount = 0

    /**
     * Os carimbos dos últimos quadros, no relógio do sensor, sem ordem. Servem para conferir em que relógio
     * a imagem chega ao codificador no caminho direto.
     */
    fun recentSensorTimestampsNs(): LongArray = sensorStamps.copyOf(minOf(sensorStampCount, SENSOR_STAMPS))

    private val resultCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) {
            val count = sensorStampCount
            sensorStamps[count % SENSOR_STAMPS] = timestamp
            sensorStampCount = if (count >= SENSOR_STAMPS * 2) SENSOR_STAMPS + (count + 1) % SENSOR_STAMPS else count + 1
        }

        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            lastCapture = CaptureInfo(
                result.get(CaptureResult.SENSOR_SENSITIVITY),
                result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                result.get(CaptureResult.LENS_FOCAL_LENGTH),
                activeLens(result),
                result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                result.get(CaptureResult.CONTROL_AF_STATE),
                result.get(CaptureResult.EDGE_MODE),
                result.get(CaptureResult.NOISE_REDUCTION_MODE),
                result.get(CaptureResult.CONTROL_AE_STATE),
            )
        }
    }

    private fun activeLens(result: TotalCaptureResult): String? = runCatching {
        result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
    }.getOrNull()

    @SuppressLint("MissingPermission")
    suspend fun open(id: String) {
        close()
        val done = CompletableDeferred<Unit>()
        val opened = CompletableDeferred<CameraDevice>()
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!opened.complete(camera)) camera.close()
            }

            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                if (!opened.completeExceptionally(IllegalStateException("A câmera foi desconectada."))) {
                    onFailure?.invoke("A câmera foi desconectada.")
                }
            }

            override fun onError(camera: CameraDevice, error: Int) {
                camera.close()
                if (!opened.completeExceptionally(IllegalStateException("Erro $error ao abrir a câmera."))) {
                    onFailure?.invoke("A câmera parou de responder (erro $error).")
                }
            }

            override fun onClosed(camera: CameraDevice) {
                done.complete(Unit)
            }
        }
        characteristics = manager.getCameraCharacteristics(id)
        manager.openCamera(id, callback, handler)
        val camera = withTimeoutOrNull(OPEN_TIMEOUT_MS) { opened.await() }
        if (camera == null) {
            opened.cancel()
            error("A câmera não abriu a tempo.")
        }
        device = camera
        closed = done
    }

    /**
     * @param stillOutputs saídas que entram na sessão mas não na repetição, como o JPEG das fotos ou o
     * fluxo grande da gravação, que só passa a receber quadros com [retarget].
     */
    suspend fun startStream(surfaces: List<Surface>, request: StreamRequest, stillOutputs: List<Surface> = emptyList()) {
        stream = request
        extraOutputs = stillOutputs
        openSession(surfaces)
        focusRegion = null
        locked = false
        handler.post { applyRequest() }
    }

    /**
     * Passa a mandar quadros para outras saídas já configuradas na sessão, sem reabri-la: a imagem não
     * pisca. Usado para ligar o fluxo grande só durante a gravação.
     */
    suspend fun retarget(surfaces: List<Surface>) {
        val done = CompletableDeferred<Unit>()
        handler.post {
            targets = surfaces
            applyRequest()
            done.complete(Unit)
        }
        done.await()
    }

    /** Troca as saídas mantendo o que foi pedido, inclusive foco e exposição travados. */
    suspend fun changeOutputs(surfaces: List<Surface>) {
        openSession(surfaces)
        handler.post { applyRequest() }
    }

    private suspend fun openSession(surfaces: List<Surface>) {
        val camera = checkNotNull(device) { "Câmera fechada." }
        stopStream()
        val configured = CompletableDeferred<CameraCaptureSession>()
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (!configured.complete(s)) s.close()
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                configured.completeExceptionally(IllegalStateException("O aparelho recusou essa configuração de vídeo."))
            }
        }
        val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, (surfaces + extraOutputs).map { OutputConfiguration(it) }, executor, callback)
        stream?.takeIf { it.sessionTags.isNotEmpty() }?.let { params ->
            config.sessionParameters = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(params.fps, params.fps))
                applySessionTags(params)
            }.build()
        }
        camera.createCaptureSession(config)
        val created = withTimeoutOrNull(SESSION_TIMEOUT_MS) { configured.await() }
        if (created == null) {
            configured.cancel()
            error("A sessão da câmera não abriu a tempo.")
        }
        session = created
        targets = surfaces
    }

    /** Troca os controles manuais sem reabrir a sessão. */
    fun setManual(manual: ManualControls?) {
        handler.post {
            stream = stream?.copy(manual = manual)
            applyRequest()
        }
    }

    /** A câmera aberta tem flash (as frontais e algumas lentes não têm). */
    val hasFlash: Boolean get() = characteristics?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

    /** Liga ou desliga a luz contínua sem reabrir a sessão. */
    fun setTorch(on: Boolean) {
        handler.post {
            stream = stream?.copy(torch = on)
            applyRequest()
        }
    }

    /** Clareia ou escurece a imagem automática, em passos da câmera (ver [exposureCompensation]). */
    fun setExposureBias(steps: Int) {
        handler.post {
            stream = stream?.copy(exposureBias = steps)
            applyRequest()
        }
    }

    /**
     * Tira uma foto na saída indicada, com os mesmos ajustes do visor.
     * @param jpegOrientation graus para a foto abrir em pé.
     */
    suspend fun captureStill(target: Surface, jpegOrientation: Int): Boolean {
        val camera = device ?: return false
        val active = session ?: return false
        val done = CompletableDeferred<Boolean>()
        handler.post {
            runCatching {
                // Lido na thread da câmera: é o pedido em vigor, já com a luz do flash se ela foi ligada para a foto.
                val params = checkNotNull(stream)
                val request = build(camera, listOf(target), params, trigger = false, template = CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                    set(CaptureRequest.JPEG_QUALITY, if (params.natural) NATURAL_JPEG_QUALITY else JPEG_QUALITY)
                }.build()
                active.capture(
                    request,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                            done.complete(true)
                        }

                        override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: android.hardware.camera2.CaptureFailure) {
                            done.complete(false)
                        }
                    },
                    handler,
                )
            }.onFailure { done.complete(false) }
        }
        return withTimeoutOrNull(STILL_TIMEOUT_MS) { done.await() } ?: false
    }

    /** Faixa da compensação de exposição em passos, e o tamanho de cada passo em EV. */
    fun exposureCompensation(): Pair<IntRange, Float> {
        val chars = characteristics ?: return 0..0 to 0f
        val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return 0..0 to 0f
        val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        return range.lower..range.upper to step
    }

    /** Zoom contínuo: dentro da câmera lógica, o próprio aparelho troca de lente. */
    fun setZoom(ratio: Float) {
        handler.post {
            stream = stream?.copy(zoomRatio = ratio)
            applyRequest()
        }
    }

    /** Foca e mede no ponto, em coordenadas do quadro do sensor (0 a 1). Volta ao contínuo depois de alguns segundos. */
    fun focusAt(x: Float, y: Float) {
        handler.post {
            focusRegion = floatArrayOf(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
            handler.removeCallbacks(resetFocus)
            applyRequest()
            triggerFocus()
            if (!locked) handler.postDelayed(resetFocus, FOCUS_HOLD_MS)
        }
    }

    /** Trava foco e exposição (AE/AF Lock), ou solta. */
    fun setLock(lock: Boolean) {
        handler.post {
            locked = lock
            handler.removeCallbacks(resetFocus)
            if (!lock) focusRegion = null
            applyRequest()
        }
    }

    private fun applyRequest() {
        val camera = device ?: return
        val active = session ?: return
        val params = stream ?: return
        try {
            active.setRepeatingRequest(build(camera, targets, params, trigger = false).build(), resultCallback, handler)
        } catch (t: Throwable) {
            onFailure?.invoke("Não foi possível atualizar a câmera: ${t.message}")
        }
    }

    private fun triggerFocus() {
        val camera = device ?: return
        val active = session ?: return
        val params = stream ?: return
        runCatching { active.capture(build(camera, targets, params, trigger = true).build(), resultCallback, handler) }
    }

    private fun build(
        camera: CameraDevice,
        surfaces: List<Surface>,
        params: StreamRequest,
        trigger: Boolean,
        template: Int = if (params.photo) CameraDevice.TEMPLATE_PREVIEW else CameraDevice.TEMPLATE_RECORD,
    ): CaptureRequest.Builder {
        val chars = checkNotNull(characteristics)
        return camera.createCaptureRequest(template).apply {
            surfaces.forEach { addTarget(it) }
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(params.fps, params.fps))
            set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            applyStabilization(chars, params.stabilization)
            applyZoom(chars, params.zoomRatio)
            applyVendorFps(params)
            applySessionTags(params)
            if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                set(CaptureRequest.FLASH_MODE, if (params.torch) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF)
            }
            if (params.exposureBias != 0) {
                val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, range?.clamp(params.exposureBias) ?: params.exposureBias)
            }
            val region = focusRegion
            if (region != null) {
                applyRegions(chars, region[0], region[1])
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
                if (trigger) set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            } else if (!locked) {
                val macroAf = params.macro && chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CameraMetadata.CONTROL_AF_MODE_MACRO) == true
                set(
                    CaptureRequest.CONTROL_AF_MODE,
                    when {
                        macroAf -> CameraMetadata.CONTROL_AF_MODE_MACRO
                        params.photo -> CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                        else -> CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                    },
                )
            }
            if (locked) {
                set(CaptureRequest.CONTROL_AE_LOCK, true)
                set(CaptureRequest.CONTROL_AWB_LOCK, true)
                if (region == null) set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            }
            params.manual?.let { applyManual(chars, it, params.fps, params.photo) }
            if (params.natural) applyNatural(chars)
        }
    }

    /**
     * O mínimo de processamento que a Camera2 deixa pedir: sem realce de bordas e redução de ruído
     * mínima (ou desligada). Aparelhos que não respeitam simplesmente ignoram; o autodiagnóstico mede.
     */
    private fun CaptureRequest.Builder.applyNatural(chars: CameraCharacteristics) {
        val edges = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
        if (edges?.contains(CameraMetadata.EDGE_MODE_OFF) == true) set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
        val noise = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        when {
            noise?.contains(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL) == true -> set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL)
            noise?.contains(CameraMetadata.NOISE_REDUCTION_MODE_FAST) == true -> set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
        }
    }

    /** O modo Pro por cima do automático: só o que foi escolhido sai do automático. */
    private fun CaptureRequest.Builder.applyManual(chars: CameraCharacteristics, manual: ManualControls, fps: Int, photo: Boolean) {
        if (manual.manualExposure) {
            val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val wanted = manual.exposureNs ?: lastCapture.exposureNs ?: DEFAULT_EXPOSURE_NS
            // Na foto o obturador pode passar da duração do quadro (fotos noturnas no tripé): o visor fica mais lento.
            val frameNs = if (photo) maxOf(1_000_000_000L / fps.coerceAtLeast(1), exposureRange?.clamp(wanted) ?: wanted) else 1_000_000_000L / fps.coerceAtLeast(1)
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val iso = manual.iso ?: lastCapture.iso ?: DEFAULT_ISO
            val exposure = manual.exposureNs ?: lastCapture.exposureNs ?: DEFAULT_EXPOSURE_NS
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_SENSITIVITY, isoRange?.clamp(iso) ?: iso)
            // O obturador não pode passar da duração do quadro, senão a taxa cai.
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, (exposureRange?.clamp(exposure) ?: exposure).coerceAtMost(frameNs))
            set(CaptureRequest.SENSOR_FRAME_DURATION, frameNs)
        } else if (manual.evSteps != 0) {
            val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, range?.clamp(manual.evSteps) ?: manual.evSteps)
        }
        manual.awbMode?.let { mode ->
            if (chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.contains(mode) == true) set(CaptureRequest.CONTROL_AWB_MODE, mode)
        }
        manual.focusDiopters?.let { distance ->
            val min = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            if (min > 0f) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                set(CaptureRequest.LENS_FOCUS_DISTANCE, distance.coerceIn(0f, min))
            }
        }
    }

    private fun CaptureRequest.Builder.applyVendorFps(params: StreamRequest) {
        params.vendorFpsTag?.let { setVendorInt(it, params.fps) }
    }

    private fun CaptureRequest.Builder.applySessionTags(params: StreamRequest) {
        params.sessionTags.forEach { (tag, value) -> setVendorInt(tag, value) }
    }

    /** As chaves do fabricante não vêm na lista pública: são criadas pelo nome. Se o aparelho não a conhecer, o pedido segue sem ela. */
    private fun CaptureRequest.Builder.setVendorInt(tag: String, value: Int) {
        runCatching {
            val constructor = CaptureRequest.Key::class.java.getConstructor(String::class.java, Class::class.java)
            @Suppress("UNCHECKED_CAST")
            set(constructor.newInstance(tag, Int::class.javaObjectType) as CaptureRequest.Key<Int>, value)
        }
    }

    private fun CaptureRequest.Builder.applyStabilization(chars: CameraCharacteristics, enabled: Boolean) {
        val videoModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        if (videoModes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true) {
            set(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (enabled) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
            )
        }
        val ois = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        if (ois?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true && ois.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)) {
            set(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (enabled) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF,
            )
        }
    }

    private fun CaptureRequest.Builder.applyZoom(chars: CameraCharacteristics, ratio: Float) {
        if (Build.VERSION.SDK_INT >= 30) {
            val range = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) {
                set(CaptureRequest.CONTROL_ZOOM_RATIO, ratio.coerceIn(range.lower, range.upper))
                return
            }
        }
        val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val maxZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val zoom = ratio.coerceIn(1f, maxZoom)
        val width = (active.width() / zoom).toInt()
        val height = (active.height() / zoom).toInt()
        val left = active.left + (active.width() - width) / 2
        val top = active.top + (active.height() - height) / 2
        set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + width, top + height))
    }

    private fun CaptureRequest.Builder.applyRegions(chars: CameraCharacteristics, x: Float, y: Float) {
        val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val size = minOf(active.width(), active.height()) / FOCUS_REGION_DIVISOR
        val centerX = (active.width() * x).toInt()
        val centerY = (active.height() * y).toInt()
        val left = (centerX - size / 2).coerceIn(0, active.width() - size)
        val top = (centerY - size / 2).coerceIn(0, active.height() - size)
        val region = arrayOf(MeteringRectangle(left, top, size, size, MeteringRectangle.METERING_WEIGHT_MAX - 1))
        if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) set(CaptureRequest.CONTROL_AF_REGIONS, region)
        if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) set(CaptureRequest.CONTROL_AE_REGIONS, region)
    }

    /** A última foto pode chegar depois do fim da sessão: quem chama cuida de esperar. */
    private fun stopStream() {
        handler.removeCallbacks(resetFocus)
        session?.let { active ->
            runCatching { active.stopRepeating() }
            runCatching { active.close() }
        }
        session = null
        targets = emptyList()
    }

    /** Espera o fechamento de verdade: abrir a mesma câmera antes disso falha. */
    suspend fun close() {
        stopStream()
        device?.let { runCatching { it.close() } }
        device = null
        closed?.let { withTimeoutOrNull(CLOSE_TIMEOUT_MS) { it.await() } }
        closed = null
    }

    fun release() {
        thread.quitSafely()
    }

    private companion object {
        const val OPEN_TIMEOUT_MS = 4_000L
        const val SESSION_TIMEOUT_MS = 5_000L
        const val CLOSE_TIMEOUT_MS = 3_000L
        const val FOCUS_HOLD_MS = 5_000L
        const val FOCUS_REGION_DIVISOR = 6
        const val JPEG_QUALITY: Byte = 95
        const val NATURAL_JPEG_QUALITY: Byte = 100
        const val STILL_TIMEOUT_MS = 6_000L
        const val DEFAULT_ISO = 100
        const val DEFAULT_EXPOSURE_NS = 10_000_000L
    }
}
