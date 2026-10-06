package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScreenProjectorTest {

    private val projector = ScreenProjector()
    private val out = FloatArray(4)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 1000f / 2000f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun pointOnAxisProjectsToCentre() {
        assertTrue(projector.project(Vec3(0f, 0f, -2f), out))
        assertEquals(500f, out[0], 1e-3f)
        assertEquals(1000f, out[1], 1e-3f)
    }

    @Test fun upIsUpOnScreen() {
        projector.project(Vec3(0f, 0.1f, -2f), out)
        assertTrue(out[1] < 1000f)
    }

    @Test fun pointBehindCameraIsRejected() {
        assertFalse(projector.project(Vec3(0f, 0f, 1f), out))
    }

    @Test fun pixelsPerMeterMatchesProjection() {
        projector.project(Vec3(0f, 0f, -2f), out, 0)
        projector.project(Vec3(1f, 0f, -2f), out, 2)
        assertEquals(projector.pixelsPerMeter(2f), out[2] - out[0], 1e-2f)
        assertEquals(2f, projector.depthOf(Vec3(0f, 0f, -2f)), 1e-5f)
    }

    @Test fun segmentCrossingBehindCameraIsClipped() {
        assertTrue(projector.projectSegment(Vec3(0.2f, 0f, 1f), Vec3(0.2f, 0f, -2f), out))
        for (v in out) assertTrue("finite", v.isFinite())
        // The far end is unchanged.
        val far = FloatArray(2)
        projector.project(Vec3(0.2f, 0f, -2f), far)
        assertEquals(far[0], out[2], 1e-3f)
        assertEquals(far[1], out[3], 1e-3f)
    }

    @Test fun segmentFullyBehindIsRejected() {
        assertFalse(projector.projectSegment(Vec3(0f, 0f, 1f), Vec3(0f, 1f, 2f), out))
    }

    @Test fun notReadyBeforeUpdate() {
        assertFalse(ScreenProjector().isReady)
    }
}
