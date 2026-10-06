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
        if (hit == null) return PlacementDecision.Reject
        lock?.pointId?.let { return PlacementDecision.UseExisting(it) }
        val position = lock?.position ?: stable ?: hit.position
        return PlacementDecision.CreateAt(position, hit.normal, hit)
    }
}
