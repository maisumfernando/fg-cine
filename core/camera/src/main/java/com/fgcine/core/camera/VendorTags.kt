package com.fgcine.core.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.SessionConfiguration

/** Um valor para uma chave de fabricante, no tipo que ela espera. */
sealed interface VendorValue {
    data class Number(val value: Int) : VendorValue
    data class Small(val value: Byte) : VendorValue
    data class Numbers(val values: List<Int>) : VendorValue
}

/**
 * Chaves da câmera da Huawei que não estão na lista pública do Android. Os nomes são os do próprio sistema; o
 * aparelho ignora as que não conhece. Elas servem para pedir modos que a câmera tem e não anuncia.
 */
object HuaweiKeys {
    private const val REQUEST = "com.huawei.capture.metadata."
    private const val CAPABILITY = "com.huawei.device.capabilities."

    /** O uso da câmera, informado ao abrir a sessão: é o que decide o modo do sensor. */
    const val SESSION_SCENE = REQUEST + "cameraSessionSceneMode"
    const val SCENE = REQUEST + "cameraSceneMode"
    const val VIDEO_FPS = REQUEST + "hw-video-fps"
    const val VIDEO_DYNAMIC_FPS = REQUEST + "hw-video-dynamic-fps-mode"
    const val VIDEO_4K = REQUEST + "hwVideo4kMode"
    const val VIDEO_SIZE = REQUEST + "videoStreamResolution"
    const val VIDEO_STATUS = REQUEST + "hwVideoStatus"
    const val CAMERA2_FLAG = REQUEST + "hwCamera2Flag"
    const val CAMERA_KIT_FLAG = REQUEST + "hwCameraKitFlag"
    const val WHITE_BALANCE_KELVIN = REQUEST + "sensorWbValue"

    const val SCENE_NORMAL_VIDEO = 28
    const val SCENE_PRO_VIDEO = 31

    /** O que o aparelho declara em chaves próprias; vai para o relatório de investigação. */
    val capabilityInts = listOf(
        "videoFpsSupported", "hwAvailableVideoStabilizationConfigurations", "hwAvailableVideoSensorHdrConfigurations",
        "superResolutionPictureSize", "hwCaptureRawStreamConfigurations",
    ).map { CAPABILITY + it }
    val capabilityBytes = listOf("supportedColorModes", "apertureValueSupported", "hwRequireVideoStatus", "rawImgSupported").map { CAPABILITY + it }
    val requestNames = listOf(
        SESSION_SCENE, SCENE, VIDEO_FPS, VIDEO_DYNAMIC_FPS, VIDEO_4K, VIDEO_SIZE, VIDEO_STATUS, CAMERA2_FLAG, CAMERA_KIT_FLAG, WHITE_BALANCE_KELVIN,
        REQUEST + "apertureValue", REQUEST + "apertureMode", REQUEST + "colorMode", REQUEST + "professionalMode",
    )
}

/**
 * Um jeito de pedir uma taxa que a câmera não anuncia. Cada aparelho responde a um pedido diferente, e só medindo
 * se sabe qual: o app tenta um por um e guarda o que entregou a taxa e a imagem certas.
 * @param manualTiming desliga a exposição automática da câmera e pede a duração exata de cada quadro.
 * @param steady falso pede sem a estabilização eletrônica: ela dá trabalho à câmera, e há taxas que só cabem sem ele.
 */
