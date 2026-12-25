package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3

/**
 * Ignores the second half of an accidental double tap, which used to leave a tiny line (a 1.35 cm
 * one in the 2026-10-08 device round). Both conditions must hold, so quick taps on different
 * points and deliberate short lines still work.
 */
class TapGuard {
    private var lastMs = Long.MIN_VALUE
    private var last: Vec3? = null

    fun accept(nowMs: Long, position: Vec3): Boolean {
        val p = last
        if (p != null && nowMs - lastMs < WINDOW_MS && p.distanceTo(position) < RADIUS_METERS) return false
        lastMs = nowMs
        last = position
        return true
    }

    fun reset() {
        last = null
    }

    private companion object {
        const val WINDOW_MS = 350L
        const val RADIUS_METERS = 0.02f
    }
}
