package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.HeightMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import kotlin.math.abs

/**
 * Turns the live line exactly parallel or perpendicular to an existing one when it is within a few
 * degrees. Lowest priority: used only when nothing under the aim locks. Works within the surface
 * being measured, so lines that leave that surface neither align nor are aligned to.
 */
class AlignSnapper {

    fun snap(session: MeasurementSession, aim: Vec3, normal: Vec3, previous: Lock?): Lock? {
        if (session.mode == MeasureMode.HEIGHT) return null
        val from = session.draft.lastOrNull()?.let(session::position) ?: return null
        val live = aim - from
        val length = live.length()
        if (length < MIN_LENGTH_METERS || abs(live dot normal) > length * MAX_OUT_OF_PLANE) return null

        var bestCos = -1f
        var bestKey = 0L
        var bestDir = Vec3.ZERO
        fun consider(key: Long, a: Vec3, b: Vec3) {
            val ref = b - a
            val refLength = ref.length()
            if (refLength < MIN_LENGTH_METERS || abs(ref dot normal) > refLength * MAX_OUT_OF_PLANE) return
            val along = (ref - normal * (ref dot normal)).normalized()
            for (square in 0..1) {
                val dir = if (square == 0) along else normal cross along
                val k = key * 2 + square
                val cos = abs(live dot dir) / length
                val held = previous?.target == TargetKind.ALIGN && previous.key == k
                if (cos < (if (held) HOLD_COS else SNAP_COS)) continue
                // The line already aligned to wins over a nearly equal one, so the lock stays put.
                val score = if (held) 2f else cos
                if (score > bestCos) {
                    bestCos = score
                    bestKey = k
                    bestDir = dir
                }
            }
        }
        for (m in session.measurements) {
            if (m is HeightMeasurement) continue
            val ids = m.pointIds
            val segments = if (m is AreaMeasurement) ids.size else ids.size - 1
            for (i in 0 until segments) {
                val a = session.position(ids[i]) ?: continue
                val b = session.position(ids[(i + 1) % ids.size]) ?: continue
                consider(SnapTargetsBuilder.segmentKey(m.id, i), a, b)
            }
        }
        for (i in 0 until session.draft.size - 1) {
            val a = session.position(session.draft[i]) ?: continue
            val b = session.position(session.draft[i + 1]) ?: continue
            consider(SnapTargetsBuilder.segmentKey(SnapTargetsBuilder.DRAFT_MEASUREMENT_ID, i), a, b)
        }
        if (bestCos < 0f) return null
        val position = from + bestDir * (live dot bestDir)
        if (position.distanceTo(aim) > MAX_SHIFT_METERS) return null
        return Lock(LockKind.ALIGN, TargetKind.ALIGN, bestKey, position, null)
    }

    private companion object {
        const val MIN_LENGTH_METERS = 0.03f
        const val MAX_SHIFT_METERS = 0.01f // the next line may start here, so keep it within measuring accuracy
        const val SNAP_COS = 0.99863f // cos 3°
        const val HOLD_COS = 0.99692f // cos 4.5°
        const val MAX_OUT_OF_PLANE = 0.1736f // sin 10°
    }
}
