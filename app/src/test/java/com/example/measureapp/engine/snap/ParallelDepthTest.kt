package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** An open laptop: hinge 30.4 cm along x at z = -0.3, lid 21 cm high leaning back 15 cm per metre. */
class ParallelDepthTest {
    private val camera = Vec3(0.1f, 0.35f, 0.1f)
    private val hingeLeft = Vec3(0f, 0f, -0.3f)
    private val hingeRight = Vec3(0.304f, 0f, -0.3f)
    private val lid = Vec3(0f, 0.2077f, -0.0312f)
    private val topLeft = hingeLeft + lid
    private val topRight = hingeRight + lid

    private val session = MeasurementSession().apply {
        placeNew(PointId(1), hingeLeft, Vec3.UP)
        placeNew(PointId(2), hingeRight, Vec3.UP)
        placeExisting(PointId(1))
        placeNew(PointId(3), topLeft, Vec3.UP)
    }

    /** The corner as ARCore's depth has it: right direction, wrong distance. */
    private fun seen(p: Vec3, factor: Float, raised: Boolean = true) =
        Lock(LockKind.CORNER, TargetKind.CORNER, 5, camera + (p - camera) * factor, null, free = true, raised = raised)

    @Test fun topEdgeFollowsTheHinge() {
        session.placeExisting(PointId(3))
        for (factor in floatArrayOf(0.75f, 1f, 1.3f)) {
            val p = ParallelDepth.refine(session, seen(topRight, factor), camera).position
            assertEquals(0f, p.distanceTo(topRight), 1e-3f)
        }
    }

    @Test fun secondHeightFollowsTheFirst() {
        session.placeExisting(PointId(2))
        assertEquals(0f, ParallelDepth.refine(session, seen(topRight, 1.35f), camera).position.distanceTo(topRight), 1e-3f)
    }

    @Test fun anEdgeParallelToNothingIsLeftAlone() {
        session.placeExisting(PointId(3))
        val lock = seen(topRight + Vec3(0f, 0.08f, 0f), 1.2f)
        assertSame(lock, ParallelDepth.refine(session, lock, camera))
    }

    @Test fun aHopelesslyWrongDistanceIsLeftAlone() {
        session.placeExisting(PointId(3))
        val lock = seen(topRight, 2.5f)
        assertSame(lock, ParallelDepth.refine(session, lock, camera))
    }

    @Test fun surfaceLocksAndFirstPointsAreLeftAlone() {
        val first = seen(topRight, 1.3f)
        assertSame(first, ParallelDepth.refine(session, first, camera)) // nothing started
        session.placeExisting(PointId(3))
        val surface = seen(topRight, 1.3f, raised = false)
        assertSame(surface, ParallelDepth.refine(session, surface, camera))
    }
}
