package com.example.measureapp.engine.perception

import com.example.measureapp.engine.overlay.Mat4
import com.example.measureapp.engine.snap.SnapTargets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Inputs for one rectangle search over a downsampled full camera frame (copied on the GL thread). */
class QuadSnapshot(val maxWidth: Int = 320, val maxHeight: Int = 180) {
    val gray = ByteArray(maxWidth * maxHeight)
    var width = 0
    var height = 0
    /** view = (a b c; d e f) · (x, y, 1) for downsampled pixel (x, y). */
    val imageToView = FloatArray(6)
    val invViewProjection = FloatArray(16)
    var viewWidth = 0f
    var viewHeight = 0f
    val cameraPosition = FloatArray(3)
    var hasPlane = false
    val planePoint = FloatArray(3)
    val planeNormal = FloatArray(3)
    var timestampMs = 0L
}

/**
 * Image-based rectangle detection (spec §7.5): near-parallel line pairs form quads whose corners
 * must land on the plane under the aim with right angles in 3D. Allocation-free after construction.
 */
class QuadFinder(maxWidth: Int = 320, maxHeight: Int = 180) {
    private val detector = EdgeDetector2D(maxWidth, maxHeight, MAX_LINES).apply {
        minSupport = 24
        minContrast = 16f
    }

    var found = false
        private set
    val corners = FloatArray(12)
    val cornersView = FloatArray(8)
    var widthMeters = 0f
        private set
    var heightMeters = 0f
        private set

    private val pairA = IntArray(MAX_PAIRS)
    private val pairB = IntArray(MAX_PAIRS)
    private var pairCount = 0
    private val ix = FloatArray(4)
    private val iy = FloatArray(4)
    private val vxs = FloatArray(4)
    private val vys = FloatArray(4)
    private val world = FloatArray(12)
    private val ray = FloatArray(6)
    private var cx = 0f
    private var cy = 0f

