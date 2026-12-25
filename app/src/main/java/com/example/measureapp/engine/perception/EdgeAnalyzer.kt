package com.example.measureapp.engine.perception

import com.example.measureapp.engine.overlay.Mat4
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns the image lines around the aim into world-space edges and corners (spec §7.3, amended by
 * the 2026-12-25 edge-snapping design). The camera image places an edge; depth only says how far
 * away it is. Depth is sampled along the line's whole run, on both sides, past the smear ARCore
 * leaves at object borders, and fitted so a receding edge keeps its slant. Allocation-free.
 */
class EdgeAnalyzer(maxWindow: Int = 160) {
    val detector = EdgeDetector2D(maxWindow, maxWindow, MAX_LINES)

    private val ray = FloatArray(6)
    private val pointA = FloatArray(3)
    private val pointB = FloatArray(3)
    private val far = FloatArray(3)

    // Kept lines, for corners: centre-relative geometry and how each one was lifted.
    private val keptTheta = FloatArray(MAX_LINES)
    private val keptRho = FloatArray(MAX_LINES)
    private val keptStart = FloatArray(MAX_LINES)
    private val keptEnd = FloatArray(MAX_LINES)
    private val keptPlane = IntArray(MAX_LINES)
    private val keptInv0 = FloatArray(MAX_LINES)
    private val keptInv1 = FloatArray(MAX_LINES)
    private val keptRaised = BooleanArray(MAX_LINES)
    private val keptSharp = BooleanArray(MAX_LINES)
    private var keptCount = 0

    // Depth samples along one line. Side 0 is towards +normal, side 1 towards -normal.
    private val sampleT = FloatArray(POSITIONS)
    private val sideDepth = Array(2) { FloatArray(POSITIONS) }
    private val sideSettled = Array(2) { BooleanArray(POSITIONS) }
    private val fitT = FloatArray(POSITIONS)
    private val fitV = FloatArray(POSITIONS)
    private val scratch = FloatArray(POSITIONS * RAW_WIDTH) // also holds the pairwise slopes
    private val rawBand = FloatArray(POSITIONS * RAW_WIDTH)
    private var settledDepth = 0f
    private var settledCount = 0
    private var nearDepthUnknown = false
    private var uprightIsSteep = false
    private var metresPerDepthPx = 0f

    // Result of the last inverse-depth fit: 1/z = inv0 + inv1 * t.
    private var inv0 = 0f
    private var inv1 = 0f

    fun analyze(s: PerceptionSnapshot, out: PerceptionResult) {
        out.reset()
        out.timestampMs = s.timestampMs
        s.cameraPosition.copyInto(out.cameraPosition)
        keptCount = 0
        metresPerDepthPx = depthPixelScale(s)
        val n = detector.detect(s.gray, s.windowWidth, s.windowHeight)
        val cx = (s.windowWidth - 1) / 2f
        val cy = (s.windowHeight - 1) / 2f
        for (i in 0 until n) {
            if (out.lineCount >= out.maxLines) break
            settledCount = 0
            val kept = keepLine(s, i, cx, cy, out)
            val k = out.seenCount++
            out.seenRho[k] = detector.lineRho[i]
            out.seenDepthA[k] = medianSettled(0)
            out.seenDepthB[k] = medianSettled(1)
            out.seenLiftedMm[k] = if (inv0 > 0f) 1000f / inv0 else 0f
            out.seenOutcome[k] = when {
                !kept -> PerceptionResult.SEEN_DROPPED
                out.lineRaised[out.lineCount - 1] -> PerceptionResult.SEEN_RAISED
                else -> PerceptionResult.SEEN_SURFACE
            }
        }
        findCorners(s, cx, cy, out)
    }

