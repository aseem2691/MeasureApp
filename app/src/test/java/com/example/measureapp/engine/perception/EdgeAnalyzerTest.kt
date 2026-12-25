package com.example.measureapp.engine.perception

import com.example.measureapp.engine.overlay.Mat4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Synthetic camera: identity view looking down -Z, 60° vertical FOV, 1000×2000 view whose pixels
 * equal CPU-image pixels. The 160 px window covers view (420..580, 920..1080), centred on the aim.
 * Depth is 1/8 resolution; a vertical edge at window x 79.5 sits at depth x ≈ 62.44.
 */
class EdgeAnalyzerTest {

    private val analyzer = EdgeAnalyzer()
    private val out = PerceptionResult()

    private fun snapshot(gray: (Int, Int) -> Int, depth: ((Int, Int) -> Int)?, plane: Boolean = true): PerceptionSnapshot {
        val s = PerceptionSnapshot()
        s.windowWidth = 160
        s.windowHeight = 160
        for (y in 0 until 160) for (x in 0 until 160) s.gray[y * 160 + x] = gray(x, y).coerceIn(0, 255).toByte()
        s.windowOriginX = 420f
        s.windowOriginY = 920f
        s.imageToView[0] = 1f; s.imageToView[1] = 0f; s.imageToView[2] = 0f
        s.imageToView[3] = 0f; s.imageToView[4] = 1f; s.imageToView[5] = 0f
        if (depth != null) {
            s.hasDepth = true
            s.depthPerImagePixel = 0.125f
            s.depthOriginX = 62 - 32
            s.depthOriginY = 125 - 32
            s.depthWidth = 64
            s.depthHeight = 64
            for (y in 0 until 64) for (x in 0 until 64) s.depthMm[y * 64 + x] = depth(s.depthOriginX + x, s.depthOriginY + y).toShort()
        }
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        val vp = FloatArray(16).also { Mat4.multiply(it, proj, view) }
        Mat4.invert(s.invViewProjection, vp)
        s.viewWidth = 1000f
        s.viewHeight = 2000f
        s.cameraForward[2] = -1f
        if (plane) {
            s.hasPlane = true
            s.planePoint[2] = -1f
            s.planeNormal[2] = 1f
        }
        return s
    }

    private val verticalEdge: (Int, Int) -> Int = { x, _ -> if (x < 80) 60 else 180 }

    @Test fun surfaceEdgeIsRayCastOntoThePlane() {
        analyzer.analyze(snapshot(verticalEdge, { _, _ -> 1000 }), out)
        assertEquals(1, out.lineCount)
        assertFalse(out.lineRaised[0])
        assertEquals(-1f, out.lineA[2], 1e-4f)
        assertTrue(abs(out.lineA[0]) < 1e-3f)
        assertTrue(abs(out.lineA[1] - out.lineB[1]) > 0.01f) // vertical in the world
    }

    @Test fun noPlaneAndNoDepthMeansNoLine() {
        analyzer.analyze(snapshot(verticalEdge, null, plane = false), out)
        assertEquals(0, out.lineCount)
    }

    @Test fun occludingEdgeIsLiftedAtForegroundDepth() {
        analyzer.analyze(snapshot(verticalEdge, { dx, _ -> if (dx < 62.44f) 500 else 900 }), out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.5f, out.lineA[2], 1e-3f)
        assertEquals(-0.5f, out.lineB[2], 1e-3f)
    }

    @Test fun bleedRampWalksInwardToFlatForeground() {
        val ramp: (Int, Int) -> Int = { dx, _ ->
            when {
                dx < 59 -> 500
                dx <= 65 -> 500 + (dx - 59) * 60
                else -> 900
            }
        }
        analyzer.analyze(snapshot(verticalEdge, ramp), out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.5f, out.lineA[2], 0.01f)
    }

    @Test fun neverFlatDropsTheLine() {
        analyzer.analyze(snapshot(verticalEdge, { dx, _ -> if (dx < 62.44f) 400 + dx * 20 else 2500 }), out)
        assertEquals(0, out.lineCount)
    }

