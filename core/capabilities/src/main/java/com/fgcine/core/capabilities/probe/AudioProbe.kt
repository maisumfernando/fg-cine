package com.fgcine.core.capabilities.probe

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.MicrophoneDirection
import android.media.MicrophoneInfo
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.fgcine.core.capabilities.model.AudioFacts
import com.fgcine.core.capabilities.model.CaptureAttempt
import com.fgcine.core.capabilities.model.MicFacts
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.abs

/** Levanta entradas, microfones e formatos, e abre a captura de verdade em cada combinação. */
@SuppressLint("MissingPermission")
internal class AudioProbe(private val context: Context, private val granted: Boolean) {

    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val deviceTypes = mapOf(
        AudioDeviceInfo.TYPE_BUILTIN_MIC to "BUILTIN_MIC",
        AudioDeviceInfo.TYPE_TELEPHONY to "TELEPHONY",
        AudioDeviceInfo.TYPE_FM_TUNER to "FM_TUNER",
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX to "REMOTE_SUBMIX",
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "BLUETOOTH_SCO",
        AudioDeviceInfo.TYPE_USB_DEVICE to "USB_DEVICE",
        AudioDeviceInfo.TYPE_USB_HEADSET to "USB_HEADSET",
        AudioDeviceInfo.TYPE_WIRED_HEADSET to "WIRED_HEADSET",
    )

    private val locations = mapOf(
        MicrophoneInfo.LOCATION_UNKNOWN to "desconhecida",
        MicrophoneInfo.LOCATION_MAINBODY to "corpo do aparelho",
        MicrophoneInfo.LOCATION_MAINBODY_MOVABLE to "parte móvel",
        MicrophoneInfo.LOCATION_PERIPHERAL to "periférico",
    )

    private val directionalities = mapOf(
        MicrophoneInfo.DIRECTIONALITY_UNKNOWN to "desconhecida",
        MicrophoneInfo.DIRECTIONALITY_OMNI to "omnidirecional",
        MicrophoneInfo.DIRECTIONALITY_BI_DIRECTIONAL to "bidirecional",
        MicrophoneInfo.DIRECTIONALITY_CARDIOID to "cardioide",
        MicrophoneInfo.DIRECTIONALITY_HYPER_CARDIOID to "hipercardioide",
        MicrophoneInfo.DIRECTIONALITY_SUPER_CARDIOID to "supercardioide",
    )

    private val sources = listOf(
        "MIC" to MediaRecorder.AudioSource.MIC,
        "CAMCORDER" to MediaRecorder.AudioSource.CAMCORDER,
        "UNPROCESSED" to MediaRecorder.AudioSource.UNPROCESSED,
        "VOICE_RECOGNITION" to MediaRecorder.AudioSource.VOICE_RECOGNITION,
    )

