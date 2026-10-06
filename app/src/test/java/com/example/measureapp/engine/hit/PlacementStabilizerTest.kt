package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlacementStabilizerTest {

    @Test fun needsFourSamples() {
        val s = PlacementStabilizer()
        repeat(3) { s.add(Vec3(0f, 0f, 0f)) }
        assertNull(s.stablePosition())
        s.add(Vec3(0f, 0f, 0f))
        assertNotNull(s.stablePosition())
    }

    @Test fun returnsComponentMedianOfTightCluster() {
        val s = PlacementStabilizer()
        listOf(0.000f, 0.004f, 0.010f, 0.002f, 0.006f, 0.008f).forEach { s.add(Vec3(it, 1f, -it)) }
        val p = s.stablePosition()!!
        assertEquals(0.006f, p.x, 1e-6f) // sorted [0,.002,.004,.006,.008,.010], index 3
        assertEquals(1f, p.y, 1e-6f)
        assertEquals(-0.004f, p.z, 1e-6f) // sorted [-.010,-.008,-.006,-.004,-.002,0], index 3
    }

    @Test fun rejectsSpreadOverTwoCentimetres() {
        val s = PlacementStabilizer()
        listOf(0f, 0f, 0f, 0.03f).forEach { s.add(Vec3(it, 0f, 0f)) }
        assertNull(s.stablePosition())
    }

    @Test fun windowEvictsOldSamples() {
        val s = PlacementStabilizer()
        s.add(Vec3(0.5f, 0f, 0f))
        repeat(6) { s.add(Vec3(0f, 0f, 0f)) }
        assertEquals(0f, s.stablePosition()!!.x, 0f)
    }

    @Test fun resetClears() {
        val s = PlacementStabilizer()
        repeat(6) { s.add(Vec3.ZERO) }
        s.reset()
        assertNull(s.stablePosition())
    }
}