    private fun keepLine(s: PerceptionSnapshot, i: Int, cx: Float, cy: Float, out: PerceptionResult): Boolean {
        val theta = detector.lineTheta[i]
        val rho = detector.lineRho[i]
        val nx = cos(theta)
        val ny = sin(theta)
        val footX = cx + nx * rho
        val footY = cy + ny * rho
        // Positions along the line are measured from the foot of the perpendicular from the centre.
        val t0 = (detector.lineX1[i] - footX) * -ny + (detector.lineY1[i] - footY) * nx
        val t1 = (detector.lineX2[i] - footX) * -ny + (detector.lineY2[i] - footY) * nx

        val side = foregroundSide(s, footX, footY, nx, ny, t0, t1)
        if (side == DROP) return false
        val raised = side != SURFACE
        var plane = NO_PLANE
        var sharp = false
        if (raised) {
            sharp = fitRaw(s, side, footX, footY, nx, ny, t1 - t0)
            val known = sharp || (!nearDepthUnknown && fitSide(side, t1 - t0))
            if (known) plane = planeUnder(s, footX, footY, nx, ny, t0, t1, 1 - side)
            // Above the start, a smeared reading can fall on the desk's plane by chance, so there the
            // upright plane goes first; sideways, a tracked plane under the reading does.
            if (!sharp && uprightHolds(s, side, footX, footY, nx, ny, t0, t1) && (plane == NO_PLANE || uprightIsSteep)) {
                plane = UPRIGHT_PLANE
            } else if (!known) {
                return false // better no lock than one at a smeared distance
            }
        } else if (s.hasPlane) {
            plane = AIM_PLANE
        } else {
            // Without a plane only long lines are worth a lock; text rows and keys are not.
            if (!s.hasDepth || t1 - t0 < MIN_DEPTH_SURFACE_RUN_PX || !fitSurface(t1 - t0)) return false
            plane = planeUnder(s, footX, footY, nx, ny, t0, t1, NO_SIDE)
        }
        val o = out.lineCount * 3
        if (!lift(s, footX - ny * t0, footY + nx * t0, plane, inv0 + inv1 * t0, out.lineA, o)) return false
        if (!lift(s, footX - ny * t1, footY + nx * t1, plane, inv0 + inv1 * t1, out.lineB, o)) return false
        val len = distance(out.lineA, out.lineB, o)
        if (len < MIN_LINE_METERS || len > MAX_LINE_METERS) return false
        out.lineRaised[out.lineCount] = raised
        out.lineCount++
        val k = keptCount++
        keptTheta[k] = theta
        keptRho[k] = rho
        keptStart[k] = t0
        keptEnd[k] = t1
        keptPlane[k] = plane
        keptInv0[k] = inv0
        keptInv1[k] = inv1
        keptRaised[k] = raised
        keptSharp[k] = sharp
        return true
    }

    private fun findCorners(s: PerceptionSnapshot, cx: Float, cy: Float, out: PerceptionResult) {
        for (a in 0 until keptCount) {
            for (b in a + 1 until keptCount) {
                if (out.cornerCount >= out.maxCorners) return
                val ca = cos(keptTheta[a])
                val sa = sin(keptTheta[a])
                val cb = cos(keptTheta[b])
                val sb = sin(keptTheta[b])
                val det = ca * sb - sa * cb
                if (abs(det) < MIN_CORNER_SIN) continue
                val px = (keptRho[a] * sb - keptRho[b] * sa) / det
                val py = (ca * keptRho[b] - cb * keptRho[a]) / det
                if (px * px + py * py > CORNER_RADIUS_PX * CORNER_RADIUS_PX) continue
                // Both lines must nearly reach the corner. The gap allows for rounded corners, where
                // people aim at the point the two edges would meet in.
                val gap = (CORNER_GAP_METERS * imagePixelsPerMetre(a, out)).coerceIn(MIN_CORNER_GAP_PX, MAX_CORNER_GAP_PX)
                val ta = -sa * px + ca * py
                val tb = -sb * px + cb * py
                if (ta < keptStart[a] - gap || ta > keptEnd[a] + gap) continue
                if (tb < keptStart[b] - gap || tb > keptEnd[b] + gap) continue
                val useB = when {
                    keptRaised[a] != keptRaised[b] -> keptRaised[b]
                    keptSharp[a] != keptSharp[b] -> keptSharp[b] // raw depth beats an assumed plane
                    keptRaised[a] -> keptInv0[b] + keptInv1[b] * tb > keptInv0[a] + keptInv1[a] * ta // nearer
                    else -> false
                }
                val k = if (useB) b else a
                val inv = keptInv0[k] + keptInv1[k] * (if (useB) tb else ta)
                if (lift(s, cx + px, cy + py, keptPlane[k], inv, out.corner, out.cornerCount * 3)) {
                    out.cornerRaised[out.cornerCount] = keptRaised[k]
                    out.cornerCount++
                }
            }
        }
    }

