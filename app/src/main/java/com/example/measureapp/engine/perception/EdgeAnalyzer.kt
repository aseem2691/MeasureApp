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
 * Turns the image lines around the aim into world-space edges and corners (spec §7.3).
 * Occluding edges (a depth step across the line) are lifted at the flat foreground depth;
 * surface edges are ray-cast onto the plane under the aim. Allocation-free.
 */
class EdgeAnalyzer(maxWindow: Int = 160) {
    val detector = EdgeDetector2D(maxWindow, maxWindow, MAX_LINES)

    private val ray = FloatArray(6)
    private val keptTheta = FloatArray(MAX_LINES)
    private val keptRho = FloatArray(MAX_LINES)
    private val keptDepth = FloatArray(MAX_LINES)
    private var keptCount = 0
    private var flatMean = 0f

    fun analyze(s: PerceptionSnapshot, out: PerceptionResult) {
        out.reset()
        out.timestampMs = s.timestampMs
        keptCount = 0
        val n = detector.detect(s.gray, s.windowWidth, s.windowHeight)
        val cx = (s.windowWidth - 1) / 2f
        val cy = (s.windowHeight - 1) / 2f

        for (i in 0 until n) {
            if (out.lineCount >= out.maxLines) break
            val theta = detector.lineTheta[i]
            val rho = detector.lineRho[i]
            val nx = cos(theta)
            val ny = sin(theta)
            val dx = -ny
            val dy = nx
            val footX = cx + nx * rho
            val footY = cy + ny * rho
            val z = foregroundDepthMm(s, footX, footY, nx, ny)
            if (z < 0f) continue
            val o = out.lineCount * 3
            if (!lift(s, footX - dx * HALF_LENGTH_PX, footY - dy * HALF_LENGTH_PX, z, out.lineA, o)) continue
            if (!lift(s, footX + dx * HALF_LENGTH_PX, footY + dy * HALF_LENGTH_PX, z, out.lineB, o)) continue
            val len = distance(out.lineA, out.lineB, o)
            if (len < MIN_LINE_METERS || len > MAX_LINE_METERS) continue
            out.lineRaised[out.lineCount] = z > 0f
            out.lineCount++
            keptTheta[keptCount] = theta
            keptRho[keptCount] = rho
            keptDepth[keptCount] = z
            keptCount++
        }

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
                val za = keptDepth[a]
                val zb = keptDepth[b]
                val z = if (za > 0f && zb > 0f) min(za, zb) else max(za, zb)
                if (lift(s, cx + px, cy + py, z, out.corner, out.cornerCount * 3)) out.cornerCount++
            }
        }
    }

    /**
     * 0 = surface edge (no depth step or no depth); > 0 = occluding edge, flat foreground depth
     * in mm; -1 = occluding but the foreground never flattens (depth bleed) → drop the line.
     */
    private fun foregroundDepthMm(s: PerceptionSnapshot, fx: Float, fy: Float, nx: Float, ny: Float): Float {
        if (!s.hasDepth) return 0f
        val offset = SIDE_DEPTH_PX / s.depthPerImagePixel
        val dA = depthAt(s, fx + nx * offset, fy + ny * offset)
        val dB = depthAt(s, fx - nx * offset, fy - ny * offset)
        if (dA <= 0 || dB <= 0) return 0f
        val near = min(dA, dB)
        if (abs(dA - dB) <= max(MIN_STEP_MM, RELATIVE_STEP * near)) return 0f
        val sign = if (dA < dB) 1f else -1f
        for (step in 0..MAX_WALK_PX) {
            val dist = (SIDE_DEPTH_PX + step) / s.depthPerImagePixel
            if (isFlat(s, fx + sign * nx * dist, fy + sign * ny * dist)) return flatMean
        }
        return -1f
    }

    private fun depthIndexX(s: PerceptionSnapshot, wx: Float): Int =
        ((s.windowOriginX + wx) * s.depthPerImagePixel - s.depthOriginX).roundToInt()

    private fun depthIndexY(s: PerceptionSnapshot, wy: Float): Int =
        ((s.windowOriginY + wy) * s.depthPerImagePixel - s.depthOriginY).roundToInt()

    private fun depthAt(s: PerceptionSnapshot, wx: Float, wy: Float): Int {
        val x = depthIndexX(s, wx)
        val y = depthIndexY(s, wy)
        if (x < 0 || y < 0 || x >= s.depthWidth || y >= s.depthHeight) return 0
        return s.depthMm[y * s.depthWidth + x].toInt() and 0xFFFF
    }

    /** 3×3 depth patch at a window point is flat (low variance, all valid); mean goes to [flatMean]. */
    private fun isFlat(s: PerceptionSnapshot, wx: Float, wy: Float): Boolean {
        val x0 = depthIndexX(s, wx)
        val y0 = depthIndexY(s, wy)
        if (x0 < 1 || y0 < 1 || x0 >= s.depthWidth - 1 || y0 >= s.depthHeight - 1) return false
        var sum = 0f
        var sumSq = 0f
        for (y in y0 - 1..y0 + 1) {
            for (x in x0 - 1..x0 + 1) {
                val d = (s.depthMm[y * s.depthWidth + x].toInt() and 0xFFFF).toFloat()
                if (d <= 0f) return false
                sum += d
                sumSq += d * d
            }
        }
        val mean = sum / 9f
        val variance = sumSq / 9f - mean * mean
        val allowed = max(MIN_FLAT_VARIANCE, (FLAT_RELATIVE * mean) * (FLAT_RELATIVE * mean))
        if (variance > allowed) return false
        flatMean = mean
        return true
    }

    /** Window point → world point, at [depthMm] along the view axis when > 0, else on the plane hint. */
    private fun lift(s: PerceptionSnapshot, wx: Float, wy: Float, depthMm: Float, out: FloatArray, o: Int): Boolean {
        val ix = s.windowOriginX + wx
        val iy = s.windowOriginY + wy
        val m = s.imageToView
        val vx = m[0] * ix + m[1] * iy + m[2]
        val vy = m[3] * ix + m[4] * iy + m[5]
        if (!Mat4.unprojectRay(s.invViewProjection, s.viewWidth, s.viewHeight, vx, vy, ray)) return false
        val c = s.cameraPosition
        val t: Float
        if (depthMm > 0f) {
            val along = ray[3] * s.cameraForward[0] + ray[4] * s.cameraForward[1] + ray[5] * s.cameraForward[2]
            if (along < 1e-3f) return false
            t = depthMm / 1000f / along
        } else {
            if (!s.hasPlane) return false
            val pn = s.planeNormal
            val denom = ray[3] * pn[0] + ray[4] * pn[1] + ray[5] * pn[2]
            if (abs(denom) < 1e-4f) return false
            val pp = s.planePoint
            t = ((pp[0] - c[0]) * pn[0] + (pp[1] - c[1]) * pn[1] + (pp[2] - c[2]) * pn[2]) / denom
            if (t <= 0f || t > MAX_RANGE_METERS) return false
        }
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
        const val HALF_LENGTH_PX = 30f
        const val SIDE_DEPTH_PX = 2f
        const val MAX_WALK_PX = 3
        const val MIN_STEP_MM = 15f
        const val RELATIVE_STEP = 0.03f
        const val MIN_FLAT_VARIANCE = 4f
        const val FLAT_RELATIVE = 0.005f
        const val MIN_CORNER_SIN = 0.5736f // sin 35°
        const val CORNER_RADIUS_PX = 48f
        const val MIN_LINE_METERS = 0.01f
        const val MAX_LINE_METERS = 2f
        const val MAX_RANGE_METERS = 10f
    }
}
