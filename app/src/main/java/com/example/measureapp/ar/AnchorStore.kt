package com.example.measureapp.ar

import com.example.measureapp.BuildConfig
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.google.ar.core.Anchor
import com.google.ar.core.TrackingState

/** Owns ARCore anchors for session points and feeds their refined poses back every frame. */
class AnchorStore {
    private val anchors = HashMap<Long, Anchor>()
    private val states = HashMap<Long, TrackingState>()
    private var nextId = 1L

    fun newId(): PointId = PointId(nextId++)

    fun put(id: PointId, anchor: Anchor) {
        anchors[id.value] = anchor
    }

    /** Drift correction: ARCore refines anchor poses as it learns the scene. */
    fun refresh(session: MeasurementSession) {
        for ((id, anchor) in anchors) {
            val state = anchor.trackingState
            if (states[id] != state) {
                if (BuildConfig.DEBUG) DiagLog.anchorState(id, states[id], state, anchor.pose)
                states[id] = state
            }
            if (state == TrackingState.TRACKING) {
                val p = anchor.pose
                session.updatePosition(PointId(id), Vec3(p.tx(), p.ty(), p.tz()))
            }
        }
    }

    fun remove(id: PointId) {
        anchors.remove(id.value)?.let { runCatching { it.detach() } }
        states.remove(id.value)
    }

    fun clear() {
        for (a in anchors.values) runCatching { a.detach() }
        anchors.clear()
        states.clear()
    }

    /** Debug summary: anchor counts by tracking state, e.g. "anchors=T4 P0 S0". */
    fun summary(): String {
        var t = 0; var p = 0; var s = 0
        for (st in states.values) when (st) {
            TrackingState.TRACKING -> t++
            TrackingState.PAUSED -> p++
            TrackingState.STOPPED -> s++
        }
        return "anchors=T$t P$p S$s"
    }

    /** Debug: every anchored point's current pose, "id:x,y,z(state)". */
    fun describe(): String = anchors.entries.joinToString(" ") { (id, a) ->
        val p = a.pose
        "$id:%.3f,%.3f,%.3f(${a.trackingState.name[0]})".format(p.tx(), p.ty(), p.tz())
    }
}
