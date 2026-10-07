package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3
import kotlin.math.abs

/** A tracked plane as the engine sees it: a point on it (its centre) and its unit normal. */
class PlaneInfo(val id: Long, val center: Vec3, val normal: Vec3)

/**
 * The surface orientation for a resolved hit — it orients the reticle, ruler ticks, the height
 * base ring and saved point normals. Plane hits use the plane's normal. ARCore does not define
 * the orientation of DepthPoint hits, and on device it measured 66° off vertical over a flat desk
 * (jumping ~9°/100 ms), so non-plane hits never use their own: they take the normal of a tracked
 * plane they lie on, else lie flat when seen from above or below, else face the camera.
 */
object SurfaceNormal {
    private const val ON_PLANE_METERS = 0.03f
    private const val PLANE_REACH_METERS = 1.5f
    /** sin 20°: the camera at least this far above or below the hit → the surface reads as flat. */
    private const val FLAT_MIN_SIN = 0.342f

    fun choose(hit: HitCandidate, camera: Vec3, planes: List<PlaneInfo>): Vec3 {
        if (hit.kind == HitKind.PLANE) return hit.normal
        var best: PlaneInfo? = null
        var bestOffset = ON_PLANE_METERS
        for (plane in planes) {
            val d = hit.position - plane.center
            val offset = abs(d dot plane.normal)
            if (offset <= bestOffset && d.length() <= PLANE_REACH_METERS) {
                best = plane
                bestOffset = offset
            }
        }
        if (best != null) return best.normal
        val toCamera = (camera - hit.position).normalized()
        return if (abs(toCamera dot Vec3.UP) >= FLAT_MIN_SIN) Vec3.UP else toCamera
    }
}
