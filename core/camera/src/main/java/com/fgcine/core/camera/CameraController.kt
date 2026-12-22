package com.fgcine.core.camera

import android.annotation.SuppressLint
import android.graphics.Rect
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Surface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * A câmera pela Camera2. Tudo que mexe nela acontece numa thread só, a [thread]: quem chama de fora espera a vez,
 * e um pedido nunca pega a sessão no meio de uma troca. Quem usa garante uma operação de abrir, configurar ou
 * fechar por vez.
 *
 * Os retornos da câmera usam CompletableDeferred porque podem chegar mais de um: retomar uma corrotina duas vezes
 * derruba o app.
 */
class CameraController(private val manager: CameraManager) {
    private val thread = HandlerThread("fg-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val dispatcher = handler.asCoroutineDispatcher("fg-camera")

    private var device: CameraDevice? = null
    private var closed: CompletableDeferred<Unit>? = null
    private var session: CameraCaptureSession? = null
    private var highSpeed = false

    /** A sessão de alta velocidade precisa ser desfeita fechando a câmera: trocá-la com a câmera aberta trava o Pura 80 Pro. */
    private var needsReopen = false

    /** Quem espera a sessão atual ficar sem nenhum quadro a caminho. */
    private var idle: CompletableDeferred<Unit>? = null
    private var live: List<Surface> = emptyList()
    private var standby: List<Surface> = emptyList()
    private var stream: StreamRequest? = null
    private var characteristics: CameraCharacteristics? = null

    /** O toque para focar em andamento ou segurado. */
    private class Focus(val x: Float, val y: Float, val lock: Boolean, val generation: Int) {
        val startedAt = SystemClock.elapsedRealtime()
        var frames = 0
        var settled = false
    }

    private var focus: Focus? = null
    private var focusGeneration = 0
    private var locked = false
    private var stillFlash = StillFlash.OFF

    /** Chamado na thread da câmera quando ela cai ou fica indisponível, com o motivo para a tela. */
    @Volatile var onFailure: ((String) -> Unit)? = null

    /** O foco pedido por um toque acertou (ou desistiu), e a trava, se pedida, entrou. */
    @Volatile var onFocus: ((FocusEvent) -> Unit)? = null

    @Volatile var lastCapture = CaptureInfo()
        private set

    private val sensorStamps = LongArray(SENSOR_STAMPS)
    @Volatile private var sensorStampCount = 0L

    /** O zoom e a lente de cada um dos últimos quadros. */
    private val notes = FrameNotes()

    /**
     * O zoom que a câmera aplicou num quadro e a lente que o captou.
     * @param timestamp o carimbo do quadro; se ele ainda não foi anotado, vale o último que foi.
     */
    fun noteOf(timestamp: Long): FrameNote? = notes.of(timestamp)

    /** Já há notícia de um quadro posterior a este. */
    fun knowsAfter(timestamp: Long): Boolean = notes.newest() > timestamp

    /**
     * Os carimbos dos últimos quadros, no relógio do sensor, do mais antigo ao mais novo. Servem para conferir em
     * que relógio a imagem chega ao codificador no caminho direto, e a taxa que o sensor entrega.
     */
    fun recentSensorTimestampsNs(): LongArray {
        val count = sensorStampCount
        val size = minOf(count, SENSOR_STAMPS.toLong()).toInt()
        return LongArray(size) { sensorStamps[((count - size + it) % SENSOR_STAMPS).toInt()] }
    }

    /** A taxa do sensor agora, pelo intervalo do meio entre os últimos quadros. Zero sem quadros. */
    fun sensorFps(): Double {
        val stamps = recentSensorTimestampsNs().takeLast(FPS_WINDOW)
        if (stamps.size < 8) return 0.0
        val gaps = stamps.zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
        return if (gaps.isEmpty()) 0.0 else 1e9 / gaps[gaps.size / 2]
    }

    fun characteristics(id: String): CameraCharacteristics = manager.getCameraCharacteristics(id)

    val openId: String? get() = device?.id

    /** A câmera aberta tem flash (as frontais e algumas lentes não têm). */
    val hasFlash: Boolean get() = characteristics?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

    // ---------- abrir e fechar ----------

    /**
     * Espera a câmera do sistema responder. Ela é um programa à parte, que pode cair e levar alguns segundos para voltar;
     * nesse meio-tempo o Android diz que a câmera não existe.
     */
    suspend fun awaitService(id: String): CameraCharacteristics {
        val since = SystemClock.elapsedRealtime()
        var waited = false
        while (true) {
            val found = runCatching { manager.getCameraCharacteristics(id) }
            found.getOrNull()?.let {
                // Recém-voltada, ela ainda recusa os primeiros pedidos.
                if (waited) delay(AFTER_RETURN_MS)
                return it
            }
            if (SystemClock.elapsedRealtime() - since > SERVICE_RETURN_MS) {
                throw CameraUnavailable("A câmera do sistema parou e não voltou. Reinicie o celular.", found.exceptionOrNull())
            }
            if (!waited) Log.w(LOG_TAG, "a câmera do sistema não responde; esperando voltar", found.exceptionOrNull())
            waited = true
            delay(RETURN_POLL_MS)
        }
    }

    /** A câmera do sistema está de pé agora? */
    fun serviceAlive(id: String): Boolean = runCatching { manager.getCameraCharacteristics(id) }.isSuccess

    /** Abre a câmera, se já não for a que está aberta: trocar de modo na mesma câmera não a fecha. */
    suspend fun open(id: String) = withContext(dispatcher) {
        if (device?.id == id && !needsReopen) return@withContext
        closeDevice()
        characteristics = awaitService(id)
        var failure: Throwable? = null
        // Outro app pode ainda estar largando a câmera: insiste um pouco antes de desistir.
        for (attempt in 0 until OPEN_ATTEMPTS) {
            if (attempt > 0) delay(OPEN_RETRY_MS * attempt)
            try {
                if (attempt > 0) awaitService(id)
                openOnce(id)
                return@withContext
            } catch (t: CancellationException) {
                throw t
            } catch (t: CameraUnavailable) {
                throw t
            } catch (t: Throwable) {
                failure = t
            }
        }
        throw CameraUnavailable(describe(failure), failure)
    }

    private fun describe(t: Throwable?): String = when ((t as? CameraAccessException)?.reason) {
        CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> "Outro app está usando a câmera."
        CameraAccessException.CAMERA_DISABLED -> "A câmera está bloqueada pelo sistema."
        CameraAccessException.CAMERA_ERROR, CameraAccessException.CAMERA_DISCONNECTED -> "A câmera parou de responder."
        else -> t?.message ?: "A câmera não respondeu."
    }

    @SuppressLint("MissingPermission")
    private suspend fun openOnce(id: String) {
        val done = CompletableDeferred<Unit>()
        val opened = CompletableDeferred<CameraDevice>()
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!opened.complete(camera)) camera.close()
            }

