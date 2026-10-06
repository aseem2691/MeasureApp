package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapTargetsBuilderTest {

    private fun SnapTargets.kinds() = (0 until count).map { kindAt(it) }
    private fun SnapTargets.keysOf(kind: TargetKind) = (0 until count).filter { kindAt(it) == kind }.map { keyAt(it) }

    @Test fun lineDraftExcludesItsOwnStartPoint() {
        val s = MeasurementSession()
        s.placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(2), Vec3(1f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(3), Vec3(0f, 0f, 1f), Vec3.UP) // new draft starts at 3
        val t = SnapTargets()
        SnapTargetsBuilder.addSessionTargets(s, t)
        assertEquals(listOf(1L, 2L), t.keysOf(TargetKind.VERTEX))
        assertEquals(listOf(SnapTargetsBuilder.segmentKey(1, 0)), t.keysOf(TargetKind.SEGMENT))
        assertEquals(0, t.keysOf(TargetKind.CLOSE).size)
    }

    @Test fun openAreaOffersCloseAndDraftEdges() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        s.placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(2), Vec3(1f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(3), Vec3(1f, 0f, 1f), Vec3.UP)
        val t = SnapTargets()
        SnapTargetsBuilder.addSessionTargets(s, t)
        assertEquals(listOf(1L), t.keysOf(TargetKind.CLOSE))
        assertEquals(0, t.keysOf(TargetKind.VERTEX).size)
        assertEquals(2, t.keysOf(TargetKind.SEGMENT).size)
    }

    @Test fun closedAreaContributesAllEdges() {
        val s = MeasurementSession()
        s.setMode(MeasureMode.AREA)
        s.placeNew(PointId(1), Vec3(0f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(2), Vec3(1f, 0f, 0f), Vec3.UP)
        s.placeNew(PointId(3), Vec3(1f, 0f, 1f), Vec3.UP)
        s.closeArea()
        val t = SnapTargets()
        SnapTargetsBuilder.addSessionTargets(s, t)
        assertEquals(3, t.keysOf(TargetKind.SEGMENT).size)
        assertEquals(3, t.keysOf(TargetKind.VERTEX).size)
    }
}
