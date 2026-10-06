package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementSessionTest {

    private var next = 1L
    private fun id() = PointId(next++)
    private fun v(x: Float, y: Float = 0f, z: Float = 0f) = Vec3(x, y, z)

    private fun MeasurementSession.add(p: Vec3): Pair<PointId, List<SessionEvent>> {
        val id = id()
        return id to placeNew(id, p, Vec3.UP)
    }

    @Test fun lineCompletesOnSecondPoint() {
        val s = MeasurementSession()
        val (a, e1) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.PointAdded(a)), e1)
        val (b, e2) = s.add(v(0.148f))
        val completed = e2.filterIsInstance<SessionEvent.Completed>().single().measurement
        assertEquals(LineMeasurement(1, a, b), completed)
        assertTrue(s.draft.isEmpty())
        assertEquals(0.148f, s.valueOf(completed), 1e-6f)
    }

    @Test fun chainingStartsFromExistingEndpoint() {
        val s = MeasurementSession()
        val (_, _) = s.add(v(0f))
        val (b, _) = s.add(v(1f))
        assertTrue(s.placeExisting(b).isEmpty())
        val (c, e) = s.add(v(1f, 0f, 1f))
        val line = e.filterIsInstance<SessionEvent.Completed>().single().measurement as LineMeasurement
        assertEquals(b, line.start)
        assertEquals(c, line.end)
        assertEquals(2, s.measurements.size)
    }

    @Test fun zeroLengthLinesAreRejected() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.Rejected), s.placeExisting(a))
        val (_, e) = s.add(v(0.001f))
        assertEquals(listOf(SessionEvent.Rejected), e)
        assertEquals(1, s.draft.size)
    }

    @Test fun heightIsVerticalDistance() {
        val s = MeasurementSession()
        assertTrue(s.setMode(MeasureMode.HEIGHT).isEmpty())
        s.add(v(0f, 0f, -1f))
        val (_, e) = s.add(v(0f, 0.12f, -1f))
        val m = e.filterIsInstance<SessionEvent.Completed>().single().measurement
        assertTrue(m is HeightMeasurement)
        assertEquals(0.12f, s.valueOf(m), 1e-6f)
    }

    @Test fun areaClosesOnFirstCorner() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        val (a, _) = s.add(v(0f))
        s.add(v(1f))
        assertNull(s.closeCandidate())
        s.add(v(0f, 0f, 1f))
        assertEquals(a, s.closeCandidate())
        val m = s.placeExisting(a).filterIsInstance<SessionEvent.Completed>().single().measurement
        assertTrue(m is AreaMeasurement)
        assertEquals(0.5f, s.valueOf(m), 1e-6f)
        assertEquals(1f + 1f + 1.4142135f, s.perimeterOf(m as AreaMeasurement), 1e-5f)
    }

    @Test fun closeAreaNeedsThreeCorners() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        s.add(v(0f)); s.add(v(1f))
        assertTrue(s.closeArea().isEmpty())
        s.add(v(1f, 0f, 1f)); s.add(v(0f, 0f, 1f))
        val m = s.closeArea().filterIsInstance<SessionEvent.Completed>().single().measurement
        assertEquals(1f, s.valueOf(m), 1e-6f)
    }

    @Test fun undoInDraftRemovesPoint() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.PointRemoved(a)), s.undo())
        assertFalse(s.hasContent)
    }

    @Test fun undoAfterLineReopensIt() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        val (b, _) = s.add(v(1f))
        val events = s.undo()
        assertTrue(events.first() is SessionEvent.Reopened)
        assertTrue(SessionEvent.PointRemoved(b) in events)
        assertEquals(listOf(a), s.draft)
        assertTrue(s.measurements.isEmpty())
    }

    @Test fun undoKeepsSharedVertex() {
        val s = MeasurementSession()
        s.add(v(0f))
        val (b, _) = s.add(v(1f))   // line 1 ends at b
        s.add(v(2f))
        s.placeExisting(b)          // line 2: c -> b
        val events = s.undo()       // reopen line 2, end b is still used by line 1
        assertTrue(events.first() is SessionEvent.Reopened)
        assertTrue(events.none { it is SessionEvent.PointRemoved })
        assertEquals(1, s.measurements.size)
    }

    @Test fun undoAfterClosedAreaReturnsAllCorners() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        val (a, _) = s.add(v(0f)); s.add(v(1f)); s.add(v(0f, 0f, 1f))
        s.placeExisting(a)
        s.setMode(MeasureMode.LINE)
        val events = s.undo()
        assertEquals(1, events.size)
        assertEquals(MeasureMode.AREA, s.mode)
        assertEquals(3, s.draft.size)
    }

    @Test fun setModeDiscardsIncompleteDraftAndClosesArea() {
        val s = MeasurementSession()
        val (a, _) = s.add(v(0f))
        assertEquals(listOf(SessionEvent.PointRemoved(a)), s.setMode(MeasureMode.AREA))
        s.add(v(0f)); s.add(v(1f)); s.add(v(0f, 0f, 1f))
        val e = s.setMode(MeasureMode.LINE)
        assertTrue(e.single() is SessionEvent.Completed)
    }

    @Test fun clearRemovesEverything() {
        val s = MeasurementSession()
        s.add(v(0f)); s.add(v(1f))
        val e = s.clear()
        assertEquals(3, e.size)
        assertEquals(SessionEvent.Cleared, e.last())
        assertFalse(s.hasContent)
        assertTrue(s.allPoints().isEmpty())
    }

    @Test fun livePreviewTracksLiveEnd() {
        val s = MeasurementSession()
        assertNull(s.livePreview())
        s.add(v(0f))
        s.updateLive(v(0.5f))
        assertEquals(0.5f, s.livePreview()!!.value, 1e-6f)
        s.setMode(MeasureMode.AREA)
        s.add(v(0f)); s.add(v(1f))
        s.updateLive(v(1f, 0f, 1f))
        val p = s.livePreview()!!
        assertEquals(0.5f, p.value, 1e-6f)
        assertEquals(2f + 1.4142135f, p.perimeter!!, 1e-5f)
    }

    @Test fun positionUpdatesFlowIntoValues() {
        val s = MeasurementSession()
        s.add(v(0f))
        val (b, e) = s.add(v(1f))
        val m = e.filterIsInstance<SessionEvent.Completed>().single().measurement
        s.updatePosition(b, v(2f))
        assertEquals(2f, s.valueOf(m), 1e-6f)
    }
}
