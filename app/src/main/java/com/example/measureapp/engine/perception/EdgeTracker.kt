package com.example.measureapp.engine.perception

import com.example.measureapp.engine.snap.SnapTargets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Temporal confirmation of world-space edges and corners (spec §7.3 step 4): a feature becomes
 * a snap target only after it reappears in the same place in 3 of the last 4 analyses, then stays
 * one until its track is dropped (hysteresis — without it a single missed analysis released the
 * lock, median lock 0.13 s on device). Rejects one-off false edges. Allocation-free.
 */
class EdgeTracker(private val maxTracks: Int = 8) {

    private val eActive = BooleanArray(maxTracks)
    private val eA = FloatArray(maxTracks * 3)
    private val eB = FloatArray(maxTracks * 3)
    private val eHistory = IntArray(maxTracks)
    private val eLastSeen = LongArray(maxTracks)
    private val eId = LongArray(maxTracks)
    private val eConfirmed = BooleanArray(maxTracks)
    private val eSeen = IntArray(maxTracks)
    private val eRaised = BooleanArray(maxTracks)

    private val cActive = BooleanArray(maxTracks)
    private val cP = FloatArray(maxTracks * 3)
    private val cHistory = IntArray(maxTracks)
    private val cLastSeen = LongArray(maxTracks)
    private val cConfirmed = BooleanArray(maxTracks)
    private val cId = LongArray(maxTracks)
    private val cRaised = BooleanArray(maxTracks)

    private var nextId = 1L
    private val done = BooleanArray(16)
    private var matchDistance = 0f

    fun update(r: PerceptionResult, nowMs: Long) {
        for (t in 0 until maxTracks) {
            if (eActive[t]) eHistory[t] = (eHistory[t] shl 1) and WINDOW_MASK
            if (cActive[t]) cHistory[t] = (cHistory[t] shl 1) and WINDOW_MASK
        }
        // Closest pairs first: taken in detection order, neighbours a few millimetres apart (a lid
        // and its display) could swap tracks and pull both to a wrong place.
        done.fill(false)
        for (round in 0 until r.lineCount) {
            var line = -1
            var track = -1
            var nearest = Float.MAX_VALUE
            for (i in 0 until r.lineCount) {
                if (done[i]) continue
                val t = matchEdge(r, i)
                if (line < 0 || (t >= 0 && matchDistance < nearest)) {
                    line = i
                    track = t
                    nearest = if (t >= 0) matchDistance else Float.MAX_VALUE
                }
            }
            done[line] = true
            if (track >= 0) mergeEdge(track, r, line, nowMs) else spawnEdge(r, line, nowMs)
        }
        done.fill(false)
        for (round in 0 until r.cornerCount) {
            var corner = -1
            var track = -1
            var nearest = Float.MAX_VALUE
            for (i in 0 until r.cornerCount) {
                if (done[i]) continue
                val t = matchCorner(r, i)
                if (corner < 0 || (t >= 0 && matchDistance < nearest)) {
                    corner = i
                    track = t
                    nearest = if (t >= 0) matchDistance else Float.MAX_VALUE
                }
            }
            done[corner] = true
            if (track >= 0) mergeCorner(track, r, corner, nowMs) else spawnCorner(r, corner, nowMs)
        }
        for (t in 0 until maxTracks) {
            // A confirmed feature rides out KEEP_MS of misses: a corner needs both its edges found,
            // and dropping it after four missed analyses kept turning CORNER locks into EDGE ones.
            if (eActive[t] && (nowMs - eLastSeen[t] > KEEP_MS || (!eConfirmed[t] && eHistory[t] == 0))) eActive[t] = false
            if (cActive[t] && (nowMs - cLastSeen[t] > KEEP_MS || (!cConfirmed[t] && cHistory[t] == 0))) cActive[t] = false
            eConfirmed[t] = eActive[t] && (eConfirmed[t] || reachesConfirmation(eHistory[t]))
            cConfirmed[t] = cActive[t] && (cConfirmed[t] || reachesConfirmation(cHistory[t]))
        }
    }

    fun addTargets(out: SnapTargets) {
        for (t in 0 until maxTracks) {
            if (eActive[t] && eConfirmed[t]) {
                val o = t * 3
                out.addEdge(eId[t], eA[o], eA[o + 1], eA[o + 2], eB[o], eB[o + 1], eB[o + 2], eRaised[t])
            }
            if (cActive[t] && cConfirmed[t]) {
                val o = t * 3
                out.addCorner(cId[t], cP[o], cP[o + 1], cP[o + 2], cRaised[t])
            }
        }
    }

    fun confirmedEdgeCount(): Int = (0 until maxTracks).count { eActive[it] && eConfirmed[it] }
    fun confirmedCornerCount(): Int = (0 until maxTracks).count { cActive[it] && cConfirmed[it] }
    fun trackCount(): Int = (0 until maxTracks).count { eActive[it] }

