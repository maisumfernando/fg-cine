package com.fgcine.core.monitor

import android.content.Context
import android.net.wifi.WifiManager

/**
 * Enquanto a TV mostra a imagem, o Wi-Fi do celular não cochila entre um pacote e outro nem sai procurando outras redes: é o
 * que faria a imagem engasgar de tempos em tempos.
 */
class SteadyRadio(context: Context) {
    private val lock = runCatching {
        context.applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "fg-tv-imagem").apply { setReferenceCounted(false) }
    }.getOrNull()

    fun hold(on: Boolean) {
        runCatching { if (on) lock?.acquire() else if (lock?.isHeld == true) lock.release() }
    }
}
