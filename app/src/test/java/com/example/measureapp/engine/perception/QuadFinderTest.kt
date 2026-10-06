package com.example.measureapp.engine.perception

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.Mat4
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.engine.snap.SnapTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** 320×180 frame mapped onto a 1000×2000 view (×3.125, centred), camera at the origin facing a z = -1 plane. */
class QuadFinderTest {

    private fun snapshot(inside: (Int, Int) -> Boolean): QuadSnapshot {
        val s = QuadSnapshot()
        s.width = 320
        s.height = 180
        for (y in 0 until 180) for (x in 0 until 320) s.gray[y * 320 + x] = (if (inside(x, y)) 200 else 50).toByte()
        val k = 3.125f
        s.imageToView[0] = k; s.imageToView[1] = 0f; s.imageToView[2] = 0f
        s.imageToView[3] = 0f; s.imageToView[4] = k; s.imageToView[5] = (2000f - 180f * k) / 2f
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        val vp = FloatArray(16).also { Mat4.multiply(it, proj, view) }
        Mat4.invert(s.invViewProjection, vp)
        s.viewWidth = 1000f
        s.viewHeight = 2000f
        s.hasPlane = true
        s.planePoint[2] = -1f
        s.planeNormal[2] = 1f
        return s
    }

    @Test fun findsAxisAlignedRectangle() {
        val f = QuadFinder()
        assertTrue(f.find(snapshot { x, y -> x in 100..219 && y in 50..129 }))
        val long = maxOf(f.widthMeters, f.heightMeters)
        val short = minOf(f.widthMeters, f.heightMeters)
        assertEquals(1.5f, long / short, 0.05f)
        assertEquals(375f / 1732f, long, 0.01f)
        for (k in 0 until 4) assertEquals(-1f, f.corners[k * 3 + 2], 1e-3f)
    }

    @Test fun nonRectangularQuadIsRejected() {
        // Parallelogram: both side pairs are parallel in the image, but the corners are ~76°/104°.
        val f = QuadFinder()
        assertFalse(f.find(snapshot { x, y -> y in 50..129 && x >= 100 + (130 - y) / 4 && x <= 220 + (130 - y) / 4 }))
    }

    @Test fun nothingWithoutAPlane() {
        val s = snapshot { x, y -> x in 100..219 && y in 50..129 }
        s.hasPlane = false
        assertFalse(QuadFinder().find(s))
    }

    @Test fun trackerConfirmsAfterThreeConsistentDetections() {
        val f = QuadFinder()
        val s = snapshot { x, y -> x in 100..219 && y in 50..129 }
        val t = QuadTracker()
        f.find(s); t.update(f, true, 0)
        f.find(s); t.update(f, true, 150)
        assertFalse(t.confirmed)
        f.find(s); t.update(f, true, 300)
        assertTrue(t.confirmed)
        val targets = SnapTargets()
        t.addTargets(targets)
        assertEquals(8, targets.count)
        t.update(f, false, 1500)
        assertFalse(t.confirmed)
    }

    @Test fun addRectangleCompletesAnAreaInOneStep() {
        val session = MeasurementSession()
        val pts = listOf(Vec3(0f, 0f, 0f), Vec3(0.2f, 0f, 0f), Vec3(0.2f, 0f, 0.1f), Vec3(0f, 0f, 0.1f))
        val events = session.addRectangle(pts.mapIndexed { i, p -> PointId(i + 1L) to p }, Vec3.UP)
        assertEquals(5, events.size)
        val m = (events.last() as SessionEvent.Completed).measurement as AreaMeasurement
        assertEquals(0.02f, session.valueOf(m), 1e-5f)
        assertEquals(listOf(SessionEvent.Rejected), session.also { it.placeNew(PointId(9), Vec3(1f, 0f, 0f), Vec3.UP) }
            .addRectangle(pts.mapIndexed { i, p -> PointId(i + 20L) to p }, Vec3.UP))
    }

    @Test fun findIsAllocationFree() {
        val f = QuadFinder()
        val s = snapshot { x, y -> x in 100..219 && y in 50..129 }
        repeat(2) { f.find(s) }
        val bytes = allocatedBytes { repeat(10) { f.find(s) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }

    @Suppress("unused")
    private fun dist(a: FloatArray, i: Int, j: Int): Float {
        val dx = a[i * 3] - a[j * 3]
        val dy = a[i * 3 + 1] - a[j * 3 + 1]
        val dz = a[i * 3 + 2] - a[j * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz).also { abs(it) }
    }
}
