package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeightSolverTest {

    @Test fun rayElevationAtTheBaseDistanceGivesHeight() {
        val base = Vec3(0f, 0f, -2f)
        val origin = Vec3(0f, 1.2f, 0f)
        val dir = (Vec3(0f, 0.8f, -2f) - origin).normalized()
        val r = HeightSolver.solve(base, origin, dir)!!
        assertEquals(0.8f, r.heightMeters, 1e-4f)
        assertEquals(0.8f, r.top.y, 1e-4f)
        assertEquals(0f, r.top.x, 1e-6f)
        assertEquals(-2f, r.top.z, 1e-6f)
    }

    @Test fun belowBaseIsNegativeButReportedAsDistance() {
        val base = Vec3(0f, 1f, -2f)
        val origin = Vec3(0f, 1.2f, 0f)
        val dir = (Vec3(0f, 0.5f, -2f) - origin).normalized()
        val r = HeightSolver.solve(base, origin, dir)!!
        assertEquals(0.5f, r.heightMeters, 1e-4f)
        assertEquals(0.5f, r.top.y, 1e-4f)
    }

    @Test fun lookingStraightDownBails() {
        assertNull(HeightSolver.solve(Vec3(0f, 0f, -1f), Vec3(0f, 1f, 0f), Vec3(0f, -1f, 0f)))
    }

    @Test fun baseBehindCameraBails() {
        assertNull(HeightSolver.solve(Vec3(0f, 0f, 2f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, -1f)))
    }

    @Test fun heightIsClampedToEightMetres() {
        val base = Vec3(0f, 0f, -0.2f)
        val origin = Vec3(0f, 1f, 0f)
        val dir = Vec3(0f, 0.9999f, -0.0141f).normalized()
        val r = HeightSolver.solve(base, origin, dir)!!
        assertEquals(8f, r.heightMeters, 1e-4f)
    }
}
