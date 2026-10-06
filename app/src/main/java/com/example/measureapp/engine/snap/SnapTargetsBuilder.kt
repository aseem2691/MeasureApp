package com.example.measureapp.engine.snap

import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession

/** Adds the session's own geometry (points, lines, close target) to the frame's snap targets. */
object SnapTargetsBuilder {
    const val DRAFT_MEASUREMENT_ID = 0L

    fun segmentKey(measurementId: Long, index: Int): Long = (measurementId shl 16) or index.toLong()

    fun addSessionTargets(session: MeasurementSession, out: SnapTargets) {
        val draft = session.draft
        session.closeCandidate()?.let { id -> session.position(id)?.let { out.addClose(id, it) } }
        // Points of the measurement being drawn are never snap targets (a zero-length line);
        // closing an area is offered through the CLOSE target instead.
        for (p in session.allPoints()) {
            if (p.id !in draft) out.addVertex(p.id, p.position)
        }
        for (m in session.measurements) {
            val ids = m.pointIds
            val n = ids.size
            val segments = if (m is AreaMeasurement) n else n - 1
            for (i in 0 until segments) {
                val a = session.position(ids[i]) ?: continue
                val b = session.position(ids[(i + 1) % n]) ?: continue
                out.addSegment(segmentKey(m.id, i), a, b)
            }
        }
        if (session.mode == MeasureMode.AREA) {
            for (i in 0 until draft.size - 1) {
                val a = session.position(draft[i]) ?: continue
                val b = session.position(draft[i + 1]) ?: continue
                out.addSegment(segmentKey(DRAFT_MEASUREMENT_ID, i), a, b)
            }
        }
    }
}
