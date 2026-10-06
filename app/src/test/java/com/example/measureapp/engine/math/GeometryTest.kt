package com.example.measureapp.engine.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeometryTest {

    private fun assertVec(expected: Vec3, actual: Vec3, eps: Float = 1e-4f) {
        assertEquals(expected.x, actual.x, eps)
        assertEquals(expected.y, actual.y, eps)
        assertEquals(expected.z, actual.z, eps)
    }

    @Test fun vectorBasics() {
        val a = Vec3(1f, 2f, 3f)
        val b = Vec3(4f, 6f, 3f)
        assertEquals(5f, a.distanceTo(b), 1e-5f)
        assertVec(Vec3(0f, 0f, 1f), Vec3(1f, 0f, 0f) cross Vec3(0f, 1f, 0f))
        assertEquals(1f, Vec3(3f, 0f, 4f).normalized().length(), 1e-5f)
        assertVec(Vec3.ZERO, Vec3.ZERO.normalized())
        assertVec(Vec3(2.5f, 4f, 3f), a.lerp(b, 0.5f))
    }

    @Test fun closestPointIsClampedToSegment() {
        val a = Vec3(0f, 0f, 0f)
        val b = Vec3(1f, 0f, 0f)
        assertVec(Vec3(0.3f, 0f, 0f), Geometry.closestPointOnSegment(Vec3(0.3f, 0.5f, 0f), a, b))
        assertVec(a, Geometry.closestPointOnSegment(Vec3(-2f, 1f, 0f), a, b))
        assertVec(b, Geometry.closestPointOnSegment(Vec3(5f, 1f, 0f), a, b))
        assertVec(a, Geometry.closestPointOnSegment(Vec3(5f, 1f, 0f), a, a))
    }

    @Test fun rayPlaneIntersection() {
        val t = Geometry.rayPlaneT(Vec3(0f, 1f, 0f), Vec3(0f, -1f, 0f), Vec3.ZERO, Vec3.UP)
        assertEquals(1f, t!!, 1e-5f)
        assertNull(Geometry.rayPlaneT(Vec3(0f, 1f, 0f), Vec3(1f, 0f, 0f), Vec3.ZERO, Vec3.UP))
        assertNull(Geometry.rayPlaneT(Vec3(0f, 1f, 0f), Vec3(0f, 1f, 0f), Vec3.ZERO, Vec3.UP))
    }

    @Test fun newellAreaOfFlatAndTiltedSquares() {
        val flat = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f), Vec3(0f, 0f, 1f))
        assertEquals(1f, Geometry.polygonArea(flat), 1e-5f)
        val s = 0.70710677f
        val tilted = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, s, s), Vec3(0f, s, s))
        assertEquals(1f, Geometry.polygonArea(tilted), 1e-4f)
        val triangle = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
        assertEquals(0.5f, Geometry.polygonArea(triangle), 1e-5f)
        assertEquals(0f, Geometry.polygonArea(triangle.take(2)), 0f)
    }

    @Test fun perimeterAndCentroid() {
        val square = listOf(Vec3(0f, 0f, 0f), Vec3(1f, 0f, 0f), Vec3(1f, 0f, 1f), Vec3(0f, 0f, 1f))
        assertEquals(4f, Geometry.perimeter(square, closed = true), 1e-5f)
        assertEquals(3f, Geometry.perimeter(square, closed = false), 1e-5f)
        assertVec(Vec3(0.5f, 0f, 0.5f), Geometry.centroid(square))
    }

    @Test fun anyPerpendicularIsOrthogonalUnit() {
        for (n in listOf(Vec3.UP, Vec3(1f, 0f, 0f), Vec3(0.3f, 0.2f, -0.9f))) {
            val p = Geometry.anyPerpendicular(n)
            assertEquals(1f, p.length(), 1e-4f)
            assertTrue(abs(p dot n.normalized()) < 1e-4f)
        }
    }
}
