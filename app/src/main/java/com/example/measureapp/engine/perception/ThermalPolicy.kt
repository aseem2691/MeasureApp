package com.example.measureapp.engine.perception

/**
 * How often each smart feature runs, by thermal state (spec §7.6). `*Every` = run on every Nth
 * frame; 0 = suspended. ARCore tracking and rendering are never throttled.
 */
enum class PerformanceLevel(val edgeEvery: Int, val mlEvery: Int, val rectEvery: Int) {
    NORMAL(2, 10, 6),
    MODERATE(2, 20, 12),
    SEVERE(4, 20, 12),
    CRITICAL(4, 0, 0);

    val smartPaused: Boolean get() = mlEvery == 0
}

object ThermalPolicy {
    /** [status] uses PowerManager.THERMAL_STATUS_* codes: 0 NONE, 1 LIGHT, 2 MODERATE, 3 SEVERE, ≥4 CRITICAL+. */
    fun target(status: Int): PerformanceLevel = when {
        status >= 4 -> PerformanceLevel.CRITICAL
        status == 3 -> PerformanceLevel.SEVERE
        status == 2 -> PerformanceLevel.MODERATE
        else -> PerformanceLevel.NORMAL
    }

    /** Escalate straight to the target; recover one level per evaluation. */
    fun next(current: PerformanceLevel, status: Int): PerformanceLevel {
        val target = target(status)
        return if (target.ordinal >= current.ordinal) target else PerformanceLevel.entries[current.ordinal - 1]
    }
}
