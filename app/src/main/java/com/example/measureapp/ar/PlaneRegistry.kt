package com.example.measureapp.ar

import com.google.ar.core.Plane

/** Stable Long ids for ARCore planes, resolving merged (subsumed) planes to their survivor. */
class PlaneRegistry {
    private val ids = HashMap<Plane, Long>()
    private var next = 1L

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
