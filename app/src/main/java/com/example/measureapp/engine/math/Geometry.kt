package com.example.measureapp.engine.math

import kotlin.math.abs
import kotlin.math.sqrt

/** Pure geometry helpers in world space (metres). */
object Geometry {

    fun closestPointOnSegment(p: Vec3, a: Vec3, b: Vec3): Vec3 {
        val ab = b - a
        val lenSq = ab dot ab
        if (lenSq < 1e-12f) return a
        val t = (((p - a) dot ab) / lenSq).coerceIn(0f, 1f)
        return a + ab * t
    }

    /** Parameter t >= 0 where `origin + dir * t` meets the plane, or null when parallel or behind. */
    fun rayPlaneT(origin: Vec3, dir: Vec3, planePoint: Vec3, normal: Vec3): Float? {
        val denom = dir dot normal
        if (abs(denom) < 1e-6f) return null
        val t = ((planePoint - origin) dot normal) / denom
        return if (t < 0f) null else t
    }

    /** Area of a near-planar polygon via Newell's method (exact when planar, robust to small noise). */
    fun polygonArea(points: List<Vec3>): Float {
        if (points.size < 3) return 0f
        var nx = 0f
        var ny = 0f
        var nz = 0f
        for (i in points.indices) {
            val p = points[i]
            val q = points[(i + 1) % points.size]
            nx += p.y * q.z - p.z * q.y
            ny += p.z * q.x - p.x * q.z
            nz += p.x * q.y - p.y * q.x
        }
        return 0.5f * sqrt(nx * nx + ny * ny + nz * nz)
    }

    fun perimeter(points: List<Vec3>, closed: Boolean): Float {
        if (points.size < 2) return 0f
        var sum = 0f
        for (i in 0 until points.size - 1) sum += points[i].distanceTo(points[i + 1])
        if (closed && points.size > 2) sum += points.last().distanceTo(points.first())
        return sum
    }

    fun centroid(points: List<Vec3>): Vec3 {
        if (points.isEmpty()) return Vec3.ZERO
        var x = 0f
        var y = 0f
        var z = 0f
        for (p in points) {
            x += p.x; y += p.y; z += p.z
        }
        val n = points.size.toFloat()
        return Vec3(x / n, y / n, z / n)
    }

    /** A unit vector perpendicular to [n]; [n] need not be normalised. */
    fun anyPerpendicular(n: Vec3): Vec3 {
        val unit = n.normalized()
        val helper = if (abs(unit.y) < 0.9f) Vec3.UP else Vec3(1f, 0f, 0f)
        return (unit cross helper).normalized()
    }
}
