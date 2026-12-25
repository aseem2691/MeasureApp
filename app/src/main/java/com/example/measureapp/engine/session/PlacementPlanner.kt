package com.example.measureapp.engine.session

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.snap.Lock

sealed interface PlacementDecision {
    data object Reject : PlacementDecision
    data class UseExisting(val id: PointId) : PlacementDecision
    /** Create an anchor at [position]; on [hit]'s trackable when given, else a free world anchor. */
    data class CreateAt(val position: Vec3, val normal: Vec3, val hit: HitCandidate?) : PlacementDecision
}

/** What one shutter tap does (spec §6.3–6.5). Pure, so every branch is unit-tested. */
object PlacementPlanner {
    fun plan(
        mode: MeasureMode,
        draftSize: Int,
        tracking: Boolean,
        hit: HitCandidate?,
        lock: Lock?,
        stable: Vec3?,
        heightTop: Vec3?,
    ): PlacementDecision {
        if (!tracking) return PlacementDecision.Reject
        if (mode == MeasureMode.HEIGHT && draftSize == 1) {
            return heightTop?.let { PlacementDecision.CreateAt(it, Vec3.UP, null) } ?: PlacementDecision.Reject
        }
        lock?.pointId?.let { return PlacementDecision.UseExisting(it) }
        // An edge in front of the surface hit: the hit (its trackable and normal) belongs to the
        // background, so none of it may be used for this point.
        if (lock != null && (lock.free || hit == null)) return PlacementDecision.CreateAt(lock.position, Vec3.UP, null)
        if (hit == null) return PlacementDecision.Reject
        val position = lock?.position ?: stable ?: hit.position
        return PlacementDecision.CreateAt(position, hit.normal, hit)
    }
}