    /** Image pixels per metre at kept line [k], from its own length in both. */
    private fun imagePixelsPerMetre(k: Int, out: PerceptionResult): Float {
        val metres = distance(out.lineA, out.lineB, k * 3)
        return if (metres < 1e-4f) 0f else (keptEnd[k] - keptStart[k]) / metres
    }

    /** Samples depth beside the line and says which side is in front: 0, 1, [SURFACE] or [DROP]. */
    private fun foregroundSide(s: PerceptionSnapshot, fx: Float, fy: Float, nx: Float, ny: Float, t0: Float, t1: Float): Int {
        inv0 = 0f
        inv1 = 0f
        nearDepthUnknown = false
        if (!s.hasDepth) return SURFACE
        var unknown0 = 0
        var unknown1 = 0
        var surface = 0
        var near0 = 0
        var near1 = 0
        var unsettled = 0
        for (p in 0 until POSITIONS) {
            val t = t0 + (t1 - t0) * (p + 0.5f) / POSITIONS
            sampleT[p] = t
            settledCount = p + 1
            val x = fx - ny * t
            val y = fy + nx * t
            sideSettled[0][p] = settle(s, x, y, nx, ny)
            sideDepth[0][p] = settledDepth
            sideSettled[1][p] = settle(s, x, y, -nx, -ny)
            sideDepth[1][p] = settledDepth
            val a = sideDepth[0][p]
            val b = sideDepth[1][p]
            if (a <= 0f || b <= 0f) continue
            val near = min(a, b)
            val nearSide = if (a < b) 0 else 1
            when {
                abs(a - b) <= max(MIN_STEP_MM, RELATIVE_STEP * near) -> if (sideSettled[0][p] || sideSettled[1][p]) surface++ else unsettled++
                !sideSettled[nearSide][p] -> {
                    unsettled++
                    if (max(a, b) > near * SILHOUETTE_RATIO) if (nearSide == 0) unknown0++ else unknown1++
                }
                nearSide == 0 -> near0++
                else -> near1++
            }
        }
        val raised = max(near0, near1)
        return when {
            surface + near0 + near1 + unsettled == 0 -> SURFACE // no usable depth here
            raised >= MIN_VOTES && raised > surface -> if (near0 >= near1) 0 else 1
            surface > unsettled -> SURFACE
            max(unknown0, unknown1) >= MIN_VOTES -> {
                nearDepthUnknown = true
                if (unknown0 >= unknown1) 0 else 1
            }
            else -> DROP
        }
    }

    /**
     * Walks away from the edge until depth changes no faster than a real surface can, then
     * extrapolates that surface back to the edge. Border smear is far steeper than any surface, so
     * it never settles. Writes [settledDepth] (mm; the last raw reading when unsettled, 0 = none).
     */
    private fun settle(s: PerceptionSnapshot, x: Float, y: Float, nx: Float, ny: Float): Boolean {
        val step = 1f / s.depthPerImagePixel
        settledDepth = 0f
        for (w in FIRST_WALK_PX..LAST_WALK_PX) {
            val d0 = depthAt(s, x + nx * w * step, y + ny * w * step)
            if (d0 <= 0) return false
            settledDepth = d0.toFloat()
            val d1 = depthAt(s, x + nx * (w + 1) * step, y + ny * (w + 1) * step)
            val d2 = depthAt(s, x + nx * (w + 2) * step, y + ny * (w + 2) * step)
            if (d1 <= 0 || d2 <= 0) return false
            val limit = max(MIN_SLOPE_MM, d0 * metresPerDepthPx * MAX_SURFACE_SLOPE)
            if (abs(d1 - d0) > limit || abs(d2 - d1) > limit) continue
            // A wide smear flattens out long before it reaches the object: depth that keeps falling
            // further in is not the object yet.
            val deep = depthAt(s, x + nx * (w + 1 + DEEP_PX) * step, y + ny * (w + 1 + DEEP_PX) * step)
            if (deep > 0 && d1 - deep > d1 * metresPerDepthPx * DEEP_PX * MAX_FALLING_SLOPE) continue
            // Start one pixel further in: the first settled one can still carry some smear.
            val d5 = depthAt(s, x + nx * (w + 1 + SLOPE_BASE_PX) * step, y + ny * (w + 1 + SLOPE_BASE_PX) * step)
            var slope = if (d5 > 0) (d5 - d1) / SLOPE_BASE_PX.toFloat() else 0f
            if (abs(slope) > limit) slope = 0f
            settledDepth = d1 - slope * (w + 1)
            return settledDepth > 0f
        }
        return false
    }