    fun find(s: QuadSnapshot): Boolean {
        found = false
        if (!s.hasPlane) return false
        val n = detector.detect(s.gray, s.width, s.height)
        if (n < 4) return false
        cx = (s.width - 1) / 2f
        cy = (s.height - 1) / 2f

        pairCount = 0
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (pairCount >= MAX_PAIRS) break
                if (angleDiff(detector.lineTheta[i], detector.lineTheta[j]) > PARALLEL_TOLERANCE) continue
                if (separation(i, j) < MIN_SEPARATION_PX) continue
                pairA[pairCount] = i
                pairB[pairCount] = j
                pairCount++
            }
        }

        var bestScore = Float.MAX_VALUE
        for (p in 0 until pairCount) {
            for (q in p + 1 until pairCount) {
                val a = pairA[p]
                val b = pairB[p]
                val c = pairA[q]
                val d = pairB[q]
                if (a == c || a == d || b == c || b == d) continue
                if (angleDiff(detector.lineTheta[a], detector.lineTheta[c]) < MIN_CROSS_ANGLE) continue
                if (!intersect(a, c, 0) || !intersect(a, d, 1) || !intersect(b, d, 2) || !intersect(b, c, 3)) continue
                if (!inside(s) || !convex()) continue
                if (area() < MIN_AREA_FRACTION * s.width * s.height) continue
                if (!supported(a, 0, 1) || !supported(d, 1, 2) || !supported(b, 2, 3) || !supported(c, 3, 0)) continue
                if (!liftAll(s) || !rectangular()) continue
                var mx = 0f
                var my = 0f
                for (k in 0 until 4) { mx += vxs[k]; my += vys[k] }
                val dx = mx / 4f - s.viewWidth / 2f
                val dy = my / 4f - s.viewHeight / 2f
                val score = dx * dx + dy * dy
                if (score < bestScore) {
                    bestScore = score
                    world.copyInto(corners)
                    for (k in 0 until 4) { cornersView[k * 2] = vxs[k]; cornersView[k * 2 + 1] = vys[k] }
                    widthMeters = (dist(world, 0, 1) + dist(world, 2, 3)) / 2f
                    heightMeters = (dist(world, 1, 2) + dist(world, 3, 0)) / 2f
                    found = true
                }
            }
        }
        return found
    }

    private fun angleDiff(t1: Float, t2: Float): Float {
        var d = abs(t1 - t2) % PI.toFloat()
        if (d > PI.toFloat() / 2f) d = PI.toFloat() - d
        return d
    }

    /** Distance between two near-parallel lines (normals may point opposite ways). */
    private fun separation(i: Int, j: Int): Float {
        val sameWay = cos(detector.lineTheta[i] - detector.lineTheta[j]) >= 0f
        return abs(detector.lineRho[i] - (if (sameWay) detector.lineRho[j] else -detector.lineRho[j]))
    }

    private fun intersect(i: Int, j: Int, k: Int): Boolean {
        val ci = cos(detector.lineTheta[i])
        val si = sin(detector.lineTheta[i])
        val cj = cos(detector.lineTheta[j])
        val sj = sin(detector.lineTheta[j])
        val det = ci * sj - si * cj
        if (abs(det) < 1e-4f) return false
        ix[k] = cx + (detector.lineRho[i] * sj - detector.lineRho[j] * si) / det
        iy[k] = cy + (ci * detector.lineRho[j] - cj * detector.lineRho[i]) / det
        return true
    }

    private fun inside(s: QuadSnapshot): Boolean {
        for (k in 0 until 4) {
            if (ix[k] < -2f || iy[k] < -2f || ix[k] > s.width + 1f || iy[k] > s.height + 1f) return false
        }
        return true
    }

    private fun convex(): Boolean {
        var sign = 0
        for (k in 0 until 4) {
            val k1 = (k + 1) % 4
            val k2 = (k + 2) % 4
            val cross = (ix[k1] - ix[k]) * (iy[k2] - iy[k1]) - (iy[k1] - iy[k]) * (ix[k2] - ix[k1])
            val sg = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
            if (sg == 0) return false
            if (sign == 0) sign = sg else if (sg != sign) return false
        }
        return true
    }

    private fun area(): Float {
        var sum = 0f
        for (k in 0 until 4) {
            val k1 = (k + 1) % 4
            sum += ix[k] * iy[k1] - ix[k1] * iy[k]
        }
        return abs(sum) / 2f
    }

    /** The quad edge k1→k2 must be at least half covered by line [line]'s detected extent. */
    private fun supported(line: Int, k1: Int, k2: Int): Boolean {
        val dx = -sin(detector.lineTheta[line])
        val dy = cos(detector.lineTheta[line])
        val t1 = (ix[k1] - cx) * dx + (iy[k1] - cy) * dy
        val t2 = (ix[k2] - cx) * dx + (iy[k2] - cy) * dy
        val l1 = (detector.lineX1[line] - cx) * dx + (detector.lineY1[line] - cy) * dy
        val l2 = (detector.lineX2[line] - cx) * dx + (detector.lineY2[line] - cy) * dy
        val edge = abs(t2 - t1)
        if (edge < 1f) return false
        val overlap = min(max(t1, t2), max(l1, l2)) - max(min(t1, t2), min(l1, l2))
        return overlap / edge >= MIN_EDGE_SUPPORT
    }

    private fun liftAll(s: QuadSnapshot): Boolean {
        val m = s.imageToView
        val c = s.cameraPosition
        val pn = s.planeNormal
        val pp = s.planePoint
        for (k in 0 until 4) {
            val vx = m[0] * ix[k] + m[1] * iy[k] + m[2]
            val vy = m[3] * ix[k] + m[4] * iy[k] + m[5]
            vxs[k] = vx
            vys[k] = vy
            if (!Mat4.unprojectRay(s.invViewProjection, s.viewWidth, s.viewHeight, vx, vy, ray)) return false
            val denom = ray[3] * pn[0] + ray[4] * pn[1] + ray[5] * pn[2]
            if (abs(denom) < 1e-4f) return false
            val t = ((pp[0] - c[0]) * pn[0] + (pp[1] - c[1]) * pn[1] + (pp[2] - c[2]) * pn[2]) / denom
            if (t <= 0f || t > 10f) return false
            world[k * 3] = c[0] + ray[3] * t
            world[k * 3 + 1] = c[1] + ray[4] * t
            world[k * 3 + 2] = c[2] + ray[5] * t
        }
        return true
    }

    private fun rectangular(): Boolean {
        for (k in 0 until 4) {
            val p = (k + 3) % 4
            val nx = (k + 1) % 4
            val ax = world[p * 3] - world[k * 3]
            val ay = world[p * 3 + 1] - world[k * 3 + 1]
            val az = world[p * 3 + 2] - world[k * 3 + 2]
            val bx = world[nx * 3] - world[k * 3]
            val by = world[nx * 3 + 1] - world[k * 3 + 1]
            val bz = world[nx * 3 + 2] - world[k * 3 + 2]
            val la = sqrt(ax * ax + ay * ay + az * az)
            val lb = sqrt(bx * bx + by * by + bz * bz)
            if (la < MIN_SIDE_METERS || la > MAX_SIDE_METERS || lb < MIN_SIDE_METERS || lb > MAX_SIDE_METERS) return false
            if (abs((ax * bx + ay * by + az * bz) / (la * lb)) > MAX_CORNER_COS) return false
        }
        return true
    }

    private fun dist(a: FloatArray, i: Int, j: Int): Float {
        val dx = a[i * 3] - a[j * 3]
        val dy = a[i * 3 + 1] - a[j * 3 + 1]
        val dz = a[i * 3 + 2] - a[j * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val MAX_LINES = 8
        const val MAX_PAIRS = 28
        const val PARALLEL_TOLERANCE = (20.0 * PI / 180.0).toFloat()
        const val MIN_CROSS_ANGLE = (50.0 * PI / 180.0).toFloat()
        const val MIN_SEPARATION_PX = 20f
        const val MIN_AREA_FRACTION = 0.02f
        const val MIN_EDGE_SUPPORT = 0.5f
        const val MIN_SIDE_METERS = 0.05f
        const val MAX_SIDE_METERS = 3f
        const val MAX_CORNER_COS = 0.1392f // cos 82° → 90° ± 8°
    }
}