    @Test fun cornerOfTwoSurfaceEdges() {
        analyzer.analyze(snapshot({ x, y -> if (x >= 80 && y >= 80) 190 else 50 }, null), out)
        assertEquals(2, out.lineCount)
        assertEquals(1, out.cornerCount)
        assertEquals(-1f, out.corner[2], 1e-4f)
        assertTrue(abs(out.corner[0]) < 2e-3f)
        assertTrue(abs(out.corner[1]) < 2e-3f)
    }

    /** Depth of a plane through (0, 0, -0.5) tilted [deg] away along world y, seen at depth row [dy]. */
    private fun tilted(dy: Int, deg: Int): Int {
        val f = 1000f / kotlin.math.tan(Math.toRadians(30.0)).toFloat()
        val slope = kotlin.math.tan(Math.toRadians(deg.toDouble())).toFloat()
        return (500f / (1f - slope * (1000f - dy * 8f) / f)).toInt()
    }

    @Test fun slantedRaisedEdgeKeepsItsSlant() {
        for (deg in intArrayOf(0, 15, 30, 45, 60)) {
            analyzer.analyze(snapshot(verticalEdge, { dx, dy -> if (dx < 62.44f) tilted(dy, deg) else 1500 }, plane = false), out)
            assertEquals("$deg deg", 1, out.lineCount)
            assertTrue(out.lineRaised[0])
            val dy = abs(out.lineB[1] - out.lineA[1])
            val dz = abs(out.lineB[2] - out.lineA[2])
            assertEquals(deg.toFloat(), Math.toDegrees(kotlin.math.atan2(dz, dy).toDouble()).toFloat(), 3f)
        }
    }

    /** Device baseline 2026-12-25: a laptop screen top smeared into the floor 2.5 m away. */
    @Test fun wideSmearStillFindsTheForeground() {
        analyzer.analyze(snapshot(verticalEdge, { dx, _ ->
            when {
                dx < 54 -> 300
                dx <= 70 -> 300 + (dx - 54) * 137
                else -> 2500
            }
        }), out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.3f, out.lineA[2], 0.01f)
        assertEquals(-0.3f, out.lineB[2], 0.01f)
    }

    /** Same baseline: the smear lay entirely on the screen's side, 10 depth px deep. */
    @Test fun smearFarIntoTheForegroundIsCrossed() {
        analyzer.analyze(snapshot(verticalEdge, { dx, _ ->
            when {
                dx < 52 -> 350
                dx <= 62 -> 350 + (dx - 52) * 250
                else -> 3100
            }
        }), out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.35f, out.lineA[2], 0.01f)
    }

    /** Device round 2026-12-25: near a screen corner the background bled in and tilted the edge 10 cm away. */
    @Test fun smearTowardsACornerDoesNotTiltTheEdge() {
        analyzer.analyze(snapshot(verticalEdge, { dx, dy ->
            if (dx < 62.44f) 375 + maxOf(0, dy - 125) * 12 else 2800
        }, plane = false), out)
        assertEquals(1, out.lineCount)
        assertEquals(-0.375f, out.lineA[2], 0.02f)
        assertEquals(-0.375f, out.lineB[2], 0.02f)
    }

    /** Real profile, device round 2026-12-25: a screen 0.38 m away, smeared across the whole patch. */
    private val endlessSmear: (Int, Int) -> Int = { dx, _ ->
        val inward = 62 - dx
        if (inward < 0) 2500 else maxOf(380, 1000 - inward * 20)
    }

    @Test fun depthStillFallingIsNotTrusted() {
        analyzer.analyze(snapshot(verticalEdge, endlessSmear, plane = false), out)
        assertEquals(0, out.lineCount) // it used to lock at about 0.7 m
    }

    @Test fun smearedEdgeUsesTheUprightPlaneOfAStartedLine() {
        val s = snapshot(verticalEdge, endlessSmear, plane = false)
        s.hasUpright = true
        s.uprightPoint[1] = -0.2f; s.uprightPoint[2] = -0.38f
        s.uprightNormal[2] = 1f
        analyzer.analyze(s, out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.38f, out.lineA[2], 1e-3f)
    }

    private fun PerceptionSnapshot.startAt(x: Float, y: Float, z: Float) = apply {
        hasUpright = true
        uprightPoint[0] = x; uprightPoint[1] = y; uprightPoint[2] = z
        uprightNormal[2] = 1f
    }

