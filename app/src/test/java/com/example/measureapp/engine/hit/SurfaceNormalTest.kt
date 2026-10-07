package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class SurfaceNormalTest {
    private val desk = PlaneInfo(1, Vec3(0f, -0.18f, -0.3f), Vec3.UP)
    private val camera = Vec3(0f, 0.2f, 0f)

    /** What ARCore gave us on device: a "normal" 66° off vertical over a flat desk. */
    private val garbage = Vec3(sin(1.15f), cos(1.15f), 0f)

    private fun hit(kind: HitKind, p: Vec3, n: Vec3) = HitCandidate(kind, p, n, p.distanceTo(camera), if (kind == HitKind.PLANE) 1 else HitCandidate.NO_PLANE)

    private fun assertVec(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, 1e-4f); assertEquals(expected.y, actual.y, 1e-4f); assertEquals(expected.z, actual.z, 1e-4f)
    }

    @Test fun planeHitKeepsThePlaneNormal() {
        val tilted = Vec3(0f, 0.8f, 0.6f)
        assertVec(tilted, SurfaceNormal.choose(hit(HitKind.PLANE, Vec3(0f, -0.18f, -0.3f), tilted), camera, listOf(desk)))
    }

    @Test fun depthHitOnATrackedPlaneTakesThePlaneNormal() {
        val p = Vec3(0.05f, -0.165f, -0.32f) // 1.5 cm above the desk plane
        assertVec(Vec3.UP, SurfaceNormal.choose(hit(HitKind.DEPTH_POINT, p, garbage), camera, listOf(desk)))
    }

    @Test fun planeAndDepthHitsOnTheSameDeskAgree() {
        val onPlane = SurfaceNormal.choose(hit(HitKind.PLANE, Vec3(0f, -0.18f, -0.3f), Vec3.UP), camera, listOf(desk))
        val onDepth = SurfaceNormal.choose(hit(HitKind.DEPTH_POINT, Vec3(0.01f, -0.175f, -0.3f), garbage), camera, listOf(desk))
        assertVec(onPlane, onDepth)
    }

    @Test fun depthHitAwayFromPlanesLiesFlatWhenLookingDown() {
        val p = Vec3(0f, -0.5f, -0.3f) // 32 cm below the desk plane: not on it
        assertVec(Vec3.UP, SurfaceNormal.choose(hit(HitKind.DEPTH_POINT, p, garbage), camera, listOf(desk)))
    }

    @Test fun depthHitStraightAheadFacesTheCamera() {
        val p = Vec3(0f, 0.2f, -1f) // a wall straight ahead, no plane known
        assertVec(Vec3(0f, 0f, 1f), SurfaceNormal.choose(hit(HitKind.FEATURE, p, garbage), camera, emptyList()))
    }

    @Test fun farPlanesDoNotCaptureHits() {
        // A shelf whose infinite plane passes through the hit, but whose centre is metres away.
        val farShelf = PlaneInfo(2, Vec3(5f, 0.2f, -5f), Vec3.UP)
        val p = Vec3(0f, 0.2f, -1f)
        assertVec(Vec3(0f, 0f, 1f), SurfaceNormal.choose(hit(HitKind.DEPTH_POINT, p, garbage), camera, listOf(farShelf)))
    }
}
