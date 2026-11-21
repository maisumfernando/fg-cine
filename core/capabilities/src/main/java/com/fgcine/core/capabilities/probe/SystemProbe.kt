package com.fgcine.core.capabilities.probe

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.view.Display
import androidx.annotation.RequiresApi
import com.fgcine.core.capabilities.model.SystemFacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** O recorte da tela precisa ser lido da janela já aberta, por isso vem da Activity. */
data class DisplaySnapshot(
    val cutoutRects: List<String> = emptyList(),
    val safeInsets: String = "",
    val waterfallInsets: String = "",
    val rotation: Int = 0,
)

/**
 * Fabricante, sistema, GPU, tela, sensores, temperatura e o motor de câmera da Huawei.
 * Cada leitura é isolada: uma que falhe vira um item em "problemas" e as outras seguem.
 */
internal class SystemProbe(private val context: Context, private val snapshot: DisplaySnapshot) {

    private val packageManager = context.packageManager
    private val problems = ArrayList<String>()

    private val huaweiEnginePackages = listOf(
        "com.huawei.camera", "com.huawei.camerakit", "com.huawei.camerakit.impl", "com.huawei.camerakit.service",
        "com.huawei.hiai", "com.huawei.hiaction", "com.huawei.hwcamera",
    )
    private val huaweiEngineClasses = listOf(
        "com.huawei.camerakit.api.CameraKit", "com.huawei.camera.camerakit.CameraKit",
        "com.huawei.emui.himedia.camera.HwCamera", "com.huawei.hms.mlsdk.common.MLApplication",
        "com.huawei.hiai.vision.common.VisionBase",
    )
    private val interestingPackage = Regex("camera|hms|huawei|hwid|hisi|kirin|hiai|mindspore|ohos|harmony", RegexOption.IGNORE_CASE)
    private val interestingProperty = Regex("emui|hw_sc|hwcamera|camera|kirin|hisi|harmony|ohos|magic", RegexOption.IGNORE_CASE)
    private val privateProperty = Regex("serial|imei|meid|mac|bssid|phone|iccid", RegexOption.IGNORE_CASE)

