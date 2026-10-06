package com.example.measureapp.ui.level

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject

/** Gravity vector stream; falls back to a low-passed accelerometer when there is no gravity sensor. */
class LevelSensor @Inject constructor(@ApplicationContext private val context: Context) {

    fun gravity(): Flow<FloatArray> = callbackFlow {
        val manager = context.getSystemService(SensorManager::class.java)
        val gravitySensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val sensor = gravitySensor ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null) {
            close()
            return@callbackFlow
        }
        val filtered = FloatArray(3)
        var primed = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (gravitySensor != null) {
                    trySend(event.values.copyOf(3))
                    return
                }
                for (i in 0 until 3) {
                    filtered[i] = if (primed) filtered[i] + (event.values[i] - filtered[i]) * 0.15f else event.values[i]
                }
                primed = true
                trySend(filtered.copyOf())
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { manager.unregisterListener(listener) }
    }
}
