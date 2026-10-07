package com.example.measureapp.engine.perception

import com.example.measureapp.engine.snap.SnapTargets
import kotlin.math.abs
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

    private val cActive = BooleanArray(maxTracks)
    private val cP = FloatArray(maxTracks * 3)
    private val cHistory = IntArray(maxTracks)
    private val cLastSeen = LongArray(maxTracks)
    private val cConfirmed = BooleanArray(maxTracks)
    private val cId = LongArray(maxTracks)

    private var nextId = 1L

    fun update(r: PerceptionResult, nowMs: Long) {
        for (t in 0 until maxTracks) {
            if (eActive[t]) eHistory[t] = (eHistory[t] shl 1) and WINDOW_MASK
            if (cActive[t]) cHistory[t] = (cHistory[t] shl 1) and WINDOW_MASK
        }
        for (i in 0 until r.lineCount) {
            val t = matchEdge(r, i)
            if (t >= 0) mergeEdge(t, r, i, nowMs) else spawnEdge(r, i, nowMs)
        }
        for (i in 0 until r.cornerCount) {
            val t = matchCorner(r, i)
            if (t >= 0) mergeCorner(t, r, i, nowMs) else spawnCorner(r, i, nowMs)
        }
        for (t in 0 until maxTracks) {
            if (eActive[t] && (nowMs - eLastSeen[t] > KEEP_MS || eHistory[t] == 0)) eActive[t] = false
            if (cActive[t] && (nowMs - cLastSeen[t] > KEEP_MS || cHistory[t] == 0)) cActive[t] = false
            eConfirmed[t] = eActive[t] && (eConfirmed[t] || reachesConfirmation(eHistory[t]))
            cConfirmed[t] = cActive[t] && (cConfirmed[t] || reachesConfirmation(cHistory[t]))
        }
    }

    fun addTargets(out: SnapTargets) {
        for (t in 0 until maxTracks) {
            if (eActive[t] && eConfirmed[t]) {
                val o = t * 3
                out.addEdge(eId[t], eA[o], eA[o + 1], eA[o + 2], eB[o], eB[o + 1], eB[o + 2])
            }
            if (cActive[t] && cConfirmed[t]) {
                val o = t * 3
                out.addCorner(cId[t], cP[o], cP[o + 1], cP[o + 2])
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
        var best = -1
        var bestOffset = MATCH_OFFSET
        for (t in 0 until maxTracks) {
            if (!eActive[t]) continue
            val q = t * 3
            val tdx = eB[q] - eA[q]
            val tdy = eB[q + 1] - eA[q + 1]
            val tdz = eB[q + 2] - eA[q + 2]
            val tLen = sqrt(tdx * tdx + tdy * tdy + tdz * tdz)
            if (tLen < 1e-6f) continue
            val cosAngle = abs(ndx * tdx + ndy * tdy + ndz * tdz) / (nLen * tLen)
            if (cosAngle < MATCH_COS) continue
            // Offset of the new midpoint from the track's infinite line.
            val wx = mx - eA[q]
            val wy = my - eA[q + 1]
            val wz = mz - eA[q + 2]
            val proj = (wx * tdx + wy * tdy + wz * tdz) / tLen
            val offSq = wx * wx + wy * wy + wz * wz - proj * proj
            val offset = sqrt(if (offSq > 0f) offSq else 0f)
            if (offset <= bestOffset) {
                bestOffset = offset
                best = t
            }
        }
        return best
    }

    private fun mergeEdge(t: Int, r: PerceptionResult, i: Int, nowMs: Long) {
        val o = i * 3
        val q = t * 3
        val sameDir = (r.lineB[o] - r.lineA[o]) * (eB[q] - eA[q]) +
            (r.lineB[o + 1] - r.lineA[o + 1]) * (eB[q + 1] - eA[q + 1]) +
            (r.lineB[o + 2] - r.lineA[o + 2]) * (eB[q + 2] - eA[q + 2]) >= 0f
        for (k in 0 until 3) {
            val na = if (sameDir) r.lineA[o + k] else r.lineB[o + k]
            val nb = if (sameDir) r.lineB[o + k] else r.lineA[o + k]
            eA[q + k] = (eA[q + k] + na) * 0.5f
            eB[q + k] = (eB[q + k] + nb) * 0.5f
        }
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
        eLastSeen[t] = nowMs
        eId[t] = nextId++
    }

    private fun matchCorner(r: PerceptionResult, i: Int): Int {
        val o = i * 3
        var best = -1
        var bestDist = MATCH_OFFSET
        for (t in 0 until maxTracks) {
            if (!cActive[t]) continue
            val q = t * 3
            val dx = r.corner[o] - cP[q]
            val dy = r.corner[o + 1] - cP[q + 1]
            val dz = r.corner[o + 2] - cP[q + 2]
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d <= bestDist) {
                bestDist = d
                best = t
            }
        }
        return best
    }

    private fun mergeCorner(t: Int, r: PerceptionResult, i: Int, nowMs: Long) {
        val o = i * 3
        val q = t * 3
        for (k in 0 until 3) cP[q + k] = (cP[q + k] + r.corner[o + k]) * 0.5f
        cHistory[t] = cHistory[t] or 1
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
    }
}