    private fun fitSide(side: Int, run: Float): Boolean {
        var n = 0
        for (p in 0 until POSITIONS) {
            if (!sideSettled[side][p] || sideDepth[side][p] <= 0f) continue
            val other = sideDepth[1 - side][p]
            if (other > 0f && other < sideDepth[side][p]) continue
            fitT[n] = sampleT[p]
            fitV[n++] = 1000f / sideDepth[side][p]
        }
        // A far background smears into the near side, worst towards corners, and a slope fitted
        // through that put a screen corner 10 cm too deep (device round 2026-12-25).
        val near = medianSettled(side)
        val farAway = medianSettled(1 - side) > near * SILHOUETTE_RATIO
        return if (farAway) fitSilhouette(n, run) else fit(n, run)
    }

    /**
     * Distance of a silhouette's near side from ARCore's *raw* depth. The smoothed map drags the
     * background over the object (a screen 0.33 m away read 0.5 m); the raw one jumps within a pixel
     * or two but is noisy and has holes. So: gather a band just inside the edge, find the nearest
     * distance many readings agree on, and fit only those. False when there is no such agreement.
     */
    private fun fitRaw(s: PerceptionSnapshot, side: Int, fx: Float, fy: Float, nx: Float, ny: Float, run: Float): Boolean {
        if (!s.hasRawDepth) return false
        val near = sideMedian(side)
        if (near <= 0f || sideMedian(1 - side) < near * SILHOUETTE_RATIO) return false
        val sign = if (side == 0) 1f else -1f
        val step = 1f / s.depthPerImagePixel
        var n = 0
        for (p in 0 until POSITIONS) for (w in RAW_FIRST_PX..RAW_LAST_PX) {
            val d = rawAt(s, fx - ny * sampleT[p] + sign * nx * w * step, fy + nx * sampleT[p] + sign * ny * w * step)
            rawBand[p * RAW_WIDTH + w - RAW_FIRST_PX] = d.toFloat()
            if (d > 0) scratch[n++] = d.toFloat()
        }
        java.util.Arrays.sort(scratch, 0, n)
        var from = -1
        var end = 0
        for (i in 0 until n) {
            end = max(end, i)
            while (end < n && scratch[end] <= scratch[i] * RAW_AGREEMENT) end++
            if (end - i >= RAW_MIN_READINGS) {
                from = i
                break
            }
        }
        if (from < 0) return false
        val low = scratch[from]
        val high = low * RAW_AGREEMENT
        // Far beyond the smoothed reading this is the background. A little beyond is normal: the
        // smoothed map can also read slightly near (0.29 m for 0.31, device round 2026-12-25).
        if (low > near * RAW_MAX_BEYOND) return false
        var m = 0
        for (p in 0 until POSITIONS) {
            var k = 0
            for (w in 0 until RAW_WIDTH) {
                val d = rawBand[p * RAW_WIDTH + w]
                if (d in low..high) scratch[k++] = d
            }
            if (k < 2) continue
            fitT[m] = sampleT[p]
            fitV[m++] = 1000f / median(k)
        }
        return fitSilhouette(m, run)
    }

    private fun sideMedian(side: Int): Float {
        var n = 0
        for (p in 0 until settledCount) if (sideDepth[side][p] > 0f) scratch[n++] = sideDepth[side][p]
        return if (n == 0) 0f else median(n)
    }

