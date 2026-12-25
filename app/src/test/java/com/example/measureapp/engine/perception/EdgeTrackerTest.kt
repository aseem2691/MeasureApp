package com.example.measureapp.engine.perception

import com.example.measureapp.engine.snap.SnapTargets
import com.example.measureapp.engine.snap.TargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeTrackerTest {

    private val empty = PerceptionResult()

    private fun result(vararg lines: FloatArray, corners: List<FloatArray> = emptyList()): PerceptionResult {
        val r = PerceptionResult()
        for ((i, l) in lines.withIndex()) {
            for (k in 0 until 3) { r.lineA[i * 3 + k] = l[k]; r.lineB[i * 3 + k] = l[3 + k] }
        }
        r.lineCount = lines.size
        for ((i, c) in corners.withIndex()) for (k in 0 until 3) r.corner[i * 3 + k] = c[k]
        r.cornerCount = corners.size
        return r
    }

    private val edge = floatArrayOf(-0.1f, 0f, -1f, 0.1f, 0f, -1f)

    @Test fun singleSightingIsNotConfirmed() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        assertEquals(0, t.confirmedEdgeCount())
    }

    @Test fun threeOfFourConfirms() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        t.update(result(edge), 66)
        t.update(empty, 132)
        assertEquals(0, t.confirmedEdgeCount())
        t.update(result(edge), 198)
        assertEquals(1, t.confirmedEdgeCount())
    }

    @Test fun jitterMergesIntoOneTrack() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        t.update(result(floatArrayOf(-0.1f, 0.004f, -1f, 0.1f, 0.0f, -1f)), 66)
        t.update(result(floatArrayOf(-0.1f, -0.003f, -1.002f, 0.1f, 0.002f, -1f)), 132)
        assertEquals(1, t.trackCount())
        assertEquals(1, t.confirmedEdgeCount())
    }

    @Test fun distantLineStartsItsOwnTrack() {
        val t = EdgeTracker()
        t.update(result(edge, floatArrayOf(-0.1f, 0.1f, -1f, 0.1f, 0.1f, -1f)), 0)
        assertEquals(2, t.trackCount())
    }

    @Test fun reversedDirectionStillMatches() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        t.update(result(floatArrayOf(0.1f, 0f, -1f, -0.1f, 0f, -1f)), 66)
        assertEquals(1, t.trackCount())
    }

    /** Device round 2026-10-07: confirmation without hysteresis flickered locks (median 0.13 s). */
    @Test fun confirmedEdgeRidesOutMissedAnalyses() {
        val t = EdgeTracker()
        repeat(3) { t.update(result(edge), it * 35L) }
        assertEquals(1, t.confirmedEdgeCount())
        t.update(empty, 105)
        t.update(empty, 140) // 2 of the last 4: no longer enough to confirm, but it stays confirmed
        assertEquals(1, t.confirmedEdgeCount())
        t.update(result(edge), 175)
        assertEquals(1, t.confirmedEdgeCount())
    }

    @Test fun confirmedCornerRidesOutMissedAnalyses() {
        val t = EdgeTracker()
        val c = floatArrayOf(0f, 0f, -1f)
        repeat(3) { t.update(result(corners = listOf(c)), it * 35L) }
        t.update(empty, 105)
        t.update(empty, 140)
        val out = SnapTargets()
        t.addTargets(out)
        assertEquals(1, (0 until out.count).count { out.kindAt(it) == TargetKind.CORNER })
    }

    @Test fun hysteresisEndsWhenTheTrackIsGone() {
        val t = EdgeTracker()
        repeat(3) { t.update(result(edge), it * 66L) } // last seen at 132 ms
        for (ms in 198L..594L step 66) t.update(empty, ms)
        assertEquals(1, t.confirmedEdgeCount())
        t.update(empty, 660)
        assertEquals(0, t.confirmedEdgeCount())
        t.update(result(edge), 726)
        assertEquals(0, t.confirmedEdgeCount()) // has to be confirmed again
    }

    @Test fun unconfirmedTracksStillGoAfterFourMisses() {
        val t = EdgeTracker()
        t.update(result(edge), 0)
        repeat(4) { t.update(empty, 66L + it * 66L) }
        assertEquals(0, t.trackCount())
    }

    @Test fun evictingAConfirmedTrackDoesNotConfirmItsReplacement() {
        val t = EdgeTracker(maxTracks = 1)
        repeat(3) { t.update(result(edge), it * 35L) }
        t.update(result(floatArrayOf(-0.1f, 0.2f, -1f, 0.1f, 0.2f, -1f)), 105)
        assertEquals(0, t.confirmedEdgeCount())
    }

    @Test fun tracksExpire() {
        val t = EdgeTracker()
        repeat(3) { t.update(result(edge), it * 66L) }
        assertEquals(1, t.confirmedEdgeCount())
        t.update(empty, 800)
        assertEquals(0, t.trackCount())
    }

    @Test fun cornersConfirmAndBecomeTargets() {
        val t = EdgeTracker()
        val c = listOf(floatArrayOf(0f, 0f, -1f))
        repeat(3) { t.update(result(edge, corners = c), it * 66L) }
        assertEquals(1, t.confirmedCornerCount())
        val targets = SnapTargets()
        t.addTargets(targets)
        val kinds = (0 until targets.count).map { targets.kindAt(it) }
        assertTrue(TargetKind.EDGE in kinds)
        assertTrue(TargetKind.CORNER in kinds)
    }

    @Test fun clearDropsEverything() {
        val t = EdgeTracker()
        repeat(3) { t.update(result(edge), it * 66L) }
        t.clear()
        assertEquals(0, t.trackCount())
    }

    private fun edges(t: EdgeTracker) = SnapTargets().also(t::addTargets)
    private fun span(x: Float, y: Float = 0f, z: Float = -0.4f, half: Float = 0.03f) = floatArrayOf(x - half, y, z, x + half, y, z)

    /** Tracks used to average their endpoints and trail the aim, which dropped the lock. */
    @Test fun slidingExtendsTheTrack() {
        val t = EdgeTracker()
        for (i in 0..20) t.update(result(span(i * 0.0133f)), i * 66L) // 20 cm/s
        val out = edges(t)
        assertEquals(1, t.trackCount())
        assertEquals(-0.03f, out.coord(0, 0), 1e-4f)
        assertEquals(20 * 0.0133f + 0.03f, out.coord(0, 3), 1e-4f)
        assertEquals(0f, out.coord(0, 4), 1e-4f)
    }

    @Test fun noisyShortRunBarelyTurnsALongTrack() {
        val t = EdgeTracker()
        repeat(6) { t.update(result(span(0f, half = 0.2f)), it * 66L) }
        t.update(result(floatArrayOf(0.15f, -0.0008f, -0.4f, 0.17f, 0.0008f, -0.4f)), 400) // 4.6° off, 2 cm long
        val out = edges(t)
        assertEquals(1, out.count)
        assertEquals(0f, out.coord(0, 1), 1e-3f)
        assertEquals(0f, out.coord(0, 4), 1e-3f)
    }

    @Test fun separateCollinearEdgesStayApart() {
        val t = EdgeTracker()
        t.update(result(span(0f), span(0.2f)), 0)
        assertEquals(2, t.trackCount())
    }

    @Test fun raisedEdgeToleratesDepthJitter() {
        fun seen(z: Float, raised: Boolean) = result(span(0f, z = z)).also { it.lineRaised[0] = raised }
        val t = EdgeTracker()
        for ((i, z) in floatArrayOf(-0.4f, -0.415f, -0.39f).withIndex()) t.update(seen(z, true), i * 66L)
        assertEquals(1, t.confirmedEdgeCount())
        assertTrue(edges(t).raisedAt(0))
        val flat = EdgeTracker()
        for ((i, z) in floatArrayOf(-0.4f, -0.415f, -0.39f).withIndex()) flat.update(seen(z, false), i * 66L)
        assertEquals(0, flat.confirmedEdgeCount())
    }

    /** A laptop lid, its bezel and the menu bar: parallel raised edges 5 mm apart. */
    @Test fun closeParallelRaisedEdgesStaySeparate() {
        val t = EdgeTracker()
        repeat(4) { i ->
            val r = result(span(0f), span(0f, y = 0.005f), span(0f, y = 0.010f))
            for (k in 0 until 3) r.lineRaised[k] = true
            t.update(r, i * 66L)
        }
        val out = edges(t)
        assertEquals(3, t.trackCount())
        assertEquals(listOf(0f, 0.005f, 0.010f), (0 until 3).map { out.coord(it, 1) }.sorted())
    }

    /** Two corners 8 mm apart, reported in changing order, each keep their own place. */
    @Test fun neighbouringCornersDoNotSwap() {
        val t = EdgeTracker()
        val lid = floatArrayOf(0f, 0f, -0.3f)
        val display = floatArrayOf(0.008f, 0f, -0.3f)
        for (i in 0 until 6) t.update(result(corners = if (i % 2 == 0) listOf(lid, display) else listOf(display, lid)), i * 66L)
        val out = edges(t)
        assertEquals(2, out.count)
        assertEquals(listOf(0f, 0.008f), (0 until 2).map { out.coord(it, 0) }.sorted())
    }

    @Test fun updateIsAllocationFree() {
        val t = EdgeTracker()
        val r = result(edge, corners = listOf(floatArrayOf(0f, 0f, -1f)))
        val targets = SnapTargets()
        repeat(3) { t.update(r, it * 66L) }
        val bytes = allocatedBytes {
            repeat(100) { i ->
                t.update(r, 200L + i * 66L)
                targets.clear()
                t.addTargets(targets)
            }
        }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }
}