    fun probe(): Pair<AudioFacts, JsonElement> {
        val inputs = runCatching { manager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList() }.getOrDefault(emptyList())
        val micsRaw = runCatching { manager.microphones }.getOrDefault(emptyList())
        val mics = micsRaw.mapNotNull {
            runCatching {
                MicFacts(it.description, locations[it.location] ?: "desconhecida", directionalities[it.directionality] ?: "desconhecida")
            }.getOrNull()
        }
        val unprocessed = runCatching { manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)?.toBoolean() }.getOrNull()
        val noise = runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)

        val captures = ArrayList<CaptureAttempt>()
        var directionAccepted: Boolean? = null
        if (granted) {
            for ((name, source) in sources) captures += attempt(name, source, 48_000, 2, AudioFormat.ENCODING_PCM_16BIT)
            captures += attempt("CAMCORDER", MediaRecorder.AudioSource.CAMCORDER, 48_000, 1, AudioFormat.ENCODING_PCM_16BIT)
            captures += attempt("MIC", MediaRecorder.AudioSource.MIC, 48_000, 1, AudioFormat.ENCODING_PCM_FLOAT)
            if (Build.VERSION.SDK_INT >= 31) {
                captures += attempt("MIC", MediaRecorder.AudioSource.MIC, 48_000, 1, AudioFormat.ENCODING_PCM_24BIT_PACKED)
            }
            captures += attempt("MIC", MediaRecorder.AudioSource.MIC, 96_000, 1, AudioFormat.ENCODING_PCM_16BIT)
            captures += attempt("VOICE_RECOGNITION", MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, 1, AudioFormat.ENCODING_PCM_16BIT)
            directionAccepted = testDirection()
        }

        val facts = AudioFacts(
            permissionGranted = granted,
            inputDeviceTypes = inputs.map { deviceTypes[it.type] ?: "TIPO_${it.type}" }.distinct(),
            microphones = mics,
            unprocessedProperty = unprocessed,
            preferredDirectionAccepted = directionAccepted,
            noiseSuppressor = noise,
            captures = captures,
        )

        val raw = buildJsonObject {
            put("fatos", probeJson.encodeToJsonElement(facts))
            putJsonArray("entradas") {
                for (device in inputs) {
                    runCatching {
                        buildJsonObject {
                            put("tipo", deviceTypes[device.type] ?: "TIPO_${device.type}")
                            put("nome", device.productName?.toString().orEmpty())
                            put("endereco", device.address)
                            put("taxas", JsonValues.toJson(device.sampleRates))
                            put("canais", JsonValues.toJson(device.channelCounts))
                            put("codificacoes", JsonValues.toJson(device.encodings))
                        }
                    }.onSuccess { add(it) }
                }
            }
            putJsonArray("microfones") {
                for (mic in micsRaw) {
                    runCatching {
                        buildJsonObject {
                            put("descricao", mic.description)
                            put("tipo", mic.type)
                            put("local", locations[mic.location] ?: "desconhecida")
                            put("direcionalidade", directionalities[mic.directionality] ?: "desconhecida")
                            put("posicao", mic.position.let { "${it.x},${it.y},${it.z}" })
                            put("orientacao", mic.orientation.let { "${it.x},${it.y},${it.z}" })
                            put("sensibilidade_db", JsonValues.toJson(mic.sensitivity))
                            put("spl_max_db", JsonValues.toJson(mic.maxSpl))
                            put("spl_min_db", JsonValues.toJson(mic.minSpl))
                        }
                    }.onSuccess { add(it) }
                }
            }
            put("taxa_de_saida", runCatching { manager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) }.getOrNull().orEmpty())
            put("ec_disponivel", runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false))
            put("agc_disponivel", runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false))
        }
        return facts to raw
    }

    private fun encodingName(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "PCM_16"
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM_FLOAT"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM_24"
        else -> "ENC_$encoding"
    }

    private fun attempt(name: String, source: Int, rate: Int, channels: Int, encoding: Int): CaptureAttempt {
        val label = "$name ${rate / 1000} kHz ${if (channels == 2) "estéreo" else "mono"} ${encodingName(encoding)}"
        val channelMask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val min = AudioRecord.getMinBufferSize(rate, channelMask, encoding)
        if (min <= 0) {
            return CaptureAttempt(label, name, rate, channels, encodingName(encoding), false, error = "formato recusado (código $min)")
        }
        var record: AudioRecord? = null
        return try {
            record = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(channelMask).setEncoding(encoding).build())
                .setBufferSizeInBytes(min * 4)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                return CaptureAttempt(label, name, rate, channels, encodingName(encoding), false, error = "não inicializou")
            }
            record.startRecording()
            val (bytes, peak) = read(record, rate, channels, encoding)
            CaptureAttempt(label, name, rate, channels, encodingName(encoding), true, bytes, peak)
        } catch (t: Throwable) {
            CaptureAttempt(label, name, rate, channels, encodingName(encoding), false, error = t.describe())
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
        }
    }

    private fun read(record: AudioRecord, rate: Int, channels: Int, encoding: Int): Pair<Int, Double> {
        val deadline = System.currentTimeMillis() + READ_MS
        var total = 0
        var peak = 0.0
        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val buffer = FloatArray(rate * channels / 20)
                while (System.currentTimeMillis() < deadline) {
                    val n = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (n <= 0) break
                    total += n * 4
                    for (i in 0 until n) peak = maxOf(peak, abs(buffer[i]).toDouble())
                }
            }
            AudioFormat.ENCODING_PCM_16BIT -> {
                val buffer = ShortArray(rate * channels / 20)
                while (System.currentTimeMillis() < deadline) {
                    val n = record.read(buffer, 0, buffer.size)
                    if (n <= 0) break
                    total += n * 2
                    for (i in 0 until n) peak = maxOf(peak, abs(buffer[i].toInt()) / 32768.0)
                }
            }
            else -> {
                val buffer = ByteArray(rate * channels * 3 / 20)
                while (System.currentTimeMillis() < deadline) {
                    val n = record.read(buffer, 0, buffer.size)
                    if (n <= 0) break
                    total += n
                }
            }
        }
        return total to peak
    }

    private fun testDirection(): Boolean? {
        var record: AudioRecord? = null
        return try {
            val min = AudioRecord.getMinBufferSize(48_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48_000).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(min * 2)
                .build()
            record.setPreferredMicrophoneDirection(MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER)
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { record?.release() }
        }
    }

    private companion object {
        const val READ_MS = 220L
    }
}
