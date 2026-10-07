package com.example.measureapp.ar

import com.example.measureapp.engine.hit.PlaneInfo
import com.example.measureapp.engine.math.Vec3
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState

/** Stable Long ids for ARCore planes, resolving merged (subsumed) planes to their survivor. */
class PlaneRegistry {
    private val ids = HashMap<Plane, Long>()
    private var next = 1L
    private val tracked = ArrayList<PlaneInfo>()

    /** Tracked, unmerged planes for [com.example.measureapp.engine.hit.SurfaceNormal]. */
    fun tracked(session: Session): List<PlaneInfo> {
        tracked.clear()
        for (p in session.getAllTrackables(Plane::class.java)) {
            if (p.trackingState != TrackingState.TRACKING || p.subsumedBy != null) continue
            val c = p.centerPose
            val y = c.yAxis
            tracked += PlaneInfo(idOf(p), Vec3(c.tx(), c.ty(), c.tz()), Vec3(y[0], y[1], y[2]))
        }
        return tracked
    }

    fun idOf(plane: Plane): Long {
        var p = plane
        while (true) p = p.subsumedBy ?: break
        return ids.getOrPut(p) { next++ }
    }

    fun clear() {
        ids.clear()
        next = 1L
    }
}