    private inline fun <T> attempt(label: String, fallback: T, read: () -> T): T = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        problems += "$label: ${t.describe()}"
        fallback
    }

    suspend fun probe(): Pair<SystemFacts, JsonElement> {
        val gl = try {
            guarded("gpu", 8_000) { GlProbe.probe() }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            problems += "gpu: ${t.describe()}"
            null
        }

        val display = attempt("tela", null) { context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) }
        val metrics = android.util.DisplayMetrics()
        attempt("tamanho da tela", Unit) {
            @Suppress("DEPRECATION")
            display?.getRealMetrics(metrics)
        }
        val sensors = attempt("sensores", null) { context.getSystemService(SensorManager::class.java) }
        val gyro = attempt("giroscópio", null) { sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) }
        val gyroMeasured = if (sensors != null && gyro != null) {
            try {
                measureSensorRate(sensors, gyro)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                problems += "taxa do giroscópio: ${t.describe()}"
                null
            }
        } else {
            null
        }
        val power = attempt("energia", null) { context.getSystemService(PowerManager::class.java) }
        val props = attempt("propriedades", emptyMap()) { systemProperties() }
        val features = attempt("recursos do sistema", emptyList()) { packageManager.systemAvailableFeatures.toList() }

        val facts = SystemFacts(
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            model = Build.MODEL,
            device = Build.DEVICE,
            buildFingerprint = Build.FINGERPRINT,
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            securityPatch = Build.VERSION.SECURITY_PATCH,
            emuiVersion = props["ro.build.version.emui"],
            harmonyVersion = props["hw_sc.build.platform.version"],
            socModel = if (Build.VERSION.SDK_INT >= 31) socModel() else props["ro.board.platform"],
            glRenderer = gl?.renderer,
            glVendor = gl?.vendor,
            glVersion = gl?.version,
            glEsMajor = gl?.majorVersion ?: 0,
            glEsMinor = gl?.minorVersion ?: 0,
            glExtensions = gl?.extensions.orEmpty(),
            eglExtensions = gl?.eglExtensions.orEmpty(),
            eglRgba1010102 = gl?.rgba1010102 == true,
            eglRgba16f = gl?.rgba16f == true,
            glFloatColorBuffer = gl?.floatColorBuffer == true,
            vulkanLevel = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }?.version,
            vulkanVersion = features.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
                ?.version?.let { "${it shr 22}.${(it shr 12) and 0x3FF}" },
            displayWidth = metrics.widthPixels,
            displayHeight = metrics.heightPixels,
            displayHdrTypes = attempt("HDR da tela", emptyList()) {
                @Suppress("DEPRECATION")
                display?.hdrCapabilities?.supportedHdrTypes?.map(::hdrName).orEmpty()
            },
            displayWideGamut = attempt("gamut da tela", false) { display?.isWideColorGamut == true },
            cutoutRects = snapshot.cutoutRects,
            gyroscopeName = gyro?.name,
            gyroscopeMaxHz = gyro?.minDelay?.takeIf { it > 0 }?.let { 1_000_000.0 / it },
            gyroscopeMeasuredHz = gyroMeasured,
            accelerometerPresent = attempt("acelerômetro", false) { sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null },
            thermalStatusAvailable = attempt("estado térmico", false) { power != null && power.currentThermalStatus >= 0 },
            thermalHeadroomAvailable = Build.VERSION.SDK_INT >= 30 && power != null && thermalHeadroom(power)?.isNaN() == false,
            sustainedPerformance = attempt("desempenho sustentado", false) { power?.isSustainedPerformanceModeSupported == true },
            heicImageEncoder = attempt("codificador HEIC", false) { hasHeicEncoder() },
            huaweiCameraEnginePackages = huaweiEnginePackages.filter { isInstalled(it) },
            huaweiCameraEngineClasses = huaweiEngineClasses.filter { classExists(it) },
            hmsCorePresent = isInstalled("com.huawei.hwid"),
            googleServicesPresent = isInstalled("com.google.android.gms"),
            usbHost = attempt("USB host", false) { packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST) },
            wifiDirect = attempt("Wi-Fi Direct", false) { packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) },
        )

        val raw = buildJsonObject {
            put("fatos", probeJson.encodeToJsonElement(facts))
            gl?.let {
                put("gl_tamanho_maximo_textura", it.maxTextureSize)
                put("gl_tamanho_maximo_textura_3d", it.max3dTextureSize)
            }
            put("build", buildJsonObject {
                put("display", Build.DISPLAY)
                put("product", Build.PRODUCT)
                put("board", Build.BOARD)
                put("hardware", Build.HARDWARE)
                put("incremental", Build.VERSION.INCREMENTAL)
                put("base_os", Build.VERSION.BASE_OS)
                put("codename", Build.VERSION.CODENAME)
                put("fingerprint", Build.FINGERPRINT)
                putJsonArray("abis") { Build.SUPPORTED_ABIS.forEach { add(JsonPrimitive(it)) } }
            })
            put("propriedades", buildJsonObject { props.forEach { (k, v) -> put(k, v) } })
            put("tela", buildJsonObject {
                put("densidade", metrics.densityDpi)
                put("rotacao_no_teste", snapshot.rotation)
                put("margens_seguras", snapshot.safeInsets)
                put("margens_waterfall", snapshot.waterfallInsets)
                putJsonArray("recorte") { snapshot.cutoutRects.forEach { add(JsonPrimitive(it)) } }
                putJsonArray("modos") {
                    attempt("modos da tela", Unit) {
                        display?.supportedModes?.forEach { add(JsonPrimitive("${it.physicalWidth}x${it.physicalHeight}@${it.refreshRate}")) }
                    }
                }
            })
            put("sensores", attempt("lista de sensores", buildJsonArray { }) { sensorList(sensors) })
            put("termica_e_bateria", attempt("térmica e bateria", buildJsonObject { }) { thermalAndBattery(power) })
            put("memoria_e_cpu", attempt("memória e CPU", buildJsonObject { }) { memoryAndCpu() })
            put("recursos_do_sistema", buildJsonArray { features.mapNotNull { it.name }.sorted().forEach { add(JsonPrimitive(it)) } })
            put("bibliotecas_do_sistema", buildJsonArray {
                attempt("bibliotecas", emptyList()) { packageManager.systemSharedLibraryNames.orEmpty().sorted() }.forEach { add(JsonPrimitive(it)) }
            })
            put("pacotes_relevantes", buildJsonArray {
                attempt("pacotes", emptyList()) { filteredPackages() }.forEach { add(JsonPrimitive(it)) }
            })
            put("arquivos_de_camera_do_sistema", buildJsonArray { cameraFrameworkFiles().forEach { add(JsonPrimitive(it)) } })
            put("problemas", buildJsonArray { problems.forEach { add(JsonPrimitive(it)) } })
        }
        return facts to raw
    }

    private fun hdrName(type: Int): String = when (type) {
        Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "DOLBY_VISION"
        Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
        Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
        Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10_PLUS"
        else -> "HDR_$type"
    }

    @RequiresApi(31)
    private fun socModel(): String = "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}"

    @RequiresApi(30)
    private fun thermalHeadroom(power: PowerManager): Float? = runCatching { power.getThermalHeadroom(10) }.getOrNull()

    private fun sensorList(sensors: SensorManager?): JsonElement = buildJsonArray {
        val wanted = listOf(Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR)
        for (sensor in sensors?.getSensorList(Sensor.TYPE_ALL).orEmpty()) {
            if (sensor.type !in wanted) continue
            add(buildJsonObject {
                put("nome", sensor.name)
                put("fabricante", sensor.vendor)
                put("tipo", sensor.stringType)
                put("atraso_minimo_us", sensor.minDelay)
                put("taxa_direta", sensor.highestDirectReportRateLevel)
            })
        }
    }

    /** Mede a taxa real do sensor: a declarada e a entregue costumam ser diferentes. */
    private suspend fun measureSensorRate(sensors: SensorManager, sensor: Sensor): Double? {
        val count = AtomicInteger()
        val thread = HandlerThread("fg-sonda-sensor").apply { start() }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                count.incrementAndGet()
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        return try {
            if (!sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST, Handler(thread.looper))) return null
            delay(SENSOR_WARMUP_MS)
            count.set(0)
            delay(SENSOR_WINDOW_MS)
            count.get() * 1000.0 / SENSOR_WINDOW_MS
        } finally {
            runCatching { sensors.unregisterListener(listener) }
            thread.quitSafely()
        }
    }

    private fun thermalAndBattery(power: PowerManager?): JsonElement = buildJsonObject {
        put("estado_termico", runCatching { power?.currentThermalStatus ?: -1 }.getOrDefault(-1))
        if (Build.VERSION.SDK_INT >= 30 && power != null) {
            val headroom = thermalHeadroom(power)
            put("margem_termica_10s", if (headroom == null || headroom.isNaN()) "indisponível" else headroom.toString())
        }
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            put("bateria_temperatura_c", battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
            put("bateria_nivel", battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1))
            put("bateria_status", battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1))
        }
    }

    private fun memoryAndCpu(): JsonElement = buildJsonObject {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        put("memoria_total_mb", info.totalMem / 1_048_576)
        put("memoria_disponivel_mb", info.availMem / 1_048_576)
        put("nucleos", Runtime.getRuntime().availableProcessors())
        put("frequencias_maximas_khz", buildJsonArray {
            for (core in 0 until Runtime.getRuntime().availableProcessors()) {
                val value = runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim() }.getOrNull()
                add(JsonPrimitive(value.orEmpty()))
            }
        })
    }

    private fun isInstalled(name: String): Boolean =
        runCatching { packageManager.getPackageInfo(name, 0) }.isSuccess

    private fun classExists(name: String): Boolean =
        runCatching { Class.forName(name, false, context.classLoader) }.isSuccess

    /** Só pacotes de câmera e de sistema da Huawei: os apps pessoais não entram no relatório. */
    private fun filteredPackages(): List<String> =
        packageManager.getInstalledPackages(0)
            .map { it.packageName }
            .filter { interestingPackage.containsMatchIn(it) }
            .sorted()

    private fun systemProperties(): Map<String, String> {
        val process = ProcessBuilder("getprop").redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        return output.lineSequence().mapNotNull { line ->
            val match = PROPERTY_LINE.matchEntire(line.trim()) ?: return@mapNotNull null
            val key = match.groupValues[1]
            if (!interestingProperty.containsMatchIn(key) || privateProperty.containsMatchIn(key)) return@mapNotNull null
            key to match.groupValues[2]
        }.toMap()
    }

    private fun cameraFrameworkFiles(): List<String> {
        val folders = listOf("/system/framework", "/system/etc/permissions", "/vendor/etc/permissions", "/product/etc/permissions", "/hw_product/etc/permissions")
        return folders.flatMap { folder ->
            runCatching {
                File(folder).list().orEmpty().filter { it.contains("cam", ignoreCase = true) || it.contains("huawei", ignoreCase = true) }.map { "$folder/$it" }
            }.getOrDefault(emptyList())
        }.sorted()
    }

    private fun hasHeicEncoder(): Boolean =
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals("image/vnd.android.heic", ignoreCase = true) }
        }

    private companion object {
        const val SENSOR_WARMUP_MS = 200L
        const val SENSOR_WINDOW_MS = 800L
        val PROPERTY_LINE = Regex("""\[(.+?)]: \[(.*)]""")
    }
}
