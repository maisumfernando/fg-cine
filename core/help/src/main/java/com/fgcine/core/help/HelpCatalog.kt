package com.fgcine.core.help

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Uma entrada do catálogo de ajuda, na estrutura da seção 22.2 da especificação. */
@Serializable
data class HelpEntry(
    val id: String,
    val nome: String,
    val resumo: String,
    @SerialName("para_que_serve") val paraQueServe: String,
    @SerialName("quando_usar") val quandoUsar: String,
    @SerialName("quando_evitar") val quandoEvitar: String,
    @SerialName("exemplo_visual") val exemploVisual: String? = null,
    val nivel: String = "basico",
    @SerialName("depende_de") val dependeDe: List<String> = emptyList(),
    val relacionados: List<String> = emptyList(),
)

class HelpCatalog(private val entries: Map<String, HelpEntry>) {
    operator fun get(id: String): HelpEntry? = entries[id]
    val ids: Set<String> get() = entries.keys

    companion object {
        private const val ASSET_PATH = "help/catalog_pt_BR.json"
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): HelpCatalog =
            HelpCatalog(json.decodeFromString<List<HelpEntry>>(text).associateBy { it.id })

        fun load(context: Context): HelpCatalog =
            parse(context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() })
    }
}

/** Todo controle visível precisa estar aqui e no catálogo. Um teste confere isso. */
object HelpIds {
    const val PROBE_RUN = "probe.run"
    const val PROBE_SHARE = "probe.share"
    const val PROBE_SUMMARY = "probe.summary"
    const val PROBE_PARTIAL = "probe.partial"
    const val PROBE_CLEAR_SKIPS = "probe.clear_skips"
    const val PROBE_BACK = "probe.back"