    private fun fitSurface(run: Float): Boolean {
        var n = 0
        for (p in 0 until POSITIONS) {
            if (!sideSettled[0][p] || !sideSettled[1][p]) continue
            fitT[n] = sampleT[p]
            fitV[n++] = 2000f / (sideDepth[0][p] + sideDepth[1][p])
        }
        return fit(n, run)
    }

    /** Like [fit], but keeps a slope only when nearly every reading agrees with it; else the edge is level. */
    private fun fitSilhouette(n: Int, run: Float): Boolean {
        if (!fit(n, run)) return false
        if (inv1 == 0f) return true
        var agree = 0
        for (i in 0 until n) {
            val expected = inv0 + inv1 * fitT[i]
            if (abs(fitV[i] - expected) <= SLOPE_AGREEMENT * expected) agree++
        }
        if (agree >= POSITIONS - 1) return true
        inv1 = 0f
        for (i in 0 until n) scratch[i] = fitV[i]
        inv0 = median(n)
        return inv0 > 0f
    }

    /**
     * Median-slope line through inverse depth (which is exactly linear along a straight edge), so
     * single bad readings do not turn it. A slope smaller than the scatter is treated as none.
     */
    private fun fit(n: Int, run: Float): Boolean {
        if (n < MIN_VOTES) return false
        var m = 0
        for (i in 0 until n) for (j in i + 1 until n) scratch[m++] = (fitV[j] - fitV[i]) / (fitT[j] - fitT[i])
        inv1 = median(m)
        for (i in 0 until n) scratch[i] = fitV[i] - inv1 * fitT[i]
        inv0 = median(n)
        for (i in 0 until n) scratch[i] = abs(fitV[i] - inv1 * fitT[i] - inv0)
        if (abs(inv1) * run < SCATTER_FACTOR * median(n)) {
            inv1 = 0f
            for (i in 0 until n) scratch[i] = fitV[i]
            inv0 = median(n)
        }
        return inv0 > 0f
    }

    private fun medianSettled(side: Int): Float {
        var n = 0
        for (p in 0 until settledCount) if (sideSettled[side][p]) scratch[n++] = sideDepth[side][p]
        return if (n == 0) 0f else median(n)
    }

    private fun median(n: Int): Float {
        java.util.Arrays.sort(scratch, 0, n)
        return if (n % 2 == 1) scratch[n / 2] else (scratch[n / 2 - 1] + scratch[n / 2]) / 2f
    }

    /**
     * The tracked plane both line ends lie on, or [NO_PLANE]. A plane that also holds the
     * background beside a raised edge is the surface behind it (a lid just above a desk), so it
     * is not used.
     */
    private fun planeUnder(s: PerceptionSnapshot, fx: Float, fy: Float, nx: Float, ny: Float, t0: Float, t1: Float, farSide: Int): Int {
        if (s.planeCount == 0) return NO_PLANE
        if (!lift(s, fx - ny * t0, fy + nx * t0, NO_PLANE, inv0 + inv1 * t0, pointA, 0)) return NO_PLANE
        if (!lift(s, fx - ny * t1, fy + nx * t1, NO_PLANE, inv0 + inv1 * t1, pointB, 0)) return NO_PLANE
        var hasFar = false
        if (farSide != NO_SIDE) {
            var best = Float.MAX_VALUE
            for (p in 0 until POSITIONS) {
                if (!sideSettled[farSide][p] || abs(sampleT[p]) >= best) continue
                val z = sideDepth[farSide][p]
                if (lift(s, fx - ny * sampleT[p], fy + nx * sampleT[p], NO_PLANE, 1000f / z, far, 0)) {
                    best = abs(sampleT[p])
                    hasFar = true
                }
            }
        }
        var found = NO_PLANE
        var bestOffset = PLANE_TOLERANCE_METERS
        for (i in 0 until s.planeCount) {
            val offset = max(planeOffset(s, i, pointA), planeOffset(s, i, pointB))
            if (offset > bestOffset) continue
            if (hasFar && planeOffset(s, i, far) <= PLANE_TOLERANCE_METERS) continue
            bestOffset = offset
            found = i
        }
        return found
    }

