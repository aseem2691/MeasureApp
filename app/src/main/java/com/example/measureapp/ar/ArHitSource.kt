package com.example.measureapp.ar

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.math.Vec3
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import kotlin.math.sqrt

/** ARCore hit tests at the aim (centre + 4 cross samples) mapped to engine [HitCandidate]s. */
class ArHitSource(private val planes: PlaneRegistry) {
    private val samples = List(5) { ArrayList<HitCandidate>(8) }

    /** [depthSample] (the depth image at the aim) joins the centre sample's candidates. */
    fun sample(frame: Frame, cameraPose: Pose, cx: Float, cy: Float, radiusPx: Float, depthSample: HitCandidate?): List<List<HitCandidate>> {
        for (i in 0 until 5) {
            val list = samples[i]
            list.clear()
            val hits = try {
                frame.hitTest(cx + OFFSETS[i * 2] * radiusPx, cy + OFFSETS[i * 2 + 1] * radiusPx)
            } catch (e: Exception) {
                continue
            }
            for (h in hits) toCandidate(h, cameraPose)?.let(list::add)
        }
        depthSample?.let(samples[0]::add)
        return samples
    }

    private fun toCandidate(hit: HitResult, cam: Pose): HitCandidate? {
        val pose = hit.hitPose
        val dx = pose.tx() - cam.tx()
        val dy = pose.ty() - cam.ty()
        val dz = pose.tz() - cam.tz()
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        val position = Vec3(pose.tx(), pose.ty(), pose.tz())
        val y = pose.yAxis
        val surfaceNormal = Vec3(y[0], y[1], y[2])
        return when (val t = hit.trackable) {
            // ARCore returns plane hits near (not only inside) a plane. Keep those within the
            // plane's extents too: the polygon has holes where objects hide the surface (a laptop on
            // a desk), and dropping those hits let wrong DepthPoints win (device round 2026-10-07:
            // 20–27 cm below the desk beside the laptop). A nearer depth hit still beats the plane.
            is Plane ->
                if (t.trackingState == TrackingState.TRACKING && (t.isPoseInPolygon(pose) || t.isPoseInExtents(pose))) {
                    HitCandidate(HitKind.PLANE, position, surfaceNormal, distance, planes.idOf(t), hit)
                } else {
                    null
                }
            is DepthPoint -> HitCandidate(HitKind.DEPTH_POINT, position, surfaceNormal, distance, HitCandidate.NO_PLANE, hit)
            is Point ->
                if (t.trackingState == TrackingState.TRACKING) {
                    val normal = if (t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL) {
                        surfaceNormal
                    } else {
                        Vec3(-dx, -dy, -dz).normalized()
                    }
                    HitCandidate(HitKind.FEATURE, position, normal, distance, HitCandidate.NO_PLANE, hit)
                } else {
                    null
                }
            else -> null
        }
    }

    private companion object {
        /** Centre first (the resolver gives it priority), then ±x, ±y. */
        val OFFSETS = floatArrayOf(0f, 0f, -1f, 0f, 1f, 0f, 0f, -1f, 0f, 1f)
    }
}
