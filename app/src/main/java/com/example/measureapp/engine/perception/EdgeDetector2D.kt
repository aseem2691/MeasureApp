package com.example.measureapp.engine.perception

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Straight-edge finder for a grayscale window (spec §7.3 step 1). Sobel → adaptive threshold →
 * gradient-aligned Hough → non-maximum suppression → support walk. Every buffer is allocated
 * in the constructor; [detect] allocates nothing.
 */
class EdgeDetector2D(private val maxWidth: Int, private val maxHeight: Int, val maxLines: Int = 4) {

    var minSupport = 40
    var minContrast = 18f
    var minMagnitude = 96
    var maxAttempts = 12

    var lineCount = 0
        private set
    val lineX1 = FloatArray(maxLines)
    val lineY1 = FloatArray(maxLines)
    val lineX2 = FloatArray(maxLines)
    val lineY2 = FloatArray(maxLines)
    val lineTheta = FloatArray(maxLines)
    val lineRho = FloatArray(maxLines)
    val lineSupport = IntArray(maxLines)
    val lineContrast = FloatArray(maxLines)

    private val gx = IntArray(maxWidth * maxHeight)
    private val gy = IntArray(maxWidth * maxHeight)
    private val mag = IntArray(maxWidth * maxHeight)
    private val edgeBin = IntArray(maxWidth * maxHeight)
    private val histogram = IntArray(MAX_MAGNITUDE + 1)
    private val diag = ceil(sqrt((maxWidth * maxWidth + maxHeight * maxHeight).toDouble())).toInt()
    private val rhoBins = 2 * diag + 1
    private val acc = IntArray(THETA_BINS * rhoBins)
    private val cosT = FloatArray(THETA_BINS) { cos(it * THETA_STEP).toFloat() }
    private val sinT = FloatArray(THETA_BINS) { sin(it * THETA_STEP).toFloat() }

    private var gray: ByteArray = ByteArray(0)
    private var stride = 0
    private var width = 0
    private var height = 0
    private var threshold = 0

    fun detect(gray: ByteArray, width: Int, height: Int, stride: Int = width): Int {
        lineCount = 0
        if (width < 8 || height < 8 || width > maxWidth || height > maxHeight) return 0
        this.gray = gray
        this.stride = stride
        this.width = width
        this.height = height
        sobel()
        threshold = max(percentile(0.85f), minMagnitude)
        vote()
        // Texture such as wood grain collects votes without forming a line, so a failed peak must not
        // use up one of the lines (it hid a laptop's front edge, device round 2026-12-25).
        for (attempt in 0 until maxAttempts) {
            if (lineCount >= maxLines) break
            var best = 0
            var bestIndex = -1
            for (i in acc.indices) {
                if (acc[i] > best) {
                    best = acc[i]
                    bestIndex = i
                }
            }
            if (bestIndex < 0 || best < minSupport) break
            val tBin = bestIndex / rhoBins
            val rBin = bestIndex % rhoBins
            suppress(tBin, rBin)
            extract(tBin, (rBin - diag).toFloat())
        }
        return lineCount
    }

    private fun px(x: Int, y: Int): Int = gray[y * stride + x].toInt() and 0xFF

