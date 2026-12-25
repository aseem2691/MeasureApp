package com.example.measureapp.engine.session

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.LockKind
import com.example.measureapp.engine.snap.TargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlacementPlannerTest {

    private val hit = HitCandidate(HitKind.PLANE, Vec3(0f, 0f, -1f), Vec3.UP, 1f, planeId = 4)

    @Test fun rejectsWhenNotTrackingOrNoSurface() {
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.LINE, 0, false, hit, null, null, null))
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.LINE, 0, true, null, null, null, null))
    }

    @Test fun heightTopIsAFreeAnchorAtTheSolvedPoint() {
        val top = Vec3(0f, 0.3f, -1f)
        val d = PlacementPlanner.plan(MeasureMode.HEIGHT, 1, true, null, null, null, top) as PlacementDecision.CreateAt
        assertEquals(top, d.position)
        assertEquals(null, d.hit)
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.HEIGHT, 1, true, hit, null, null, null))
    }

    @Test fun vertexLockReusesThePoint() {
        val lock = Lock(LockKind.POINT, TargetKind.VERTEX, 7, Vec3.ZERO, PointId(7))
        assertEquals(PlacementDecision.UseExisting(PointId(7)), PlacementPlanner.plan(MeasureMode.LINE, 0, true, hit, lock, null, null))
    }

    @Test fun edgeLockAnchorsAtTheLockedPositionOnTheHitTrackable() {
        val lock = Lock(LockKind.EDGE, TargetKind.EDGE, 3, Vec3(0.01f, 0f, -1f), null)
        val d = PlacementPlanner.plan(MeasureMode.LINE, 0, true, hit, lock, Vec3(5f, 5f, 5f), null) as PlacementDecision.CreateAt
        assertEquals(Vec3(0.01f, 0f, -1f), d.position)
        assertSame(hit, d.hit)
    }

    @Test fun surfaceUsesStablePositionWhenAvailable() {
        val stable = Vec3(0.001f, 0f, -1f)
        assertEquals(stable, (PlacementPlanner.plan(MeasureMode.AREA, 2, true, hit, null, stable, null) as PlacementDecision.CreateAt).position)
        assertEquals(hit.position, (PlacementPlanner.plan(MeasureMode.AREA, 2, true, hit, null, null, null) as PlacementDecision.CreateAt).position)
    }

    @Test fun freeLockGetsAFreeAnchor() {
        val edge = Vec3(0f, 0.2f, -0.3f)
        val lock = Lock(LockKind.EDGE, TargetKind.EDGE, 3, edge, null, free = true)
        val d = PlacementPlanner.plan(MeasureMode.LINE, 0, true, hit, lock, null, null) as PlacementDecision.CreateAt
        assertEquals(edge, d.position)
        assertEquals(null, d.hit) // never the background's trackable
    }

    @Test fun lockWithoutAHitPlaces() {
        val lock = Lock(LockKind.POINT, TargetKind.VERTEX, 7, Vec3.ZERO, PointId(7), free = true)
        assertEquals(PlacementDecision.UseExisting(PointId(7)), PlacementPlanner.plan(MeasureMode.LINE, 1, true, null, lock, null, null))
        assertEquals(PlacementDecision.Reject, PlacementPlanner.plan(MeasureMode.LINE, 1, false, null, lock, null, null))
    }
}
