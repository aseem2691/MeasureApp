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
            s.depthOriginX = (420 * 0.125f).toInt() - 6
            s.depthOriginY = (920 * 0.125f).toInt() - 6
            s.depthWidth = 32
            s.depthHeight = 32
            for (y in 0 until 32) for (x in 0 until 32) s.depthMm[y * 32 + x] = depth(s.depthOriginX + x, s.depthOriginY + y).toShort()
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

    @Test fun steadyStateIsAllocationFree() {
        val s = snapshot({ x, y -> if (x >= 80 && y >= 80) 190 else 50 }, { dx, _ -> if (dx < 62.44f) 500 else 900 })
        repeat(3) { analyzer.analyze(s, out) }
        val bytes = allocatedBytes { repeat(30) { analyzer.analyze(s, out) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }
}