    private fun sobel() {
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val a = px(x - 1, y - 1); val b = px(x, y - 1); val c = px(x + 1, y - 1)
                val d = px(x - 1, y); val f = px(x + 1, y)
                val g = px(x - 1, y + 1); val hh = px(x, y + 1); val i = px(x + 1, y + 1)
                val sx = (c + 2 * f + i) - (a + 2 * d + g)
                val sy = (g + 2 * hh + i) - (a + 2 * b + c)
                val idx = y * maxWidth + x
                gx[idx] = sx
                gy[idx] = sy
                mag[idx] = minOf(abs(sx) + abs(sy), MAX_MAGNITUDE)
            }
        }
    }

    private fun percentile(p: Float): Int {
        histogram.fill(0)
        var count = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                histogram[mag[y * maxWidth + x]]++
                count++
            }
        }
        val target = (count * p).toInt()
        var acc = 0
        for (m in histogram.indices) {
            acc += histogram[m]
            if (acc >= target) return m
        }
        return MAX_MAGNITUDE
    }

    private fun vote() {
        acc.fill(0)
        val cx = (width - 1) / 2f
        val cy = (height - 1) / 2f
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val idx = y * maxWidth + x
                if (mag[idx] < threshold) {
                    edgeBin[idx] = -1
                    continue
                }
                var phi = atan2(gy[idx].toFloat(), gx[idx].toFloat())
                if (phi < 0f) phi += PI.toFloat()
                if (phi >= PI.toFloat()) phi -= PI.toFloat()
                val bin = (phi / THETA_STEP).roundToInt() % THETA_BINS
                edgeBin[idx] = bin
                val rx = x - cx
                val ry = y - cy
                for (k in -VOTE_SPREAD..VOTE_SPREAD) {
                    val t = (bin + k + THETA_BINS) % THETA_BINS
                    val rho = (rx * cosT[t] + ry * sinT[t]).roundToInt() + diag
                    acc[t * rhoBins + rho]++
                }
            }
        }
    }

    private fun suppress(tBin: Int, rBin: Int) {
        val rho = rBin - diag
        for (dt in -SUPPRESS_THETA..SUPPRESS_THETA) {
            var t = tBin + dt
            var r = rho
            if (t < 0) { t += THETA_BINS; r = -rho } else if (t >= THETA_BINS) { t -= THETA_BINS; r = -rho }
            for (dr in -SUPPRESS_RHO..SUPPRESS_RHO) {
                val rr = r + dr + diag
                if (rr in 0 until rhoBins) acc[t * rhoBins + rr] = 0
            }
        }
    }

    /** Walks the peak line, keeps its longest supported run and stores it when strong enough. */
    private fun extract(tBin: Int, rho: Float) {
        if (lineCount >= maxLines) return
        val nx = cosT[tBin]
        val ny = sinT[tBin]
        val dx = -ny
        val dy = nx
        val cx = (width - 1) / 2f
        val cy = (height - 1) / 2f
        val footX = cx + nx * rho
        val footY = cy + ny * rho

        var bestStart = 0
        var bestEnd = -1
        var bestHits = 0
        var runStart = 0
        var runEnd = -1
        var runHits = 0
        var gap = 0
        var inRun = false
        for (t in -diag..diag) {
            val hit = edgeAt(footX + dx * t, footY + dy * t, nx, ny, tBin)
            if (hit) {
                if (!inRun) {
                    inRun = true
                    runStart = t
                    runHits = 0
                }
                runEnd = t
                runHits++
                gap = 0
            } else if (inRun) {
                gap++
                if (gap > MAX_GAP) {
                    if (runHits > bestHits) { bestHits = runHits; bestStart = runStart; bestEnd = runEnd }
                    inRun = false
                }
            }
        }
        if (inRun && runHits > bestHits) { bestHits = runHits; bestStart = runStart; bestEnd = runEnd }
        if (bestHits < minSupport) return

        var contrastSum = 0f
        var samples = 0
        var t = bestStart
        while (t <= bestEnd) {
            val sx = footX + dx * t
            val sy = footY + dy * t
            val a = sample(sx + nx * CONTRAST_OFFSET, sy + ny * CONTRAST_OFFSET)
            val b = sample(sx - nx * CONTRAST_OFFSET, sy - ny * CONTRAST_OFFSET)
            if (a >= 0 && b >= 0) {
                contrastSum += abs(a - b)
                samples++
            }
            t += 2
        }
        val contrast = if (samples == 0) 0f else contrastSum / samples
        if (contrast < minContrast) return

        val i = lineCount++
        lineX1[i] = footX + dx * bestStart
        lineY1[i] = footY + dy * bestStart
        lineX2[i] = footX + dx * bestEnd
        lineY2[i] = footY + dy * bestEnd
        lineTheta[i] = tBin * THETA_STEP.toFloat()
        lineRho[i] = rho
        lineSupport[i] = bestHits
        lineContrast[i] = contrast
    }

    /** True when an aligned edge pixel lies within ±1 px of (x, y) across the line. */
    private fun edgeAt(x: Float, y: Float, nx: Float, ny: Float, tBin: Int): Boolean {
        for (o in -1..1) {
            val ix = (x + nx * o).roundToInt()
            val iy = (y + ny * o).roundToInt()
            if (ix < 1 || iy < 1 || ix >= width - 1 || iy >= height - 1) continue
            val bin = edgeBin[iy * maxWidth + ix]
            if (bin < 0) continue
            val diff = abs(bin - tBin)
            if (minOf(diff, THETA_BINS - diff) <= VOTE_SPREAD) return true
        }
        return false
    }

    private fun sample(x: Float, y: Float): Int {
        val ix = x.roundToInt()
        val iy = y.roundToInt()
        if (ix < 0 || iy < 0 || ix >= width || iy >= height) return -1
        return px(ix, iy)
    }

    private companion object {
        const val THETA_BINS = 90
        const val THETA_STEP = PI / THETA_BINS
        const val VOTE_SPREAD = 7
        const val SUPPRESS_THETA = 3
        const val SUPPRESS_RHO = 8
        const val MAX_GAP = 4
        const val CONTRAST_OFFSET = 2.5f
        const val MAX_MAGNITUDE = 2040
    }
}