    fun clear() {
        eActive.fill(false)
        cActive.fill(false)
        eConfirmed.fill(false)
        cConfirmed.fill(false)
    }

    private fun reachesConfirmation(history: Int) = Integer.bitCount(history) >= CONFIRM_HITS

    /**
     * Length of offset (ox, oy, oz) at point (x, y, z). For [raised] features the part along the
     * line of sight is left out while it stays within [RAISED_DEPTH_OFFSET].
     */
    private fun sidewaysOffset(r: PerceptionResult, x: Float, y: Float, z: Float, ox: Float, oy: Float, oz: Float, raised: Boolean): Float {
        val sq = ox * ox + oy * oy + oz * oz
        if (!raised) return sqrt(sq)
        val sx = x - r.cameraPosition[0]
        val sy = y - r.cameraPosition[1]
        val sz = z - r.cameraPosition[2]
        val sLen = sqrt(sx * sx + sy * sy + sz * sz)
        if (sLen < 1e-6f) return sqrt(sq)
        val along = (ox * sx + oy * sy + oz * sz) / sLen
        if (abs(along) > RAISED_DEPTH_OFFSET) return Float.MAX_VALUE
        return sqrt(max(0f, sq - along * along))
    }

    private fun matchEdge(r: PerceptionResult, i: Int): Int {
        val o = i * 3
        val ndx = r.lineB[o] - r.lineA[o]
        val ndy = r.lineB[o + 1] - r.lineA[o + 1]
        val ndz = r.lineB[o + 2] - r.lineA[o + 2]
        val nLen = sqrt(ndx * ndx + ndy * ndy + ndz * ndz)
        if (nLen < 1e-6f) return -1
        val mx = (r.lineA[o] + r.lineB[o]) / 2f
        val my = (r.lineA[o + 1] + r.lineB[o + 1]) / 2f
        val mz = (r.lineA[o + 2] + r.lineB[o + 2]) / 2f
        // Depth places raised edges less exactly than a plane places surface edges.
        val raised = r.lineRaised[i]
        val minCos = if (raised) RAISED_MATCH_COS else MATCH_COS
        var best = -1
        var bestOffset = MATCH_OFFSET
        for (t in 0 until maxTracks) {
            if (!eActive[t] || eHistory[t] and 1 != 0) continue // one line per track per analysis
            val q = t * 3
            val tdx = eB[q] - eA[q]
            val tdy = eB[q + 1] - eA[q + 1]
            val tdz = eB[q + 2] - eA[q + 2]
            val tLen = sqrt(tdx * tdx + tdy * tdy + tdz * tdz)
            if (tLen < 1e-6f) continue
            val cosAngle = abs(ndx * tdx + ndy * tdy + ndz * tdz) / (nLen * tLen)
            if (cosAngle < minCos) continue
            // Offset of the new midpoint from the track's infinite line.
            val wx = mx - eA[q]
            val wy = my - eA[q + 1]
            val wz = mz - eA[q + 2]
            val proj = (wx * tdx + wy * tdy + wz * tdz) / tLen
            // Another edge further along the same line is not this one.
            if (proj < -nLen / 2f - MAX_JOIN_GAP || proj > tLen + nLen / 2f + MAX_JOIN_GAP) continue
            // The image places an edge exactly sideways; only its distance from the camera is
            // uncertain. So raised edges may differ in depth but not sideways, which keeps a lid,
            // its bezel and a menu bar 5 mm apart as three edges.
            val ox = wx - tdx * proj / tLen
            val oy = wy - tdy * proj / tLen
            val oz = wz - tdz * proj / tLen
            val offset = sidewaysOffset(r, mx, my, mz, ox, oy, oz, raised)
            if (offset <= bestOffset) {
                bestOffset = offset
                best = t
            }
        }
        matchDistance = bestOffset
        return best
    }

