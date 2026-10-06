package com.example.measureapp.ar

import android.content.Context
import android.os.PowerManager
import com.example.measureapp.engine.perception.PerformanceLevel
import com.example.measureapp.engine.perception.ThermalPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Maps PowerManager thermal status to a [PerformanceLevel] (spec §7.6). Escalates immediately on
 * a status change; re-evaluates every 10 s so recovery steps down one level at a time.
 */
class ThermalGovernor(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val _level = MutableStateFlow(PerformanceLevel.NORMAL)
    val level: StateFlow<PerformanceLevel> = _level.asStateFlow()

    private var status = power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
    private val listener = PowerManager.OnThermalStatusChangedListener {
        status = it
        step()
    }
    private var ticker: Job? = null

    fun start(scope: CoroutineScope) {
        if (ticker != null) return
        power?.addThermalStatusListener(listener)
        step()
        ticker = scope.launch {
            while (isActive) {
                delay(RECOVERY_STEP_MS)
                step()
            }
        }
    }

    fun stop() {
        power?.removeThermalStatusListener(listener)
        ticker?.cancel()
        ticker = null
    }

    private fun step() {
        val next = ThermalPolicy.next(_level.value, status)
        if (next != _level.value) {
            QaLog.thermal(status, next)
            _level.value = next
        }
    }

    private companion object {
        const val RECOVERY_STEP_MS = 10_000L
    }
}
