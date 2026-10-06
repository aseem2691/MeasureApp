package com.example.measureapp.ar

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.google.ar.core.Anchor
import com.google.ar.core.TrackingState

/** Owns ARCore anchors for session points and feeds their refined poses back every frame. */
class AnchorStore {
    private val anchors = HashMap<Long, Anchor>()
    private var nextId = 1L

    fun newId(): PointId = PointId(nextId++)

    fun put(id: PointId, anchor: Anchor) {
        anchors[id.value] = anchor
    }

    /** Drift correction: ARCore refines anchor poses as it learns the scene. */
    fun refresh(session: MeasurementSession) {
        for ((id, anchor) in anchors) {
            if (anchor.trackingState == TrackingState.TRACKING) {
                val p = anchor.pose
                session.updatePosition(PointId(id), Vec3(p.tx(), p.ty(), p.tz()))
            }
        }
    }

    fun remove(id: PointId) {
        anchors.remove(id.value)?.let { runCatching { it.detach() } }
    }

    fun clear() {
        for (a in anchors.values) runCatching { a.detach() }
        anchors.clear()
    }
}
