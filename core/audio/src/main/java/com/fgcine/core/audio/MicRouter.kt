package com.fgcine.core.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay

enum class MicKind(val shortLabel: String, val label: String) {
    INTERNAL("Celular", "microfone do celular"),
    USB("USB", "microfone USB"),
    WIRED("Com fio", "microfone com fio"),
    BLUETOOTH("Bluetooth", "microfone Bluetooth"),
}

/** Uma entrada de som ligada ao aparelho. */
data class MicInput(val id: Int, val kind: MicKind, val name: String)

/** O que escolher, o que usar e como: quem grava só recebe isto. */
class MicRoute(val input: MicInput?, val device: AudioDeviceInfo?, val audioSource: Int)

/**
 * Sabe quais microfones estão ligados e avisa quando isso muda. O Bluetooth é o único que precisa
 * de preparo: o sistema só abre o microfone do fone num canal de chamada, e isso leva um tempo.
 */
class MicRouter(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var bluetoothOpen = false
    private var previousMode = AudioManager.MODE_NORMAL

    /** Chamado quando um microfone é ligado ou desligado. */
    @Volatile var onChange: (() -> Unit)? = null

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            onChange?.invoke()
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            onChange?.invoke()
        }
    }

    fun startWatching() = manager.registerAudioDeviceCallback(callback, handler)

    fun stopWatching() = manager.unregisterAudioDeviceCallback(callback)

    private fun devices(): List<AudioDeviceInfo> = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()

    fun inputs(): List<MicInput> = devices().mapNotNull { device ->
        kindOf(device.type)?.let { kind -> MicInput(device.id, kind, device.productName?.toString().orEmpty()) }
    }

    /** O caminho para uma entrada: fonte de som e aparelho. Sem entrada, o sistema decide. */
    fun routeFor(input: MicInput?): MicRoute {
        val all = devices()
        // Sem nada plugado, o microfone do celular fica no caminho normal do sistema, que grava em estéreo.
        val onlyInternal = all.none { kindOf(it.type).let { kind -> kind != null && kind != MicKind.INTERNAL } }
        val device = input?.takeUnless { it.kind == MicKind.INTERNAL && onlyInternal }?.let { wanted -> all.firstOrNull { it.id == wanted.id } }
        val source = when (input?.kind) {
            null, MicKind.INTERNAL -> MediaRecorder.AudioSource.CAMCORDER
            MicKind.BLUETOOTH -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            MicKind.USB, MicKind.WIRED -> MediaRecorder.AudioSource.MIC
        }
        return MicRoute(input, device, source)
    }

    /** Abre o canal do Bluetooth e espera ele ficar pronto. @return falso se o fone não respondeu a tempo. */
    suspend fun openBluetooth(input: MicInput): Boolean {
        val device = devices().firstOrNull { it.id == input.id } ?: return false
        if (!bluetoothOpen) previousMode = manager.mode
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        bluetoothOpen = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // O canal de chamada é pedido pelo lado de SAÍDA do fone, tirado da lista que o sistema oferece: com o
            // lado de entrada (o microfone) o Android recusa com erro, e o fone nunca abria.
            val outputs = manager.availableCommunicationDevices
            val output = outputs.firstOrNull { kindOf(it.type) == MicKind.BLUETOOTH && it.address == device.address }
                ?: outputs.firstOrNull { kindOf(it.type) == MicKind.BLUETOOTH }
            if (output == null || !runCatching { manager.setCommunicationDevice(output) }.getOrDefault(false)) {
                closeBluetooth()
                return false
            }
        } else {
            @Suppress("DEPRECATION")
            manager.startBluetoothSco()
            @Suppress("DEPRECATION")
            manager.isBluetoothScoOn = true
        }
        repeat(BLUETOOTH_WAIT_STEPS) {
            if (bluetoothReady(device)) return true
            delay(BLUETOOTH_WAIT_STEP_MS)
        }
        closeBluetooth()
        return false
    }

    private fun bluetoothReady(device: AudioDeviceInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager.communicationDevice?.let { kindOf(it.type) == MicKind.BLUETOOTH } == true &&
                devices().any { it.id == device.id }
        } else {
            @Suppress("DEPRECATION")
            manager.isBluetoothScoOn
        }

    /** Devolve o áudio do sistema ao normal. Pode ser chamado sem nada aberto. */
    fun closeBluetooth() {
        if (!bluetoothOpen) return
        bluetoothOpen = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            manager.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            manager.isBluetoothScoOn = false
            @Suppress("DEPRECATION")
            manager.stopBluetoothSco()
        }
        manager.mode = previousMode
    }

    companion object {
        private const val BLUETOOTH_WAIT_STEPS = 16
        private const val BLUETOOTH_WAIT_STEP_MS = 250L

        /** Só o que serve para gravar voz: telefonia e captura interna do sistema ficam de fora. */
        fun kindOf(type: Int): MicKind? = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicKind.INTERNAL
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> MicKind.USB
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> MicKind.WIRED
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> MicKind.BLUETOOTH
            else -> null
        }
    }
}
