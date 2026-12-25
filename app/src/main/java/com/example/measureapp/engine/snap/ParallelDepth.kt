package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import kotlin.math.abs

/**
 * Corrects how far away a locked edge or corner in front of a background is, using the lines
 * already measured. The camera image fixes the direction to it exactly, but ARCore's depth there
 * can be 10–40 % off (a lid's top edge read 35 cm instead of 30.4, device round 2026-12-25).
 * Objects are full of parallel edges, so when some distance along the line of sight makes the live
 * line parallel to an existing one, that distance is taken. The lock never moves on screen.
 */
object ParallelDepth {
    private const val MIN_LINE_METERS = 0.05f
    private const val MAX_TILT = 0.0524f // tan 3°
    private const val MAX_GAP_METERS = 0.015f
    private const val MIN_RANGE_RATIO = 0.6f
    private const val MAX_RANGE_RATIO = 1.6f
    /** Below this (sin² 20°) the line runs along the view and says nothing about distance. */
    private const val MIN_CROSSING = 0.117f

    fun refine(session: MeasurementSession, lock: Lock, camera: Vec3): Lock {
        if (session.mode == MeasureMode.HEIGHT || !lock.raised) return lock
        val start = session.draft.lastOrNull()?.let(session::position) ?: return lock
        val sight = lock.position - camera
        val range = sight.length()
        if (range < 1e-3f) return lock
        val d = sight * (1f / range)
        val w = camera - start
        var bestTilt = MAX_TILT
        var bestRange = -1f
        for (m in session.measurements) {
            val ids = m.pointIds
            val segments = if (m is AreaMeasurement) ids.size else ids.size - 1
            for (i in 0 until segments) {
                val a = session.position(ids[i]) ?: continue
                val b = session.position(ids[(i + 1) % ids.size]) ?: continue
                val ab = b - a
                val length = ab.length()
                if (length < MIN_LINE_METERS) continue
                val u = ab * (1f / length)
                // Closest approach of the line of sight and the parallel line through the start.
                val along = d dot u
                val crossing = 1f - along * along
                if (crossing < MIN_CROSSING) continue
                val s = (along * (u dot w) - (d dot w)) / crossing
                val t = (u dot w) + along * s
                if (abs(t) < MIN_LINE_METERS || s < range * MIN_RANGE_RATIO || s > range * MAX_RANGE_RATIO) continue
                val gap = (camera + d * s).distanceTo(start + u * t)
                val tilt = gap / abs(t)
                if (gap <= MAX_GAP_METERS && tilt < bestTilt) {
                    bestTilt = tilt
                    bestRange = s
                }
            }
        }
        return if (bestRange < 0f) lock else lock.at(camera + d * bestRange)
    }
}