data class VendorRecipe(
    val id: String,
    val tags: Map<String, VendorValue> = emptyMap(),
    val sessionType: Int = SessionConfiguration.SESSION_REGULAR,
    val manualTiming: Boolean = false,
    val steady: Boolean = true,
) {
    companion object {
        /** O pedido comum, sem nada de fabricante. */
        val PLAIN = VendorRecipe("comum")

        /** Do mais simples ao mais específico, para [width]×[height] a [fps]. */
        fun ladder(width: Int, height: Int, fps: Int): List<VendorRecipe> {
            val rate = mapOf<String, VendorValue>(HuaweiKeys.VIDEO_FPS to VendorValue.Number(fps))
            fun scene(value: Int) = mapOf<String, VendorValue>(
                HuaweiKeys.SESSION_SCENE to VendorValue.Number(value),
                HuaweiKeys.SCENE to VendorValue.Number(value),
                HuaweiKeys.VIDEO_STATUS to VendorValue.Small(1),
            )
            val fixed = mapOf<String, VendorValue>(HuaweiKeys.VIDEO_DYNAMIC_FPS to VendorValue.Number(0))
            val system = mapOf<String, VendorValue>(HuaweiKeys.CAMERA2_FLAG to VendorValue.Small(1))
            val kit = mapOf<String, VendorValue>(HuaweiKeys.CAMERA_KIT_FLAG to VendorValue.Small(1))
            val large = mapOf<String, VendorValue>(
                HuaweiKeys.VIDEO_4K to VendorValue.Number(1),
                HuaweiKeys.VIDEO_SIZE to VendorValue.Numbers(listOf(width, height)),
            )
            return listOf(
                PLAIN,
                VendorRecipe("taxa", rate),
                VendorRecipe("video", rate + scene(HuaweiKeys.SCENE_NORMAL_VIDEO)),
                VendorRecipe("video_fixo", rate + fixed + scene(HuaweiKeys.SCENE_NORMAL_VIDEO)),
                VendorRecipe("comum_solto", steady = false),
                VendorRecipe("video_fixo_solto", rate + fixed + scene(HuaweiKeys.SCENE_NORMAL_VIDEO), steady = false),
                VendorRecipe("video_sistema", rate + fixed + system + scene(HuaweiKeys.SCENE_NORMAL_VIDEO)),
                VendorRecipe("video_kit", rate + fixed + kit + scene(HuaweiKeys.SCENE_NORMAL_VIDEO)),
                VendorRecipe("video_grande", rate + fixed + large + scene(HuaweiKeys.SCENE_NORMAL_VIDEO)),
                VendorRecipe("video_grande_solto", rate + fixed + large + scene(HuaweiKeys.SCENE_NORMAL_VIDEO), steady = false),
                VendorRecipe("video_grande_sistema", rate + fixed + large + system + kit + scene(HuaweiKeys.SCENE_NORMAL_VIDEO)),
                VendorRecipe("video_pro", rate + fixed + scene(HuaweiKeys.SCENE_PRO_VIDEO)),
                VendorRecipe("video_pro_grande", rate + fixed + large + system + scene(HuaweiKeys.SCENE_PRO_VIDEO)),
                VendorRecipe("tempo_manual", rate + fixed + scene(HuaweiKeys.SCENE_NORMAL_VIDEO), manualTiming = true, steady = false),
            )
        }

        fun byId(id: String, width: Int, height: Int, fps: Int): VendorRecipe? = ladder(width, height, fps).firstOrNull { it.id == id }
    }
}

internal object VendorTags {
    /** @return falso se o aparelho não conhece a chave (ou espera outro tipo): o pedido segue sem ela. */
    fun set(builder: CaptureRequest.Builder, name: String, value: VendorValue): Boolean = runCatching {
        when (value) {
            is VendorValue.Number -> builder.set(CaptureRequest.Key(name, Int::class.javaObjectType), value.value)
            is VendorValue.Small -> builder.set(CaptureRequest.Key(name, Byte::class.javaObjectType), value.value)
            is VendorValue.Numbers -> builder.set(CaptureRequest.Key(name, IntArray::class.java), value.values.toIntArray())
        }
    }.isSuccess

    fun readInts(chars: CameraCharacteristics, name: String): List<Int>? =
        runCatching { chars.get(CameraCharacteristics.Key(name, IntArray::class.java))?.toList() }.getOrNull()

    fun readBytes(chars: CameraCharacteristics, name: String): List<Int>? =
        runCatching { chars.get(CameraCharacteristics.Key(name, ByteArray::class.java))?.map { it.toInt() } }.getOrNull()
}