    /**
     * Whether an edge against a far background belongs on the upright plane through the line's
     * start. ARCore can smear such an edge across its whole depth patch (a screen 0.38 m away read
     * 0.5–1.2 m, device round 2026-12-25). Smear only adds distance, so a reading behind that plane
     * proves nothing, while one in front of it is real. From a start on a flat surface only a line
     * going mostly up or down is taken to be upright; the far edge of a table is not.
     */
    private fun uprightHolds(s: PerceptionSnapshot, side: Int, fx: Float, fy: Float, nx: Float, ny: Float, t0: Float, t1: Float): Boolean {
        if (!s.hasUpright) return false
        val near = sideMedian(side)
        if (near <= 0f || sideMedian(1 - side) < near * SILHOUETTE_RATIO) return false
        val t = 0f.coerceIn(min(t0, t1), max(t0, t1)) // the part of the edge nearest the aim
        if (!lift(s, fx - ny * t, fy + nx * t, UPRIGHT_PLANE, 0f, pointA, 0)) return false
        var depth = 0f
        for (k in 0 until 3) depth += (pointA[k] - s.cameraPosition[k]) * s.cameraForward[k]
        if (depth < MIN_UPRIGHT_DEPTH_METERS || depth > near / 1000f) return false
        val dx = pointA[0] - s.uprightPoint[0]
        val dy = pointA[1] - s.uprightPoint[1]
        val dz = pointA[2] - s.uprightPoint[2]
        val sideways = dx * dx + dz * dz
        if (sideways + dy * dy > MAX_UPRIGHT_REACH_METERS * MAX_UPRIGHT_REACH_METERS) return false
        uprightIsSteep = dy * dy >= sideways
        return uprightIsSteep || !startsOnSurface(s)
    }

    private fun startsOnSurface(s: PerceptionSnapshot): Boolean {
        for (i in 0 until s.planeCount) if (planeOffset(s, i, s.uprightPoint) <= PLANE_TOLERANCE_METERS) return true
        return false
    }

    private fun planeOffset(s: PerceptionSnapshot, i: Int, p: FloatArray): Float {
        val o = i * 3
        return abs(
            (p[0] - s.planePoints[o]) * s.planeNormals[o] +
                (p[1] - s.planePoints[o + 1]) * s.planeNormals[o + 1] +
                (p[2] - s.planePoints[o + 2]) * s.planeNormals[o + 2],
        )
    }

    private fun depthAt(s: PerceptionSnapshot, wx: Float, wy: Float): Int = read(s, s.depthMm, wx, wy)

    private fun rawAt(s: PerceptionSnapshot, wx: Float, wy: Float): Int = read(s, s.rawDepthMm, wx, wy)

    private fun read(s: PerceptionSnapshot, map: ShortArray, wx: Float, wy: Float): Int {
        val x = ((s.windowOriginX + wx) * s.depthPerImagePixel - s.depthOriginX).roundToInt()
        val y = ((s.windowOriginY + wy) * s.depthPerImagePixel - s.depthOriginY).roundToInt()
        if (x < 0 || y < 0 || x >= s.depthWidth || y >= s.depthHeight) return 0
        return map[y * s.depthWidth + x].toInt() and 0xFFFF
    }