    const val VIDEO_RECORD = "video.record"
    const val VIDEO_LENS = "video.lens"
    const val VIDEO_FLIP = "video.flip"
    const val VIDEO_GALLERY = "video.gallery"
    const val VIDEO_SETTINGS = "video.settings"
    const val VIDEO_HELP_MODE = "video.help_mode"
    const val VIDEO_MESSAGE = "video.message"
    const val VIDEO_HUD_FORMAT = "video.hud_format"
    const val VIDEO_HUD_FPS = "video.hud_fps"
    const val VIDEO_HUD_BATTERY = "video.hud_battery"
    const val VIDEO_HUD_TEMPERATURE = "video.hud_temperature"
    const val VIDEO_HUD_STORAGE = "video.hud_storage"
    const val VIDEO_HUD_AUDIO = "video.hud_audio"
    const val VIDEO_RESOLUTION = "video.resolution"
    const val VIDEO_FPS = "video.fps"
    const val VIDEO_CODEC = "video.codec"
    const val VIDEO_QUALITY = "video.quality"
    const val VIDEO_GOP = "video.gop"
    const val VIDEO_STABILIZATION = "video.stabilization"
    const val VIDEO_AUDIO_QUALITY = "video.audio_quality"
    const val VIDEO_OPEN_PROBE = "video.open_probe"
    const val VIDEO_SCREEN_OFF = "video.screen_off"
    const val VIDEO_KEEP_RATE = "video.keep_rate"
    const val VIDEO_MIC = "video.mic"
    const val VIDEO_HUD_MIC = "video.hud_mic"
    const val GENERAL_BACK = "geral.voltar"
    const val MODE_CAROUSEL = "camera.mode"
    const val PHOTO_SHUTTER = "photo.shutter"
    const val PHOTO_TIMER = "photo.timer"
    const val VIDEO_GRID = "video.grid"
    const val VIDEO_PEAKING = "video.peaking"
    const val VIDEO_ZEBRA = "video.zebra"
    const val VIDEO_HISTOGRAM = "video.histogram"
    const val VIDEO_LOOKS = "video.looks"
    const val VIDEO_LOOK_STRENGTH = "video.look_strength"
    const val VIDEO_LOOK_IMPORT = "video.look_import"
    const val PRO_ISO = "pro.iso"
    const val PRO_SHUTTER = "pro.shutter"
    const val PRO_EV = "pro.ev"
    const val PRO_WB = "pro.wb"
    const val PRO_FOCUS = "pro.focus"
    const val OPEN_SCRIPTS = "open.scripts"
    const val OPEN_DIAGNOSTICS = "open.diagnostics"
    const val DIAG_RUN = "diag.run"
    const val DIAG_SHARE = "diag.share"
    const val GALLERY_ITEM = "gallery.item"
    const val GALLERY_DELETE = "gallery.delete"
    const val GALLERY_SHARE = "gallery.share"
    const val PROMPTER_PLAY = "prompter.play"
    const val PROMPTER_MODE = "prompter.mode"
    const val PROMPTER_SPEED = "prompter.speed"
    const val PROMPTER_SENSITIVITY = "prompter.sensitivity"
    const val PROMPTER_TEXT_SIZE = "prompter.text_size"
    const val PROMPTER_WIDTH = "prompter.width"
    const val PROMPTER_POSITION = "prompter.position"
    const val PROMPTER_MIRROR = "prompter.mirror"
    const val PROMPTER_COUNTDOWN = "prompter.countdown"
    const val PROMPTER_NAVIGATE = "prompter.navigate"
    const val PROMPTER_SECTION = "prompter.section"
    const val PROMPTER_STATUS = "prompter.status"
    const val SCRIPT_NEW = "script.new"
    const val SCRIPT_IMPORT = "script.import"
    const val SCRIPT_PASTE = "script.paste"
    const val SCRIPT_OPEN = "script.open"
    const val SCRIPT_EDIT = "script.edit"
    const val SCRIPT_DELETE = "script.delete"
    const val SCRIPT_FAVORITE = "script.favorite"
    const val SCRIPT_SEARCH = "script.search"
    const val SCRIPT_FOLDER = "script.folder"
    const val SCRIPT_HISTORY = "script.history"
    const val SCRIPT_REHEARSAL = "script.rehearsal"
    const val PHOTO_NATURAL = "photo.natural"
    const val VIDEO_LOG = "video.log"
    const val VIDEO_LOG_VIEW = "video.log_view"
    const val PROJECT_NAME = "project.name"
    const val CAPTURE_DESTINATION = "capture.destination"
    const val GALLERY_VIEWER = "gallery.viewer"
    const val GALLERY_ALBUM = "gallery.album"
    const val GALLERY_VISIBILITY = "gallery.visibility"
    const val VIDEO_STANDBY = "video.standby"
    const val LENS_MACRO = "lens.macro"
    const val MACRO_AUTO = "macro.auto"
    const val CAMERA_ASPECT = "camera.aspect"
    const val PRO_TARGET = "pro.target"
    const val VOICE_COMMANDS = "voice.commands"
    const val VOICE_COMMANDS_TUTORIAL = "voice.commands_tutorial"
    const val PROMPTER_SETTINGS = "prompter.settings"
    const val PROMPTER_APPEARANCE = "prompter.appearance"
    const val PROMPTER_READING_LINE = "prompter.reading_line"
    const val PROMPTER_VOCABULARY = "prompter.vocabulary"
    const val VIDEO_FLASH = "video.flash"
    const val VIDEO_EXPOSURE = "video.exposure"
    const val CAMERA_PERMISSION = "camera.permission"
    const val GALLERY_VIDEO = "gallery.video"
    const val CAMERA_PANEL = "camera.panel"
    const val CAMERA_ZOOM = "camera.zoom"
    const val CAMERA_LEVEL = "camera.level"
    const val CAMERA_DATA = "camera.data"
    const val VIDEO_PAUSE = "video.pause"
    const val VIDEO_SNAPSHOT = "video.snapshot"
    const val VIDEO_SEARCH = "video.search"
    const val PHOTO_HIGH_RES = "photo.high_res"
    const val PHOTO_SMILE = "photo.smile"
    const val PHOTO_MIRROR = "photo.mirror"
    const val PHOTO_SOUND = "photo.sound"
    const val PHOTO_STAMP = "photo.stamp"
    const val PORTRAIT_BLUR = "portrait.blur"
    const val LIGHT_SCENE = "light.scene"
    const val SLOW_SPEED = "slow.speed"
    const val LAPSE_SPEED = "lapse.speed"
    const val SOUND_METER = "sound.meter"
    const val SOUND_GAIN = "sound.gain"
    const val SOUND_WIND = "sound.wind"
    const val SETTINGS_RESET = "settings.reset"
    const val PROMPTER_TOGETHER = "prompter.together"
    const val TV_VIEW = "tv.view"
    const val TV_CONFIRM = "tv.confirm"
    const val TV_SHOW = "tv.show"
    const val TV_AUTOMATIC = "tv.automatic"
    const val TV_MIRROR = "tv.mirror"
    const val TV_FORGET = "tv.forget"