    /**
     * Only the sideways position and the direction are smoothed; along its own direction the track
     * grows to cover everything seen, so the lock can slide with the aim. A short sighting barely
     * turns a long track.
     */
    private fun mergeEdge(t: Int, r: PerceptionResult, i: Int, nowMs: Long) {
        val o = i * 3
        val q = t * 3
        var ux = eB[q] - eA[q]
        var uy = eB[q + 1] - eA[q + 1]
        var uz = eB[q + 2] - eA[q + 2]
        val tLen = sqrt(ux * ux + uy * uy + uz * uz)
        ux /= tLen; uy /= tLen; uz /= tLen
        var vx = r.lineB[o] - r.lineA[o]
        var vy = r.lineB[o + 1] - r.lineA[o + 1]
        var vz = r.lineB[o + 2] - r.lineA[o + 2]
        val nLen = sqrt(vx * vx + vy * vy + vz * vz)
        val flip = if (vx * ux + vy * uy + vz * uz >= 0f) 1f / nLen else -1f / nLen
        vx *= flip; vy *= flip; vz *= flip

        val mx = (r.lineA[o] + r.lineB[o]) / 2f - eA[q]
        val my = (r.lineA[o + 1] + r.lineB[o + 1]) / 2f - eA[q + 1]
        val mz = (r.lineA[o + 2] + r.lineB[o + 2]) / 2f - eA[q + 2]
        val along = mx * ux + my * uy + mz * uz
        var lo = min(0f, along - nLen / 2f)
        var hi = max(tLen, along + nLen / 2f)
        if (hi - lo > MAX_TRACK_METERS) {
            if (along - lo > hi - along) lo = hi - MAX_TRACK_METERS else hi = lo + MAX_TRACK_METERS
        }

        eSeen[t]++
        val gain = max(1f / eSeen[t], MIN_GAIN)
        val turn = gain * min(1f, nLen / tLen)
        val px = eA[q] + ux * along + (mx - ux * along) * gain
        val py = eA[q + 1] + uy * along + (my - uy * along) * gain
        val pz = eA[q + 2] + uz * along + (mz - uz * along) * gain
        var dx = ux + (vx - ux) * turn
        var dy = uy + (vy - uy) * turn
        var dz = uz + (vz - uz) * turn
        val dLen = sqrt(dx * dx + dy * dy + dz * dz)
        dx /= dLen; dy /= dLen; dz /= dLen
        eA[q] = px + dx * (lo - along); eA[q + 1] = py + dy * (lo - along); eA[q + 2] = pz + dz * (lo - along)
        eB[q] = px + dx * (hi - along); eB[q + 1] = py + dy * (hi - along); eB[q + 2] = pz + dz * (hi - along)
        eRaised[t] = r.lineRaised[i]
        eHistory[t] = eHistory[t] or 1
        eLastSeen[t] = nowMs
    }

    private fun spawnEdge(r: PerceptionResult, i: Int, nowMs: Long) {
        val t = freeSlot(eActive, eLastSeen)
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) {
            eA[q + k] = r.lineA[o + k]
            eB[q + k] = r.lineB[o + k]
        }
        eActive[t] = true
        eConfirmed[t] = false // a reused slot must not inherit the evicted track's confirmation
        eHistory[t] = 1
        eSeen[t] = 1
        eRaised[t] = r.lineRaised[i]
        eLastSeen[t] = nowMs
        eId[t] = nextId++
    }

    private fun matchCorner(r: PerceptionResult, i: Int): Int {
        val o = i * 3
        var best = -1
        var bestDist = MATCH_OFFSET
        for (t in 0 until maxTracks) {
            if (!cActive[t] || cHistory[t] and 1 != 0) continue
            val q = t * 3
            val dx = r.corner[o] - cP[q]
            val dy = r.corner[o + 1] - cP[q + 1]
            val dz = r.corner[o + 2] - cP[q + 2]
            val d = sidewaysOffset(r, r.corner[o], r.corner[o + 1], r.corner[o + 2], dx, dy, dz, r.cornerRaised[i])
            if (d <= bestDist) {
                bestDist = d
                best = t
            }
        }
        matchDistance = bestDist
        return best
    }

    private fun mergeCorner(t: Int, r: PerceptionResult, i: Int, nowMs: Long) {
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) cP[q + k] = (cP[q + k] + r.corner[o + k]) * 0.5f
        cHistory[t] = cHistory[t] or 1
        cRaised[t] = r.cornerRaised[i]
        cLastSeen[t] = nowMs
    }

    private fun spawnCorner(r: PerceptionResult, i: Int, nowMs: Long) {
        val t = freeSlot(cActive, cLastSeen)
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) cP[q + k] = r.corner[o + k]
        cActive[t] = true
        cConfirmed[t] = false
        cHistory[t] = 1
        cRaised[t] = r.cornerRaised[i]
        cLastSeen[t] = nowMs
        cId[t] = nextId++
    }

    /** First inactive slot, else the least recently seen one. */
    private fun freeSlot(active: BooleanArray, lastSeen: LongArray): Int {
        var oldest = 0
        for (t in 0 until maxTracks) {
            if (!active[t]) return t
            if (lastSeen[t] < lastSeen[oldest]) oldest = t
        }
        return oldest
    }

    private companion object {
        const val WINDOW_MASK = 0xF // last 4 analyses
        const val CONFIRM_HITS = 3
        const val KEEP_MS = 500L
        const val MATCH_OFFSET = 0.01f
        const val MATCH_COS = 0.9962f // cos 5°
        const val RAISED_DEPTH_OFFSET = 0.04f
        const val RAISED_MATCH_COS = 0.9659f // cos 15°
        const val MAX_JOIN_GAP = 0.02f
        const val MAX_TRACK_METERS = 2f
        const val MIN_GAIN = 0.2f
    }
}
