package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3

enum class HitKind { PLANE, DEPTH_POINT, DEPTH_SAMPLE, FEATURE }

/**
 * One platform hit-test result in engine terms. [handle] carries the opaque platform object
 * (an ARCore HitResult) so the adapter can create an anchor on the right trackable.
 */
class HitCandidate(
    val kind: HitKind,
    val position: Vec3,
    val normal: Vec3,
    val distance: Float,
    val planeId: Long = NO_PLANE,
    val handle: Any? = null,
) {
    companion object {
        const val NO_PLANE = -1L
    }
}