    val all = listOf(
        PROBE_RUN, PROBE_SHARE, PROBE_SUMMARY, PROBE_PARTIAL, PROBE_CLEAR_SKIPS, PROBE_BACK,
        VIDEO_RECORD, VIDEO_LENS, VIDEO_FLIP, VIDEO_GALLERY, VIDEO_SETTINGS, VIDEO_HELP_MODE, VIDEO_MESSAGE,
        VIDEO_HUD_FORMAT, VIDEO_HUD_FPS, VIDEO_HUD_BATTERY, VIDEO_HUD_TEMPERATURE, VIDEO_HUD_STORAGE, VIDEO_HUD_AUDIO,
        VIDEO_RESOLUTION, VIDEO_FPS, VIDEO_CODEC, VIDEO_QUALITY, VIDEO_GOP, VIDEO_STABILIZATION, VIDEO_AUDIO_QUALITY,
        VIDEO_OPEN_PROBE, VIDEO_SCREEN_OFF, VIDEO_KEEP_RATE, VIDEO_MIC, VIDEO_HUD_MIC,
        GENERAL_BACK, MODE_CAROUSEL, PHOTO_SHUTTER, PHOTO_TIMER, VIDEO_GRID, VIDEO_PEAKING,
        VIDEO_ZEBRA, VIDEO_HISTOGRAM, VIDEO_LOOKS, VIDEO_LOOK_STRENGTH, VIDEO_LOOK_IMPORT, PRO_ISO,
        PRO_SHUTTER, PRO_EV, PRO_WB, PRO_FOCUS, OPEN_SCRIPTS, OPEN_DIAGNOSTICS,
        DIAG_RUN, DIAG_SHARE, GALLERY_ITEM, GALLERY_DELETE, GALLERY_SHARE, PROMPTER_PLAY,
        PROMPTER_MODE, PROMPTER_SPEED, PROMPTER_SENSITIVITY, PROMPTER_TEXT_SIZE, PROMPTER_WIDTH, PROMPTER_POSITION,
        PROMPTER_MIRROR, PROMPTER_COUNTDOWN, PROMPTER_NAVIGATE, PROMPTER_SECTION, PROMPTER_STATUS, SCRIPT_NEW,
        SCRIPT_IMPORT, SCRIPT_PASTE, SCRIPT_OPEN, SCRIPT_EDIT, SCRIPT_DELETE, SCRIPT_FAVORITE,
        SCRIPT_SEARCH, SCRIPT_FOLDER, SCRIPT_HISTORY, SCRIPT_REHEARSAL,
        PROMPTER_SETTINGS, PROMPTER_APPEARANCE, PROMPTER_READING_LINE, PROMPTER_VOCABULARY,
        VIDEO_STANDBY, LENS_MACRO, MACRO_AUTO, CAMERA_ASPECT, PRO_TARGET, VOICE_COMMANDS, VOICE_COMMANDS_TUTORIAL,
        PHOTO_NATURAL, VIDEO_LOG, VIDEO_LOG_VIEW, PROJECT_NAME, CAPTURE_DESTINATION, GALLERY_VIEWER, GALLERY_ALBUM, GALLERY_VISIBILITY,
        VIDEO_FLASH, VIDEO_EXPOSURE, CAMERA_PERMISSION, GALLERY_VIDEO,
        CAMERA_PANEL, CAMERA_ZOOM, CAMERA_LEVEL, CAMERA_DATA, VIDEO_PAUSE, VIDEO_SNAPSHOT, VIDEO_SEARCH, PHOTO_HIGH_RES, PHOTO_SMILE,
        PHOTO_MIRROR, PHOTO_SOUND, PHOTO_STAMP, PORTRAIT_BLUR, LIGHT_SCENE, SLOW_SPEED, LAPSE_SPEED, SOUND_METER, SOUND_GAIN,
        SOUND_WIND, SETTINGS_RESET, PROMPTER_TOGETHER, TV_VIEW, TV_CONFIRM, TV_SHOW, TV_AUTOMATIC, TV_MIRROR, TV_FORGET,
    )
}
