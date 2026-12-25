package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** On a table (normal up): one finished 20 cm line along x, and a new line started 10 cm away. */
class AlignSnapperTest {
    private val snapper = AlignSnapper()
    private val start = Vec3(0f, 0f, 0.1f)
    private val session = MeasurementSession().apply {
        placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        placeNew(PointId(2), Vec3(0.2f, 0f, 0f), Vec3.UP)
        placeNew(PointId(3), start, Vec3.UP)
    }

    private fun at(deg: Double, length: Float = 0.2f): Vec3 {
        val r = Math.toRadians(deg)
        return start + Vec3(cos(r).toFloat() * length, 0f, sin(r).toFloat() * length)
    }

    private fun snap(aim: Vec3, previous: Lock? = null) = snapper.snap(session, aim, Vec3.UP, previous)

    @Test fun nearlyParallelBecomesParallel() {
        val lock = snap(at(2.0))!!
        assertEquals(LockKind.ALIGN, lock.kind)
        assertEquals(0.1f, lock.position.z, 1e-5f)
    }

    @Test fun nearlySquareBecomesSquare() {
        assertEquals(0f, snap(at(88.0))!!.position.x, 1e-5f)
    }

    @Test fun otherAnglesAreLeftAlone() {
        assertNull(snap(at(5.0)))
        assertNull(snap(at(45.0)))
    }

    @Test fun alignmentHoldsALittleLonger() {
        val lock = snap(at(2.0, length = 0.1f))
        assertNull(snap(at(4.0, length = 0.1f)))
        assertNotNull(snap(at(4.0, length = 0.1f), lock))
        assertNull(snap(at(5.0, length = 0.1f), lock))
    }

    @Test fun shortLinesAreLeftAlone() {
        assertNull(snap(at(1.0, length = 0.025f)))
    }

    @Test fun linesLeavingTheSurfaceAreLeftAlone() {
        assertNull(snap(at(1.0) + Vec3(0f, 0.1f, 0f)))
    }

    @Test fun farEndsAreNotDraggedAcrossTheRoom() {
        assertNull(snap(at(2.5, length = 0.3f))) // would move the point 1.3 cm
    }

    @Test fun nothingToAlignBeforeALineIsStarted() {
        session.undo()
        assertNull(snap(at(2.0)))
    }
}