/** Confirms a rectangle after 3 consistent detections; drops it 1 s after the last one. */
class QuadTracker {
    var confirmed = false
        private set
    val corners = FloatArray(12)
    var widthMeters = 0f
        private set
    var heightMeters = 0f
        private set

    private val candidate = FloatArray(12)
    private var streak = 0
    private var lastSeenMs = 0L

    fun update(finder: QuadFinder, found: Boolean, nowMs: Long) {
        if (found) {
            streak = if (streak > 0 && matches(finder.corners)) streak + 1 else 1
            finder.corners.copyInto(candidate)
            lastSeenMs = nowMs
            if (streak >= CONFIRM_STREAK) {
                confirmed = true
                candidate.copyInto(corners)
                widthMeters = finder.widthMeters
                heightMeters = finder.heightMeters
            }
        } else {
            streak = 0
            if (nowMs - lastSeenMs > KEEP_MS) confirmed = false
        }
    }

    fun addTargets(out: SnapTargets) {
        if (!confirmed) return
        for (k in 0 until 4) {
            val o = k * 3
            val n = ((k + 1) % 4) * 3
            out.addCorner(RECT_KEY_BASE + k, corners[o], corners[o + 1], corners[o + 2])
            out.addEdge(RECT_KEY_BASE + 4 + k, corners[o], corners[o + 1], corners[o + 2], corners[n], corners[n + 1], corners[n + 2])
        }
    }

    fun clear() {
        confirmed = false
        streak = 0
    }

    private fun matches(next: FloatArray): Boolean {
        for (k in 0 until 4) {
            var best = Float.MAX_VALUE
            for (j in 0 until 4) {
                val dx = next[k * 3] - candidate[j * 3]
                val dy = next[k * 3 + 1] - candidate[j * 3 + 1]
                val dz = next[k * 3 + 2] - candidate[j * 3 + 2]
                best = min(best, dx * dx + dy * dy + dz * dz)
            }
            if (best > MATCH_METERS * MATCH_METERS) return false
        }
        return true
    }

    companion object {
        const val RECT_KEY_BASE = 1L shl 40
        private const val CONFIRM_STREAK = 3
        private const val KEEP_MS = 1_000L
        private const val MATCH_METERS = 0.015f
    }
}
