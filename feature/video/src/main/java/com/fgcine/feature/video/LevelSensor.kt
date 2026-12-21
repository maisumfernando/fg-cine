package com.fgcine.feature.video

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * A inclinação do celular e o quanto ele está parado.
 * @param rollDegrees quanto falta para o horizonte ficar reto, na posição (em pé ou deitado) em que o celular está.
 * @param flat o celular está quase deitado na mesa: não há horizonte para acertar.
 */
data class LevelReading(val rollDegrees: Float = 0f, val flat: Boolean = false)

/** Lê os sensores de movimento só enquanto alguém precisa deles. */
class LevelSensor(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val gravity = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var running = false
    private var smooth = 0f
    private var restless = 1f
    private var turnedSince = 0f
    private var lastGyroNs = 0L

    @Volatile var onLevel: ((LevelReading) -> Unit)? = null

    /** Chamado quando o celular aponta para outro lugar depois de [watchTurn]: o foco travado num ponto perdeu o sentido. */
    @Volatile var onTurned: (() -> Unit)? = null

    /** O celular está apoiado ou num tripé: o tremor é menor do que o de qualquer mão. */
    val steady: Boolean get() = gyroscope != null && restless < STEADY_RAD_S

    fun start() {
        if (running) return
        running = true
        gravity?.let { manager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        gyroscope?.let { manager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        if (!running) return
        running = false
        manager?.unregisterListener(this)
        restless = 1f
    }

    /** Começa a contar quanto o celular gira a partir de agora. */
    fun watchTurn() {
        turnedSince = 0f
        watching = true
    }

    fun forgetTurn() {
        watching = false
    }

    @Volatile private var watching = false

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val speed = sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2])
            restless += (speed - restless) * 0.08f
            if (watching) {
                val elapsed = if (lastGyroNs == 0L) 0f else (event.timestamp - lastGyroNs) / 1e9f
                if (elapsed in 0f..0.5f) turnedSince += (speed - DRIFT_RAD_S).coerceAtLeast(0f) * elapsed
                if (turnedSince > TURN_RAD) {
                    watching = false
                    onTurned?.invoke()
                }
            }
            lastGyroNs = event.timestamp
            return
        }
        val listener = onLevel ?: return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val flat = hypot(x, y) < abs(z) * 0.4f
        smooth += (LevelMath.roll(x, y) - smooth).let { if (abs(it) > 45f) it else it * 0.25f }
        listener(LevelReading(smooth, flat))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        /** Num tripé, o giroscópio fica abaixo disto; na mão mais firme, passa. */
        const val STEADY_RAD_S = 0.012f
        const val DRIFT_RAD_S = 0.03f

        /** Uns 14 graus: já é outro enquadramento. */
        const val TURN_RAD = 0.25f
    }
}

internal object LevelMath {
    /** Graus que faltam para a borda de baixo ficar na horizontal, contados da posição reta mais próxima. */
    fun roll(x: Float, y: Float): Float {
        val degrees = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
        val nearest = Math.round(degrees / 90f) * 90f
        return degrees - nearest
    }
}
