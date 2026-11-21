package com.fgcine.core.thermal

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager

/** Temperatura e bateria do momento, para o HUD e para o arquivo de metadados. */
data class DeviceVitals(
    val thermalStatus: Int,
    val batteryPercent: Int?,
    val batteryTempC: Double?,
    val charging: Boolean,
)

class VitalsReader(private val context: Context) {
    fun read(): DeviceVitals {
        val thermal = runCatching { context.getSystemService(PowerManager::class.java).currentThermalStatus }.getOrDefault(0)
        val battery = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return DeviceVitals(
            thermalStatus = thermal,
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            batteryTempC = if (temp != Int.MIN_VALUE) temp / 10.0 else null,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
        )
    }
}