    /** Sideways distance one depth pixel covers per metre of depth, at the window centre. */
    private fun depthPixelScale(s: PerceptionSnapshot): Float {
        if (!s.hasDepth) return 0f
        val x = s.windowWidth / 2f
        val y = s.windowHeight / 2f
        if (!castRay(s, x, y)) return 0f
        val ax = ray[3]; val ay = ray[4]; val az = ray[5]
        if (!castRay(s, x + 1f / s.depthPerImagePixel, y)) return 0f
        val dx = ray[3] - ax; val dy = ray[4] - ay; val dz = ray[5] - az
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun castRay(s: PerceptionSnapshot, wx: Float, wy: Float): Boolean {
        val ix = s.windowOriginX + wx
        val iy = s.windowOriginY + wy
        val m = s.imageToView
        val vx = m[0] * ix + m[1] * iy + m[2]
        val vy = m[3] * ix + m[4] * iy + m[5]
        return Mat4.unprojectRay(s.invViewProjection, s.viewWidth, s.viewHeight, vx, vy, ray)
    }

    /** Window point → world point, on [plane] or, for [NO_PLANE], at inverse depth [inv] (1/m). */
    private fun lift(s: PerceptionSnapshot, wx: Float, wy: Float, plane: Int, inv: Float, out: FloatArray, o: Int): Boolean {
        if (!castRay(s, wx, wy)) return false
        val c = s.cameraPosition
        val t: Float
        if (plane == NO_PLANE) {
            val along = ray[3] * s.cameraForward[0] + ray[4] * s.cameraForward[1] + ray[5] * s.cameraForward[2]
            if (along < 1e-3f || inv <= 1e-3f) return false
            t = 1f / inv / along
        } else {
            val pp = when (plane) { AIM_PLANE -> s.planePoint; UPRIGHT_PLANE -> s.uprightPoint; else -> s.planePoints }
            val pn = when (plane) { AIM_PLANE -> s.planeNormal; UPRIGHT_PLANE -> s.uprightNormal; else -> s.planeNormals }
            val q = if (plane < 0) 0 else plane * 3
            val denom = ray[3] * pn[q] + ray[4] * pn[q + 1] + ray[5] * pn[q + 2]
            if (abs(denom) < 1e-4f) return false
            t = ((pp[q] - c[0]) * pn[q] + (pp[q + 1] - c[1]) * pn[q + 1] + (pp[q + 2] - c[2]) * pn[q + 2]) / denom
        }
        if (t <= 0f || t > MAX_RANGE_METERS) return false
        out[o] = c[0] + ray[3] * t
        out[o + 1] = c[1] + ray[4] * t
        out[o + 2] = c[2] + ray[5] * t
        return true
    }

    private fun distance(a: FloatArray, b: FloatArray, o: Int): Float {
        val dx = a[o] - b[o]
        val dy = a[o + 1] - b[o + 1]
        val dz = a[o + 2] - b[o + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val MAX_LINES = 4
        const val POSITIONS = 9
        const val MIN_VOTES = 3

        const val SURFACE = -1
        const val DROP = -2
        const val NO_SIDE = -1
        const val NO_PLANE = -1
        const val AIM_PLANE = -2
        const val UPRIGHT_PLANE = -3
        const val MIN_UPRIGHT_DEPTH_METERS = 0.1f
        const val MAX_UPRIGHT_REACH_METERS = 1.5f
        const val DEEP_PX = 10
        const val MAX_FALLING_SLOPE = 0.6f // about 30° towards the camera

        const val FIRST_WALK_PX = 2
        const val LAST_WALK_PX = 16 // smear reached 10 px into a laptop screen on 2026-12-25
        const val SLOPE_BASE_PX = 4
        const val MAX_SURFACE_SLOPE = 2f // tan 63°: steeper than this is border smear
        const val MIN_SLOPE_MM = 2f
        /** Above a laptop deck's 15 mm over the desk, where noise kept flipping the edge's type. */
        const val MIN_STEP_MM = 25f
        const val RAW_FIRST_PX = 2
        const val RAW_LAST_PX = 7
        const val RAW_WIDTH = RAW_LAST_PX - RAW_FIRST_PX + 1
        const val RAW_AGREEMENT = 1.08f
        const val RAW_MIN_READINGS = 14 // of 54
        const val RAW_MAX_BEYOND = 1.25f
        const val RELATIVE_STEP = 0.03f
        const val SCATTER_FACTOR = 3f
        const val SILHOUETTE_RATIO = 1.5f
        const val SLOPE_AGREEMENT = 0.01f
        const val PLANE_TOLERANCE_METERS = 0.02f
        const val MIN_DEPTH_SURFACE_RUN_PX = 100f

        const val MIN_CORNER_SIN = 0.5736f // sin 35°
        const val CORNER_RADIUS_PX = 48f
        const val CORNER_GAP_METERS = 0.015f
        const val MIN_CORNER_GAP_PX = 12f
        const val MAX_CORNER_GAP_PX = 48f
        const val MIN_LINE_METERS = 0.005f
        const val MAX_LINE_METERS = 2f
        const val MAX_RANGE_METERS = 10f
    }
}
