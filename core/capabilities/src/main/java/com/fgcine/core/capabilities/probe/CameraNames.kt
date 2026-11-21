package com.fgcine.core.capabilities.probe

/** Nomes legíveis para as constantes da Camera2. Numéricos para valerem em qualquer versão do Android. */
internal object CameraNames {
    val capabilities = mapOf(
        0 to "BACKWARD_COMPATIBLE", 1 to "MANUAL_SENSOR", 2 to "MANUAL_POST_PROCESSING", 3 to "RAW",
        4 to "PRIVATE_REPROCESSING", 5 to "READ_SENSOR_SETTINGS", 6 to "BURST_CAPTURE", 7 to "YUV_REPROCESSING",
        8 to "DEPTH_OUTPUT", 9 to "CONSTRAINED_HIGH_SPEED_VIDEO", 10 to "MOTION_TRACKING", 11 to "LOGICAL_MULTI_CAMERA",
        12 to "MONOCHROME", 13 to "SECURE_IMAGE_DATA", 14 to "SYSTEM_CAMERA", 15 to "OFFLINE_PROCESSING",
        16 to "ULTRA_HIGH_RESOLUTION_SENSOR", 17 to "REMOSAIC_REPROCESSING", 18 to "DYNAMIC_RANGE_TEN_BIT",
        19 to "STREAM_USE_CASE", 20 to "COLOR_SPACE_PROFILES",
    )
    val hardwareLevels = mapOf(0 to "LIMITED", 1 to "FULL", 2 to "LEGACY", 3 to "LEVEL_3", 4 to "EXTERNAL")
    val facing = mapOf(0 to "frontal", 1 to "traseira", 2 to "externa")
    val tonemapModes = mapOf(0 to "CONTRAST_CURVE", 1 to "FAST", 2 to "HIGH_QUALITY", 3 to "GAMMA_VALUE", 4 to "PRESET_CURVE")
    val edgeModes = mapOf(0 to "OFF", 1 to "FAST", 2 to "HIGH_QUALITY", 3 to "ZERO_SHUTTER_LAG")
    val noiseModes = mapOf(0 to "OFF", 1 to "FAST", 2 to "HIGH_QUALITY", 3 to "MINIMAL", 4 to "ZERO_SHUTTER_LAG")
    val awbModes = mapOf(
        0 to "OFF", 1 to "AUTO", 2 to "INCANDESCENT", 3 to "FLUORESCENT", 4 to "WARM_FLUORESCENT",
        5 to "DAYLIGHT", 6 to "CLOUDY_DAYLIGHT", 7 to "TWILIGHT", 8 to "SHADE",
    )
    val afModes = mapOf(0 to "OFF", 1 to "AUTO", 2 to "MACRO", 3 to "CONTINUOUS_VIDEO", 4 to "CONTINUOUS_PICTURE", 5 to "EDOF")
    val aeModes = mapOf(0 to "OFF", 1 to "ON", 2 to "ON_AUTO_FLASH", 3 to "ON_ALWAYS_FLASH", 4 to "ON_AUTO_FLASH_REDEYE", 5 to "ON_EXTERNAL_FLASH", 6 to "ON_LOW_LIGHT_BOOST")
    val antibandingModes = mapOf(0 to "OFF", 1 to "50HZ", 2 to "60HZ", 3 to "AUTO")
    val faceDetectModes = mapOf(0 to "OFF", 1 to "SIMPLE", 2 to "FULL")
    val ois = mapOf(0 to "OFF", 1 to "ON")
    val videoStabilization = mapOf(0 to "OFF", 1 to "ON", 2 to "PREVIEW_STABILIZATION")
    val oisData = mapOf(0 to "OFF", 1 to "ON")
    val extensions = mapOf(0 to "AUTOMATIC", 1 to "FACE_RETOUCH", 2 to "BOKEH", 3 to "HDR", 4 to "NIGHT")

    val formats = mapOf(
        0x1 to "RGBA_8888", 0x11 to "NV21", 0x20 to "RAW_SENSOR", 0x22 to "PRIVATE", 0x23 to "YUV_420_888",
        0x24 to "RAW_PRIVATE", 0x25 to "RAW10", 0x26 to "RAW12", 0x27 to "YUV_422_888", 0x28 to "YUV_444_888",
        0x36 to "YCBCR_P010", 0x100 to "JPEG", 0x1005 to "JPEG_R", 0x1006 to "HEIC_ULTRAHDR",
        0x20203859 to "Y8", 0x32315659 to "YV12", 0x44363159 to "DEPTH16", 0x48454946 to "HEIC", 0x69656963 to "DEPTH_JPEG",
    )

    fun format(code: Int): String = formats[code] ?: "0x%x".format(code)

    fun names(values: IntArray?, table: Map<Int, String>): List<String> =
        values?.map { table[it] ?: "DESCONHECIDO_$it" }.orEmpty()
}
