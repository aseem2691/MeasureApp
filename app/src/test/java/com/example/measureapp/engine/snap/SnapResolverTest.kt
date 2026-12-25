package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.Mat4
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** At 1 m depth this camera maps 1 cm to ~17.3 px; density is 1, so 24 dp = 24 px ≈ 1.39 cm. */
class SnapResolverTest {

    private val projector = ScreenProjector()
    private val targets = SnapTargets()
    private val resolver = SnapResolver(density = 1f)
    private val hit = Vec3(0f, 0f, -1f)

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
    }

    @Test fun nearbyVertexLocksWithItsPointId() {
        targets.addVertex(PointId(9), Vec3(0.01f, 0f, -1f))
        val lock = resolver.resolve(hit, targets, projector, null, edgesEnabled = true)!!
        assertEquals(LockKind.POINT, lock.kind)
        assertEquals(PointId(9), lock.pointId)
        assertEquals(0.01f, lock.position.x, 1e-6f)
    }

    @Test fun farVertexDoesNotLock() {
        targets.addVertex(PointId(9), Vec3(0.02f, 0f, -1f))
        assertNull(resolver.resolve(hit, targets, projector, null, true))
    }

    @Test fun closeBeatsVertex() {
        targets.addVertex(PointId(1), Vec3(0.005f, 0f, -1f))
        targets.addClose(PointId(2), Vec3(0.012f, 0f, -1f))
        assertEquals(LockKind.CLOSE, resolver.resolve(hit, targets, projector, null, true)!!.kind)
    }

    @Test fun hysteresisKeepsPreviousLockSlightlyOutsideRadius() {
        targets.addVertex(PointId(4), Vec3(0.02f, 0f, -1f)) // ~34.6 px: outside 24, inside 36
        val previous = Lock(LockKind.POINT, TargetKind.VERTEX, 4, Vec3(0.02f, 0f, -1f), PointId(4))
        assertNotNull(resolver.resolve(hit, targets, projector, previous, true))
        targets.clear()
        targets.addVertex(PointId(4), Vec3(0.023f, 0f, -1f)) // ~39.8 px: outside 36
        assertNull(resolver.resolve(hit, targets, projector, previous, true))
    }

    private fun edgeAt(key: Long, y: Float) = targets.addEdge(key, Vec3(-0.1f, y, -1f), Vec3(0.1f, y, -1f))
    private fun edgeLock(key: Long, y: Float) =
        Lock(LockKind.EDGE, TargetKind.EDGE, key, Vec3(0f, y, -1f), null, Vec3(-0.1f, y, -1f), Vec3(0.1f, y, -1f))

    /** Spec §7.4; device round 2026-10-07: same-priority targets stole the lock (105 EDGE→EDGE hops). */
    @Test fun equalPriorityTargetDoesNotStealTheLock() {
        edgeAt(1, 0.006f) // ~10 px: inside the 16 px edge radius
        edgeAt(2, 0.003f) // ~5 px: nearer, same priority
        assertEquals(1L, resolver.resolve(hit, targets, projector, edgeLock(1, 0.006f), true)!!.key)
    }

    @Test fun higherPriorityStillTakesTheLock() {
        edgeAt(1, 0.006f)
        targets.addCorner(7, Vec3(0.004f, 0f, -1f))
        assertEquals(LockKind.CORNER, resolver.resolve(hit, targets, projector, edgeLock(1, 0.006f), true)!!.kind)
    }

    @Test fun lockReleasedPastHysteresisFallsToTheNearestEdge() {
        edgeAt(1, 0.016f) // ~28 px: outside 1.5 × 16 = 24 px
        edgeAt(2, 0.003f)
        assertEquals(2L, resolver.resolve(hit, targets, projector, edgeLock(1, 0.016f), true)!!.key)
    }

    @Test fun worldCapRejectsTargetsAtOtherDepths() {
        targets.addVertex(PointId(3), Vec3(0f, 0f, -1.1f)) // same pixel, 10 cm away
        assertNull(resolver.resolve(hit, targets, projector, null, true))
    }

    @Test fun cornersAndEdgesRespectTheSetting() {
        targets.addCorner(11, Vec3(0.005f, 0f, -1f))
        assertNull(resolver.resolve(hit, targets, projector, null, edgesEnabled = false))
        assertEquals(LockKind.CORNER, resolver.resolve(hit, targets, projector, null, edgesEnabled = true)!!.kind)
    }

    @Test fun segmentLockProjectsOntoTheLine() {
        targets.addSegment(1, Vec3(-0.5f, 0.005f, -1f), Vec3(0.5f, 0.005f, -1f))
        val lock = resolver.resolve(hit, targets, projector, null, true)!!
        assertEquals(LockKind.POINT, lock.kind)
        assertNull(lock.pointId)
        assertEquals(0.005f, lock.position.y, 1e-6f)
        assertEquals(0f, lock.position.x, 1e-6f)
    }

    @Test fun edgeLockCarriesGuide() {
        targets.addEdge(5, Vec3(-0.2f, 0.004f, -1f), Vec3(0.2f, 0.004f, -1f))
        val lock = resolver.resolve(hit, targets, projector, null, true)!!
        assertEquals(LockKind.EDGE, lock.kind)
        assertEquals(-0.2f, lock.guideStart!!.x, 1e-6f)
        assertEquals(0.2f, lock.guideEnd!!.x, 1e-6f)
    }

    private fun raisedEdge(z: Float, x: Float = 0.001f) = targets.addEdge(21, x, -0.1f, z, x, 0.1f, z, raised = true)

    /** Device baseline 2026-12-25: aiming at a laptop screen top, the hit was on the floor 2.7 m away. */
    @Test fun raisedEdgeLocksInFrontOfAFarBackground() {
        raisedEdge(-0.27f)
        for (depth in floatArrayOf(0.31f, 0.45f, 2.7f)) {
            val lock = resolver.resolve(Vec3(0f, 0f, -depth), targets, projector, null, true)!!
            assertEquals(LockKind.EDGE, lock.kind)
            assertEquals(-0.27f, lock.position.z, 1e-4f)
            assertEquals(0f, lock.position.y, 1e-4f) // where the user aims, not the hit's projection
            assertEquals(true, lock.free)
        }
    }

    @Test fun slantedRaisedEdgeLocksWhereTheAimCrossesIt() {
        targets.addEdge(22, 0f, -0.2f, -0.6f, 0f, 0.2f, -0.2f, raised = true) // passes (0, 0, -0.4)
        val lock = resolver.resolve(Vec3(0f, 0f, -2f), targets, projector, null, true)!!
        assertEquals(-0.4f, lock.position.z, 1e-3f)
    }

    @Test fun raisedEdgeBehindTheHitDoesNotLock() {
        raisedEdge(-1.1f)
        assertNull(resolver.resolve(hit, targets, projector, null, true))
    }

    @Test fun surfaceEdgeStillNeedsAHitNearIt() {
        targets.addEdge(23, 0.001f, -0.1f, -0.27f, 0.001f, 0.1f, -0.27f)
        assertNull(resolver.resolve(hit, targets, projector, null, true))
    }

    @Test fun raisedEdgeOnTheHitSurfaceIsNotFree() {
        raisedEdge(-1f)
        assertEquals(false, resolver.resolve(hit, targets, projector, null, true)!!.free)
    }

    @Test fun raisedEdgeLocksWithoutAnyHit() {
        raisedEdge(-0.27f)
        assertEquals(LockKind.EDGE, resolver.resolve(null, targets, projector, null, true)!!.kind)
        targets.clear()
        assertNull(resolver.resolve(null, targets, projector, null, true))
    }

    @Test fun ownPointInFrontOfTheBackgroundLocks() {
        targets.addVertex(PointId(3), Vec3(0f, 0f, -0.3f))
        assertEquals(PointId(3), resolver.resolve(Vec3(0f, 0f, -2f), targets, projector, null, true)!!.pointId)
    }

    /** Ignoring depth must not ignore the sideways cap: at 5 m, 24 px is 7 cm. */
    @Test fun pointBesideTheHitBeyondTheCapDoesNotLock() {
        targets.addVertex(PointId(3), Vec3(0.065f, 0f, -5f))
        assertNull(resolver.resolve(Vec3(0f, 0f, -5f), targets, projector, null, true))
    }

    @Test fun aimingJustPastASilhouetteStillLocks() {
        raisedEdge(-0.3f, x = 0.0042f) // 24 px: outside a surface edge's 16, inside a silhouette's 28
        assertNotNull(resolver.resolve(Vec3(0f, 0f, -2.7f), targets, projector, null, true))
        assertNull(resolver.resolve(Vec3(0f, 0f, -0.3f), targets, projector, null, true)?.takeIf { !it.free })
    }

    /** Device round 2026-12-25: a misplaced own line floating in front of a screen took the aim. */
    @Test fun ownLineInFrontOfTheBackgroundDoesNotLock() {
        targets.addSegment(1, Vec3(-0.1f, 0f, -0.3f), Vec3(0.1f, 0f, -0.3f))
        assertNull(resolver.resolve(Vec3(0f, 0f, -2f), targets, projector, null, true))
    }

    /** Device round 2026-12-25: the lock stayed on a display's corner while the lid's was under the aim. */
    @Test fun aClearlyNearerTargetOfTheSameKindTakesTheLock() {
        targets.addCorner(1, Vec3(0.012f, 0f, -1f)) // ~21 px
        targets.addCorner(2, Vec3(0.001f, 0f, -1f)) // ~2 px
        val previous = Lock(LockKind.CORNER, TargetKind.CORNER, 1, Vec3(0.012f, 0f, -1f), null)
        assertEquals(2L, resolver.resolve(hit, targets, projector, previous, true)!!.key)
    }

    @Test fun aSlightlyNearerTargetOfTheSameKindDoesNot() {
        targets.addCorner(1, Vec3(0.005f, 0f, -1f)) // ~9 px
        targets.addCorner(2, Vec3(0.001f, 0f, -1f)) // ~2 px
        val previous = Lock(LockKind.CORNER, TargetKind.CORNER, 1, Vec3(0.005f, 0f, -1f), null)
        assertEquals(1L, resolver.resolve(hit, targets, projector, previous, true)!!.key)
    }
}