            override fun onDisconnected(camera: CameraDevice) = lost(camera, "Outro app pegou a câmera.")

            override fun onError(camera: CameraDevice, error: Int) = lost(camera, errorText(error))

            private fun lost(camera: CameraDevice, reason: String) {
                camera.close()
                if (opened.completeExceptionally(IllegalStateException(reason))) return
                // Só a câmera em uso conta: o aviso de uma que já foi trocada não interessa a ninguém.
                if (device !== camera) return
                dropSession()
                device = null
                onFailure?.invoke(reason)
            }

            override fun onClosed(camera: CameraDevice) {
                done.complete(Unit)
            }
        }
        manager.openCamera(id, callback, handler)
        val camera = withTimeoutOrNull(OPEN_TIMEOUT_MS) { opened.await() }
        if (camera == null) {
            opened.cancel()
            error("A câmera não abriu a tempo.")
        }
        device = camera
        closed = done
    }

    private fun errorText(error: Int): String = when (error) {
        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE, CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "Outro app está usando a câmera."
        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "A câmera está bloqueada pelo sistema."
        else -> "A câmera parou de responder."
    }

    /** Espera o fechamento de verdade: abrir a mesma câmera antes disso falha. */
    suspend fun close() = withContext(dispatcher) { closeDevice() }

    private suspend fun closeDevice() {
        quiet()
        dropSession()
        needsReopen = false
        device?.let { runCatching { it.close() } }
        device = null
        closed?.let { withTimeoutOrNull(CLOSE_TIMEOUT_MS) { it.await() } }
        closed = null
    }

    /**
     * Para de pedir quadros e espera os que estão a caminho. Desfazer uma sessão no meio deles faz a câmera esperar por
     * conta própria, e a do Pura 80 Pro desiste com erro depois de alguns segundos.
     */
    private suspend fun quiet() {
        val active = session ?: return
        val done = CompletableDeferred<Unit>()
        idle = done
        try {
            if (runCatching { active.stopRepeating() }.isSuccess) withTimeoutOrNull(IDLE_TIMEOUT_MS) { done.await() }
        } finally {
            idle = null
        }
    }

    private fun dropSession() {
        if (highSpeed && session != null) needsReopen = true
        session?.let { active ->
            runCatching { active.stopRepeating() }
            runCatching { active.close() }
        }
        session = null
        live = emptyList()
        standby = emptyList()
        focus = null
        locked = false
        stillFlash = StillFlash.OFF
    }

    fun release() {
        thread.quitSafely()
    }

    // ---------- sessão ----------

    /** Monta a sessão com as saídas pedidas e começa a mandar imagem para as de [SessionSpec.live]. */
    suspend fun configure(spec: SessionSpec) = withContext(dispatcher) {
        quiet()
        val camera = checkNotNull(device) { "Câmera fechada." }
        dropSession()
        stream = spec.request
        highSpeed = spec.highSpeed
        openSession(camera, spec.live + spec.standby, spec.request)
        live = spec.live
        standby = spec.standby
        sensorStampCount = 0
        notes.clear()
        applyRequest(strict = true)
    }

    /** Para de mandar imagem sem fechar a câmera: é o começo de uma troca de modo. */
    suspend fun stop() = withContext(dispatcher) {
        quiet()
        dropSession()
    }

    private suspend fun openSession(camera: CameraDevice, outputs: List<Surface>, params: StreamRequest) {
        val configured = CompletableDeferred<CameraCaptureSession>()
        val callback = object : CameraCaptureSession.StateCallback() {
            // As sessões antigas já fecharam quando alguém espera: só a atual avisa aqui.
            override fun onReady(s: CameraCaptureSession) {
                idle?.complete(Unit)
            }

            override fun onConfigured(s: CameraCaptureSession) {
                if (!configured.complete(s)) s.close()
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                configured.completeExceptionally(IllegalStateException("O aparelho recusou esta combinação de formatos."))
            }
        }
        val type = if (highSpeed) SessionConfiguration.SESSION_HIGH_SPEED else params.recipe.sessionType
        val config = SessionConfiguration(type, outputs.map { OutputConfiguration(it) }, executor, callback)
        // A taxa e as chaves do fabricante vão junto com a abertura da sessão: é nesse momento que a câmera escolhe
        // o modo do sensor. Pedir 60 quadros só depois, com ela já aberta a 30, não muda nada.
        if (!highSpeed) {
            config.sessionParameters = camera.createCaptureRequest(if (params.photo) CameraDevice.TEMPLATE_PREVIEW else CameraDevice.TEMPLATE_RECORD).apply {
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange(params))
                applyStabilization(params.stabilization)
                applyRecipe(params)
            }.build()
        }
        camera.createCaptureSession(config)
        val created = withTimeoutOrNull(SESSION_TIMEOUT_MS) { configured.await() }
        if (created == null) {
            configured.cancel()
            error("A câmera demorou demais para responder.")
        }
        session = created
    }

    /**
     * Liga ou desliga uma saída que já está na sessão, sem reabri-la: a imagem não pisca. É como a gravação e a
     * pausa funcionam.
     */
    suspend fun setLive(surfaces: List<Surface>) = withContext(dispatcher) {
        live = surfaces
        applyRequest(strict = true)
    }

    /** Muda o que se pede sem reabrir a sessão: zoom, luz, controles manuais. */
    fun update(change: (StreamRequest) -> StreamRequest) {
        handler.post {
            val before = stream ?: return@post
            val after = change(before)
            if (after == before) return@post
            stream = after
            applyRequest()
        }
    }

    // ---------- foco ----------

    /**
     * Foca e mede a luz no ponto, em frações do quadro que a câmera entrega.
     * @param lock depois de acertar o foco e a luz ali, trava os dois.
     */
    fun focusAt(x: Float, y: Float, lock: Boolean) {
        handler.post {
            // Destrava antes: com a exposição travada, a câmera não mediria o ponto novo.
            locked = false
            val next = Focus(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f), lock, ++focusGeneration)
            focus = next
            applyRequest()
            triggerFocus(CameraMetadata.CONTROL_AF_TRIGGER_START)
            handler.postDelayed({ if (focus === next && !next.settled) settle(next, focused = false) }, FOCUS_TIMEOUT_MS)
        }
    }

    /** Solta o foco e a exposição: volta a acompanhar a cena. */
    fun releaseFocus() {
        handler.post {
            if (focus == null && !locked) return@post
            focus = null
            locked = false
            triggerFocus(CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            applyRequest()
        }
    }

    private fun watchFocus(result: TotalCaptureResult) {
        val current = focus ?: return
        if (current.settled || result.request.tag != current.generation) return
        current.frames++
        // Os primeiros quadros ainda trazem o estado de antes do toque.
        if (current.frames < FOCUS_MIN_FRAMES) return
        val af = result.get(CaptureResult.CONTROL_AF_STATE)
        val fixedFocus = (characteristics?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) <= 0f
        val afDone = fixedFocus || af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED || af == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
        val ae = result.get(CaptureResult.CONTROL_AE_STATE)
        val aeDone = ae == null || ae == CameraMetadata.CONTROL_AE_STATE_CONVERGED || ae == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED || stream?.manual?.manualExposure == true
        if (afDone && aeDone) settle(current, focused = fixedFocus || af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED)
    }

    private fun settle(current: Focus, focused: Boolean) {
        current.settled = true
        if (current.lock) {
            locked = true
            applyRequest()
        }
        onFocus?.invoke(FocusEvent(focused, current.lock))
    }

    private fun triggerFocus(trigger: Int) {
        val camera = device ?: return
        val active = session ?: return
        val params = stream ?: return
        if (highSpeed) return
        runCatching {
            val request = build(camera, live, params).apply { set(CaptureRequest.CONTROL_AF_TRIGGER, trigger) }.build()
            active.capture(request, resultCallback, handler)
        }
    }

    // ---------- foto ----------

    /**
     * Tira uma foto nas saídas indicadas, com os mesmos ajustes do visor. Mais de uma pode estar a caminho.
     * @param jpegOrientation graus para a foto abrir em pé.
     * @param onExposure o instante em que a luz da foto começa a entrar: é a hora do som e da piscada.
     * @return as medidas da foto, ou nulo se a câmera falhou.
     */
    suspend fun captureStill(targets: List<Surface>, jpegOrientation: Int, onExposure: () -> Unit = {}): TotalCaptureResult? = withContext(dispatcher) {
        val camera = device ?: return@withContext null
        val active = session ?: return@withContext null
        val params = stream ?: return@withContext null
        val done = CompletableDeferred<TotalCaptureResult?>()
        runCatching {
            val request = build(camera, targets, params, CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                set(CaptureRequest.JPEG_QUALITY, if (params.natural) NATURAL_JPEG_QUALITY else JPEG_QUALITY)
            }.build()
            active.capture(
                request,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) = onExposure()

                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        done.complete(result)
                    }

                    override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                        Log.w(LOG_TAG, "a câmera ${camera.id} falhou na foto: motivo ${failure.reason}, imagem captada ${failure.wasImageCaptured()}")
                        done.complete(null)
                    }

                    override fun onCaptureSequenceAborted(s: CameraCaptureSession, sequenceId: Int) {
                        Log.w(LOG_TAG, "a câmera ${camera.id} abandonou a foto")
                        done.complete(null)
                    }
                },
                handler,
            )
        }.onFailure {
            Log.w(LOG_TAG, "a câmera ${camera.id} recusou o pedido da foto", it)
            return@withContext null
        }
        val slack = (params.manual?.exposureNs ?: 0L) / 1_000_000 * 2
        val result = withTimeoutOrNull(STILL_TIMEOUT_MS + slack) { done.await() }
        if (result == null && !done.isCompleted) Log.w(LOG_TAG, "a câmera ${camera.id} não respondeu ao pedido da foto")
        result
    }

    /**
     * Prepara o flash: a câmera dá um clarão fraco, mede a cena com ele e decide a exposição. Sem esse preparo, a
     * foto com flash sai estourada ou escura.
     */
    suspend fun prepareFlash(mode: StillFlash) = withContext(dispatcher) {
        if (mode == StillFlash.OFF || !hasFlash || stream?.manual?.manualExposure == true) return@withContext
        val camera = device ?: return@withContext
        val active = session ?: return@withContext
        val params = stream ?: return@withContext
        stillFlash = mode
        applyRequest()
        val ready = CompletableDeferred<Unit>()
        var seenPrecapture = false
        val since = SystemClock.elapsedRealtime()
        aeWatcher = { state ->
            val waited = SystemClock.elapsedRealtime() - since
            when (state) {
                CameraMetadata.CONTROL_AE_STATE_PRECAPTURE -> seenPrecapture = true
                CameraMetadata.CONTROL_AE_STATE_CONVERGED, CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED ->
                    if (seenPrecapture || waited > PRECAPTURE_QUIET_MS) ready.complete(Unit)
                else -> Unit
            }
        }
        runCatching {
            val request = build(camera, live, params).apply { set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START) }.build()
            active.capture(request, resultCallback, handler)
        }
        withTimeoutOrNull(PRECAPTURE_TIMEOUT_MS) { ready.await() }
        aeWatcher = null
    }

    /** Volta ao visor sem flash. */
    suspend fun finishFlash() = withContext(dispatcher) {
        if (stillFlash == StillFlash.OFF) return@withContext
        stillFlash = StillFlash.OFF
        val camera = device ?: return@withContext
        val active = session ?: return@withContext
        val params = stream ?: return@withContext
        runCatching {
            val request = build(camera, live, params).apply { set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL) }.build()
            active.capture(request, resultCallback, handler)
        }
        applyRequest()
    }

    private var aeWatcher: ((Int?) -> Unit)? = null

    // ---------- resultados ----------

    private val resultCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) {
            val count = sensorStampCount
            sensorStamps[(count % SENSOR_STAMPS).toInt()] = timestamp
            sensorStampCount = count + 1
        }

        // Algumas câmeras adiantam parte das medidas antes de a imagem ficar pronta: a lente e o zoom interessam já.
        override fun onCaptureProgressed(s: CameraCaptureSession, r: CaptureRequest, partial: CaptureResult) = note(r, partial, complete = false)

        private fun note(request: CaptureRequest, result: CaptureResult, complete: Boolean) {
            val stamp = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
            val zoom = if (Build.VERSION.SDK_INT >= 30) result.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: request.get(CaptureRequest.CONTROL_ZOOM_RATIO) else croppedZoom(result)
            val lens = runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull()
            // Uma parte sem a lente não diz nada: espera-se a medida inteira.
            if (complete || lens != null) notes.add(FrameNote(stamp, zoom ?: 1f, lens))
        }

        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            note(r, result, complete = true)
            lastCapture = CaptureInfo(
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                focalLengthMm = result.get(CaptureResult.LENS_FOCAL_LENGTH),
                activeLens = runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull(),
                focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                afState = result.get(CaptureResult.CONTROL_AF_STATE),
                edgeMode = result.get(CaptureResult.EDGE_MODE),
                noiseMode = result.get(CaptureResult.NOISE_REDUCTION_MODE),
                aeState = result.get(CaptureResult.CONTROL_AE_STATE),
                awbMode = result.get(CaptureResult.CONTROL_AWB_MODE),
                apertureF = result.get(CaptureResult.LENS_APERTURE),
                faces = if (stream?.faces == true) faces(result) else emptyList(),
            )
            watchFocus(result)
            aeWatcher?.invoke(result.get(CaptureResult.CONTROL_AE_STATE))
        }
    }

    /** Antes do Android 11 o zoom é um recorte do sensor. */
    private fun croppedZoom(result: CaptureResult): Float? {
        val whole = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.width() ?: return null
        val seen = result.get(CaptureResult.SCALER_CROP_REGION)?.width()?.takeIf { it > 0 } ?: return null
        return whole.toFloat() / seen
    }

    private fun faces(result: TotalCaptureResult): List<FaceBox> {
        val active = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return emptyList()
        val params = stream ?: return emptyList()
        val (fw, fh) = SensorGeometry.visible(active.width().toFloat() / active.height(), params.streamAspect)
        return result.get(CaptureResult.STATISTICS_FACES).orEmpty().map { face ->
            fun fraction(value: Int, size: Int, visible: Float) = ((value.toFloat() / size - 0.5f) / visible + 0.5f).coerceIn(0f, 1f)
            FaceBox(
                fraction(face.bounds.left, active.width(), fw), fraction(face.bounds.top, active.height(), fh),
                fraction(face.bounds.right, active.width(), fw), fraction(face.bounds.bottom, active.height(), fh),
                face.score,
            )
        }.filter { it.area > 0f }
    }

    // ---------- pedidos ----------

    /** @param strict quem chamou está esperando e trata a falha; sem isso, ela só é avisada se a câmera ainda é a mesma. */
    private fun applyRequest(strict: Boolean = false) {
        // Parando: um ajuste agora religaria os quadros que se está esperando acabarem.
        if (idle != null && !strict) return
        val camera = device ?: return
        val active = session ?: return
        val params = stream ?: return
        try {
            val request = build(camera, live, params).build()
            if (active is CameraConstrainedHighSpeedCaptureSession) {
                active.setRepeatingBurst(active.createHighSpeedRequestList(request), resultCallback, handler)
            } else {
                active.setRepeatingRequest(request, resultCallback, handler)
            }
        } catch (t: Throwable) {
            if (strict) throw t
            // A sessão pode ter acabado de fechar numa troca: isso não é falha.
            if (session === active && device === camera && t !is IllegalStateException) onFailure?.invoke("A câmera não aceitou o ajuste.")
        }
    }

    private fun build(
        camera: CameraDevice,
        surfaces: List<Surface>,
        params: StreamRequest,
        template: Int = if (params.photo) CameraDevice.TEMPLATE_PREVIEW else CameraDevice.TEMPLATE_RECORD,
    ): CaptureRequest.Builder {
        val chars = checkNotNull(characteristics)
        return camera.createCaptureRequest(template).apply {
            surfaces.forEach { addTarget(it) }
            focus?.let { setTag(it.generation) }
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange(params))
            set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            applyStabilization(params.stabilization)
            applyZoom(chars, params.zoomRatio)
            applyRecipe(params)
            applyLight(params)
            applyFocusMode(chars, params)
            if (locked) {
                set(CaptureRequest.CONTROL_AE_LOCK, true)
                set(CaptureRequest.CONTROL_AWB_LOCK, true)
            }
            val bias = params.manual?.evSteps?.takeIf { it != 0 } ?: params.exposureBias
            if (bias != 0) set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.clamp(bias) ?: bias)
            if (params.recipe.manualTiming && params.manual?.manualExposure != true) applyExposure(chars, ManualControls(), params)
            params.manual?.let { applyManual(chars, it, params) }
            if (params.natural) applyNatural(chars)
            if (params.faces) {
                val modes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
                if (modes?.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true) {
                    set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE)
                }
            }
        }
    }

    /**
     * No vídeo a taxa é fixa. Na foto é uma faixa: com taxa fixa, a câmera não deixa a luz entrar por mais de 1/30 s
     * e tudo sai escuro e com ruído à noite.
     */
    private fun fpsRange(params: StreamRequest): Range<Int> {
        if (highSpeed) {
            // Só o visor: a câmera manda 30 por segundo. Com o codificador junto, a taxa cheia.
            return if (live.size > 1 || params.fullRate) Range(params.fps, params.fps) else Range(HIGH_SPEED_PREVIEW_FPS, params.fps)
        }
        if (!params.photo) return Range(params.fps, params.fps)
        val ranges = characteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        return ranges.filter { it.upper == params.fps }.minByOrNull { it.lower } ?: Range(params.fps, params.fps)
    }

    private fun CaptureRequest.Builder.applyLight(params: StreamRequest) {
        val flash = stillFlash
        set(
            CaptureRequest.CONTROL_AE_MODE,
            when (flash) {
                StillFlash.AUTO -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                StillFlash.ON -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                StillFlash.OFF -> CameraMetadata.CONTROL_AE_MODE_ON
            },
        )
        if (hasFlash && flash == StillFlash.OFF) {
            set(CaptureRequest.FLASH_MODE, if (params.torch) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF)
        }
    }

    private fun CaptureRequest.Builder.applyFocusMode(chars: CameraCharacteristics, params: StreamRequest) {
        val modes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        fun prefer(vararg wanted: Int): Int? = wanted.firstOrNull { modes?.contains(it) == true }
        val point = focus
        val mode = when {
            point != null -> prefer(CameraMetadata.CONTROL_AF_MODE_AUTO, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            params.macro -> prefer(CameraMetadata.CONTROL_AF_MODE_MACRO, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            params.photo -> prefer(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            else -> prefer(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CameraMetadata.CONTROL_AF_MODE_AUTO)
        }
        if (mode != null) set(CaptureRequest.CONTROL_AF_MODE, mode)
        if (point != null) applyRegions(chars, point.x, point.y, params.streamAspect)
    }

    private fun CaptureRequest.Builder.applyRegions(chars: CameraCharacteristics, x: Float, y: Float, streamAspect: Float) {
        val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        // O ponto vem em frações da imagem; o sensor é mais alto que uma imagem 16:9, e a conta precisa saber disso.
        val (fw, fh) = SensorGeometry.visible(active.width().toFloat() / active.height(), streamAspect)
        val size = minOf(active.width(), active.height()) / FOCUS_REGION_DIVISOR
        val centerX = (active.width() * (0.5f + (x - 0.5f) * fw)).toInt()
        val centerY = (active.height() * (0.5f + (y - 0.5f) * fh)).toInt()
        val left = (centerX - size / 2).coerceIn(0, active.width() - size)
        val top = (centerY - size / 2).coerceIn(0, active.height() - size)
        val region = arrayOf(MeteringRectangle(left, top, size, size, MeteringRectangle.METERING_WEIGHT_MAX - 1))
        if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) set(CaptureRequest.CONTROL_AF_REGIONS, region)
        if ((chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) set(CaptureRequest.CONTROL_AE_REGIONS, region)
    }

    /** O modo Pro por cima do automático: só o que foi escolhido sai do automático. */
    private fun CaptureRequest.Builder.applyManual(chars: CameraCharacteristics, manual: ManualControls, params: StreamRequest) {
        if (manual.manualExposure) applyExposure(chars, manual, params)
        manual.kelvin?.let { kelvin ->
            WhiteBalance.nearest(kelvin, chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES))?.let { set(CaptureRequest.CONTROL_AWB_MODE, it.first) }
        }
        manual.focusDiopters?.let { distance ->
            val near = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            if (near > 0f) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                set(CaptureRequest.LENS_FOCUS_DISTANCE, distance.coerceIn(0f, near))
            }
        }
    }

    private fun CaptureRequest.Builder.applyExposure(chars: CameraCharacteristics, manual: ManualControls, params: StreamRequest) {
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val iso = manual.iso ?: params.meteredIso ?: lastCapture.iso ?: DEFAULT_ISO
        val wanted = (manual.exposureNs ?: params.meteredExposureNs ?: lastCapture.exposureNs ?: DEFAULT_EXPOSURE_NS).let { exposureRange?.clamp(it) ?: it }
        val nominal = 1_000_000_000L / params.fps.coerceAtLeast(1)
        // No vídeo o obturador não passa da duração do quadro, senão a taxa cai. Na foto pode: o visor fica mais lento.
        val frame = if (params.photo) maxOf(nominal, wanted) else nominal
        set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        set(CaptureRequest.SENSOR_SENSITIVITY, isoRange?.clamp(iso) ?: iso)
        set(CaptureRequest.SENSOR_EXPOSURE_TIME, wanted.coerceAtMost(frame))
        set(CaptureRequest.SENSOR_FRAME_DURATION, frame)
    }

    /**
     * O mínimo de processamento que a Camera2 deixa pedir: sem realce de bordas e redução de ruído mínima. Aparelhos
     * que não respeitam simplesmente ignoram; o autodiagnóstico mede.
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

    private fun CaptureRequest.Builder.applyRecipe(params: StreamRequest) {
        params.recipe.tags.forEach { (name, value) -> VendorTags.set(this, name, value) }
    }

    private fun CaptureRequest.Builder.applyStabilization(enabled: Boolean) {
        val chars = characteristics ?: return
        val video = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        val on = CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
        if (video?.contains(on) == true) {
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, if (enabled) on else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }
        // A estabilização ótica não corta a imagem nem atrasa: fica sempre ligada.
        val optical = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        if (optical?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) {
            set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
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
        val zoom = ratio.coerceIn(1f, chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
        val width = (active.width() / zoom).toInt()
        val height = (active.height() / zoom).toInt()
        val left = active.left + (active.width() - width) / 2
        val top = active.top + (active.height() - height) / 2
        set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + width, top + height))
    }

    // ---------- investigação ----------

    /** Quais chaves de fabricante a câmera aberta aceita. Nada é enviado a ela: só se monta um pedido. */
    suspend fun knownVendorKeys(names: List<String>): List<String> = withContext(dispatcher) {
        val camera = device ?: return@withContext emptyList()
        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        names.filter { name ->
            VendorTags.set(builder, name, VendorValue.Number(0)) || VendorTags.set(builder, name, VendorValue.Small(0)) || VendorTags.set(builder, name, VendorValue.Numbers(listOf(0, 0)))
        }
    }

    /** O que a câmera declara nas chaves próprias da Huawei. */
    fun vendorCapabilities(id: String): Map<String, List<Int>> {
        val chars = manager.getCameraCharacteristics(id)
        return HuaweiKeys.capabilityInts.mapNotNull { name -> VendorTags.readInts(chars, name)?.let { name to it } }.toMap() +
            HuaweiKeys.capabilityBytes.mapNotNull { name -> VendorTags.readBytes(chars, name)?.let { name to it } }
    }

    private companion object {
        const val SENSOR_STAMPS = 256
        const val FPS_WINDOW = 60
        const val LOG_TAG = "FGCine"
        const val OPEN_ATTEMPTS = 4
        const val OPEN_RETRY_MS = 250L
        const val OPEN_TIMEOUT_MS = 4_000L
        const val SESSION_TIMEOUT_MS = 5_000L
        const val CLOSE_TIMEOUT_MS = 3_000L

        /** Um quadro de luz longa dura até 1 s: a espera cobre um deles. */
        const val IDLE_TIMEOUT_MS = 1_500L
        const val SERVICE_RETURN_MS = 25_000L
        const val RETURN_POLL_MS = 400L
        const val AFTER_RETURN_MS = 1_500L
        const val FOCUS_TIMEOUT_MS = 1_600L
        const val FOCUS_MIN_FRAMES = 5
        const val FOCUS_REGION_DIVISOR = 6
        const val HIGH_SPEED_PREVIEW_FPS = 30
        const val JPEG_QUALITY: Byte = 97
        const val NATURAL_JPEG_QUALITY: Byte = 100
        const val STILL_TIMEOUT_MS = 6_000L
        const val PRECAPTURE_TIMEOUT_MS = 1_800L
        const val PRECAPTURE_QUIET_MS = 500L
        const val DEFAULT_ISO = 100
        const val DEFAULT_EXPOSURE_NS = 10_000_000L
    }
}

/** A câmera não abriu: outro app a usa, o sistema a bloqueou ou ela não responde. Tentar de novo na hora não ajuda. */
class CameraUnavailable(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** Que parte do sensor uma imagem de outra proporção mostra. */
object SensorGeometry {
    /** @return a fração da largura e da altura do sensor que aparece, sempre pelo centro. */
    fun visible(sensorAspect: Float, streamAspect: Float): Pair<Float, Float> = when {
        abs(sensorAspect - streamAspect) < 0.01f -> 1f to 1f
        streamAspect > sensorAspect -> 1f to sensorAspect / streamAspect
        else -> streamAspect / sensorAspect to 1f
    }
}
