package com.fgcine.core.capabilities

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import com.fgcine.core.capabilities.model.DeviceProfile
import com.fgcine.core.capabilities.model.SystemFacts
import com.fgcine.core.capabilities.probe.CameraStaticProbe
import com.fgcine.core.capabilities.probe.CodecStaticProbe
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/** Ajustes por modelo, de `device_overrides/<fabricante>_<modelo>.json` (seção 3.1). */
@Serializable
data class DeviceOverrides(
    @SerialName("tele_zoom_ratio") val teleZoomRatio: Float? = null,
    @SerialName("avisos_de_fps") val fpsWarnings: Map<Int, String> = emptyMap(),
    /** Chave do fabricante que fixa a taxa de vídeo pedida. Sem ela, o Pura 80 Pro reduz a taxa com o calor. */
    @SerialName("chave_de_taxa_de_video") val videoFpsTag: String? = null,
    /** Taxas que a câmera entrega de verdade além do que anuncia: id da câmera, "LxA" e fps. */
    @SerialName("taxas_medidas") val measuredRates: Map<String, Map<String, List<Int>>> = emptyMap(),
    /** O pedido com que cada uma delas foi medida: id da câmera e "LxA@fps". Sem ele, vale o que só diz a taxa. */
    @SerialName("pedidos_medidos") val measuredRecipes: Map<String, Map<String, String>> = emptyMap(),
    /** Chaves de sessão do fabricante no caminho direto. Sem elas, 4K a 60 perde quadros no Pura 80 Pro. */
    @SerialName("chaves_do_caminho_direto") val directSessionTags: Map<String, Int> = emptyMap(),
)

/**
 * Guarda o perfil do aparelho. O da sonda tem medições; sem ele, ou depois de uma atualização do
 * sistema, o app lê só o que as câmeras declaram, o que é rápido o bastante para a abertura.
 */
class DeviceProfileStore(private val context: Context) {
    private val file = File(context.filesDir, "perfil.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; allowSpecialFloatingPointValues = true }

    fun load(): DeviceProfile {
        val saved = runCatching { json.decodeFromString<DeviceProfile>(file.readText()) }.getOrNull()
        if (saved != null && saved.system.buildFingerprint == Build.FINGERPRINT) return saved
        val fresh = readDeclared()
        save(fresh)
        return fresh
    }

    fun save(profile: DeviceProfile) {
        runCatching { file.writeText(json.encodeToString(DeviceProfile.serializer(), profile)) }
    }

    fun overrides(): DeviceOverrides {
        val name = "${Build.MANUFACTURER}_${Build.MODEL}".lowercase(Locale.ROOT).replace(' ', '-')
        return runCatching {
            context.assets.open("$name.json").bufferedReader().use { json.decodeFromString<DeviceOverrides>(it.readText()) }
        }.getOrDefault(DeviceOverrides())
    }

    private fun readDeclared(): DeviceProfile {
        val manager = context.getSystemService(CameraManager::class.java)
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        val cameras = ids.mapNotNull { id -> runCatching { CameraStaticProbe.probe(manager, id, listed = true).first }.getOrNull() }
        val encoders = runCatching { CodecStaticProbe.probe().first }.getOrDefault(emptyList())
        return DeviceProfile(
            cameraPermission = true,
            system = SystemFacts(
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                device = Build.DEVICE,
                buildFingerprint = Build.FINGERPRINT,
                androidRelease = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
            ),
            cameras = cameras,
            encoders = encoders,
        )
    }
}
