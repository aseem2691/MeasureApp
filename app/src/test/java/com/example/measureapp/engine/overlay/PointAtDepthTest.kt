package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.perception.DepthAim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PointAtDepthTest {
    private val projector = ScreenProjector()
    private val out = FloatArray(3)
    private val px = FloatArray(2)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun screenCentreAtHalfAMetre() {
        assertTrue(projector.pointAtDepth(500f, 1000f, 0.5f, out))
        assertEquals(0f, out[0], 1e-4f); assertEquals(0f, out[1], 1e-4f); assertEquals(-0.5f, out[2], 1e-4f)
    }

    /** Depth images store distance along the viewing axis, not along the ray. */
    @Test fun offCentrePixelKeepsAxisDepthAndProjectsBack() {
        assertTrue(projector.pointAtDepth(200f, 1500f, 0.8f, out))
        assertEquals(0.8f, projector.depthOf(out[0], out[1], out[2]), 1e-4f)
        assertTrue(projector.project(out[0], out[1], out[2], px))
        assertEquals(200f, px[0], 0.05f); assertEquals(1500f, px[1], 0.05f)
    }

    @Test fun implausibleDepthsAreRejected() {
        assertFalse(projector.pointAtDepth(500f, 1000f, 0.05f, out))
        assertFalse(projector.pointAtDepth(500f, 1000f, 9f, out))
    }

    @Test fun medianIgnoresInvalidPixels() {
        assertEquals(400, DepthAim.medianMillimeters(shortArrayOf(0, 390, 400, 0, 410, 0, 405, 395, 0)))
        assertEquals(0, DepthAim.medianMillimeters(ShortArray(9)))
    }

    private fun window7(fill: (Int, Int) -> Int) = ShortArray(49) { fill(it % 7, it / 7).toShort() }

    /** Device round 4: at a laptop screen's top corner the centre read 450 mm, smeared between 270 and the floor. */
    @Test fun silhouetteTakesTheForegroundCluster() {
        // Screen (270 mm) in the lower-left of the window, background (1500 mm) elsewhere, bleed at 450.
        val w = window7 { x, y -> if (x <= 3 && y >= 3) 270 + (x + y) % 3 else if (x <= 4 && y >= 2) 450 else 1500 }
        val mm = DepthAim.aimMillimeters(w, IntArray(49))
        assertTrue("got $mm", mm in 269..273)
    }

    @Test fun aLoneNearPixelIsNotAForeground() {
        val w = window7 { x, y -> if (x == 0 && y == 0) 200 else 900 }
        assertEquals(900, DepthAim.aimMillimeters(w, IntArray(49)))
    }

    @Test fun smoothSurfaceUsesTheCentreMedian() {
        // A tilted desk: depth rises 4 mm per row, no discontinuity.
        val w = window7 { _, y -> 400 + 4 * y }
        assertEquals(412, DepthAim.aimMillimeters(w, IntArray(49)))
    }

    @Test fun aimIgnoresInvalidPixels() {
        val w = window7 { x, y -> if ((x + y) % 2 == 0) 0 else 500 }
        assertEquals(500, DepthAim.aimMillimeters(w, IntArray(49)))
        assertEquals(0, DepthAim.aimMillimeters(ShortArray(49), IntArray(49)))
    }

    @Test fun medianReadsUnsignedMillimetres() {
        // 40 000 mm is stored as a negative Short; it must not be read as a negative depth.
        assertEquals(40_000, DepthAim.medianMillimeters(shortArrayOf(40_000.toShort())))
    }
}
