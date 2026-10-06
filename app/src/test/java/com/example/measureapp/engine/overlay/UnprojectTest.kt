package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UnprojectTest {
    private val projector = ScreenProjector()
    private val ray = FloatArray(6)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun invertTimesOriginalIsIdentity() {
        val m = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        val inv = FloatArray(16)
        assertTrue(Mat4.invert(inv, m))
        val product = FloatArray(16)
        Mat4.multiply(product, m, inv)
        val identity = FloatArray(16).also { Mat4.identity(it) }
        for (i in 0 until 16) assertEquals(identity[i], product[i], 1e-4f)
    }

    @Test fun centreRayLooksDownMinusZ() {
        assertTrue(projector.unproject(500f, 1000f, ray))
        assertEquals(0f, ray[3], 1e-5f)
        assertEquals(0f, ray[4], 1e-5f)
        assertEquals(-1f, ray[5], 1e-5f)
    }

    @Test fun unprojectThenProjectRoundTrips() {
        projector.unproject(300f, 700f, ray)
        val t = (-2f - ray[2]) / ray[5]
        val p = Vec3(ray[0] + ray[3] * t, ray[1] + ray[4] * t, ray[2] + ray[5] * t)
        val px = FloatArray(2)
        assertTrue(projector.project(p, px))
        assertEquals(300f, px[0], 1e-2f)
        assertEquals(700f, px[1], 1e-2f)
    }

    @Test fun cameraForwardFromViewMatrix() {
        val f = FloatArray(3)
        projector.cameraForward(f)
        assertEquals(-1f, f[2], 1e-6f)
    }
}