    /** Settled, but at a smeared distance: 0.7 m for a screen 0.38 m away. */
    private val wrongButFlat: (Int, Int) -> Int = { dx, _ -> if (dx < 62.44f) 700 else 2500 }

    @Test fun startedLineCorrectsAFlatButTooFarReading() {
        analyzer.analyze(snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0f, -0.2f, -0.38f), out)
        assertEquals(-0.38f, out.lineA[2], 1e-3f)
    }

    @Test fun readingInFrontOfTheUprightPlaneIsKept() {
        analyzer.analyze(snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0f, -0.2f, -0.9f), out)
        assertEquals(-0.7f, out.lineA[2], 0.01f)
    }

    /** From the near edge of a table to its far edge against the floor: not upright. */
    private fun PerceptionSnapshot.table(y: Float) = apply {
        planePoints[1] = y; planeNormals[1] = 1f
        planeCount = 1
    }

    @Test fun farEdgeOfATableIsNotPulledUpright() {
        val s = snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0.3f, -0.05f, -0.38f).table(-0.05f)
        analyzer.analyze(s, out)
        assertEquals(-0.7f, out.lineA[2], 0.01f)
    }

    /** Along a screen's top edge the line runs sideways, but its start already floats above the desk. */
    @Test fun sidewaysFromAFloatingStartIsUpright() {
        val s = snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0.3f, 0f, -0.38f).table(-0.2f)
        analyzer.analyze(s, out)
        assertEquals(-0.38f, out.lineA[2], 1e-3f)
    }

    /** The smeared 0.7 m reading happens to lie on a tracked plane; the line still goes straight up. */
    @Test fun aChancePlaneUnderTheSmearDoesNotWin() {
        val s = snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0f, -0.2f, -0.38f).track(-0.7f)
        analyzer.analyze(s, out)
        assertEquals(-0.38f, out.lineA[2], 1e-3f)
    }

    /** Raw depth as recorded at a screen edge: sharp, with holes and stray readings. */
    private fun PerceptionSnapshot.raw(near: Int, noise: Boolean = true) = apply {
        hasRawDepth = true
        for (y in 0 until 64) for (x in 0 until 64) {
            val k = (x * 7 + y * 13) % 10
            rawDepthMm[y * 64 + x] = when {
                x + depthOriginX >= 62.44f -> 2500
                noise && k < 2 -> 0
                noise && k < 4 -> near * 2
                else -> near + (k - 6) * 3
            }.toShort()
        }
    }

    @Test fun rawDepthPlacesASmearedEdgeWithoutAStartedLine() {
        analyzer.analyze(snapshot(verticalEdge, wrongButFlat, plane = false).raw(330), out)
        assertEquals(1, out.lineCount)
        assertEquals(-0.33f, out.lineA[2], 0.01f)
    }

    /** The smoothed map can read slightly near, too; raw depth must not be thrown away for that. */
    @Test fun rawDepthSlightlyBeyondTheSmoothedReadingCounts() {
        val slightlyNear: (Int, Int) -> Int = { dx, _ -> if (dx < 62.44f) 290 else 2500 }
        analyzer.analyze(snapshot(verticalEdge, slightlyNear, plane = false).startAt(0f, -0.2f, -0.24f).raw(320), out)
        assertEquals(-0.32f, out.lineA[2], 0.01f)
    }

    @Test fun rawDepthBeatsTheUprightPlane() {
        analyzer.analyze(snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0f, -0.2f, -0.29f).raw(330), out)
        assertEquals(-0.33f, out.lineA[2], 0.01f)
    }

    @Test fun scatteredRawDepthFallsBackToTheUprightPlane() {
        val s = snapshot(verticalEdge, wrongButFlat, plane = false).startAt(0f, -0.2f, -0.38f)
        s.hasRawDepth = true
        for (i in s.rawDepthMm.indices) s.rawDepthMm[i] = (300 + (i * 97) % 2200).toShort()
        analyzer.analyze(s, out)
        assertEquals(-0.38f, out.lineA[2], 1e-3f)
    }

    /** A laptop's rounded corner: the edges stop 30 px (about 1 cm) short of where they would meet. */
    @Test fun roundedCornerIsFoundWhereItsEdgesWouldMeet() {
        val s = snapshot({ x, y -> if (x >= 80 && y >= 80 && (x >= 110 || y >= 110)) 190 else 50 }, null)
        s.planePoint[2] = -0.5f
        analyzer.analyze(s, out)
        assertEquals(1, out.cornerCount)
        assertTrue(abs(out.corner[0]) < 2e-3f)
        assertTrue(abs(out.corner[1]) < 2e-3f)
    }

    @Test fun edgesFarFromMeetingMakeNoCorner() {
        val s = snapshot({ x, y -> if (x >= 80 && y >= 80 && (x >= 110 || y >= 110)) 190 else 50 }, null)
        s.planePoint[2] = -2f // the same 30 px are now 3.5 cm
        analyzer.analyze(s, out)
        assertEquals(0, out.cornerCount)
    }

    @Test fun uprightPlaneBehindTheReadingIsNotUsed() {
        val s = snapshot(verticalEdge, endlessSmear, plane = false)
        s.hasUpright = true
        s.uprightPoint[2] = -1.5f
        s.uprightNormal[2] = 1f
        analyzer.analyze(s, out)
        assertEquals(0, out.lineCount)
    }

    @Test fun roughBackgroundStillLiftsTheNearSide() {
        analyzer.analyze(snapshot(verticalEdge, { dx, dy -> if (dx < 62.44f) 300 else 2000 + ((dx * 7 + dy * 13) % 5) * 150 }), out)
        assertEquals(1, out.lineCount)
        assertEquals(-0.3f, out.lineA[2], 0.01f)
    }

    private fun PerceptionSnapshot.track(z: Float) = apply {
        planePoints[planeCount * 3 + 2] = z
        planeNormals[planeCount * 3 + 2] = 1f
        planeCount++
    }

    @Test fun raisedEdgeUsesTheTrackedPlane() {
        val s = snapshot(verticalEdge, { dx, _ -> if (dx < 62.44f) 512 else 1500 }, plane = false).track(-0.5f)
        analyzer.analyze(s, out)
        assertEquals(-0.5f, out.lineA[2], 1e-4f) // the plane, not the 12 mm deeper depth reading
    }

    @Test fun lidJustAboveTheDeskIsNotPulledOntoIt() {
        val s = snapshot(verticalEdge, { dx, _ -> if (dx < 62.44f) 465 else 500 }, plane = false).track(-0.5f)
        analyzer.analyze(s, out)
        assertEquals(1, out.lineCount)
        assertTrue(out.lineRaised[0])
        assertEquals(-0.465f, out.lineA[2], 2e-3f)
    }

    @Test fun longSurfaceEdgeLiftsFromDepthWithoutAPlane() {
        analyzer.analyze(snapshot(verticalEdge, { _, _ -> 700 }, plane = false), out)
        assertEquals(1, out.lineCount)
        assertFalse(out.lineRaised[0])
        assertEquals(-0.7f, out.lineA[2], 2e-3f)
    }

    /** Text rows and keys: without a plane they would lock one after another. */
    @Test fun shortSurfaceEdgeWithoutAPlaneIsIgnored() {
        analyzer.analyze(snapshot({ x, y -> if (y in 50..110 && x >= 80) 180 else 60 }, { _, _ -> 700 }, plane = false), out)
        assertEquals(0, out.lineCount)
        assertTrue(out.droppedCount > 0)
    }

    @Test fun lineCoversTheWholeRun() {
        analyzer.analyze(snapshot(verticalEdge, null), out)
        assertTrue(abs(out.lineA[1] - out.lineB[1]) * 1732f > 140f) // window px at 1 m; was a fixed 60
    }

    @Test fun steadyStateIsAllocationFree() {
        val s = snapshot({ x, y -> if (x >= 80 && y >= 80) 190 else 50 }, { dx, _ -> if (dx < 62.44f) 500 else 900 })
        repeat(3) { analyzer.analyze(s, out) }
        val bytes = allocatedBytes { repeat(30) { analyzer.analyze(s, out) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }
}
