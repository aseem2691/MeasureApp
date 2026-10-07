package com.example.measureapp.ui.measure

import com.example.measureapp.ar.LimitReason
import com.example.measureapp.ar.TrackingPhase
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.snap.LockKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusCopyTest {

    private fun copy(state: MeasureUiState) = StatusCopyBuilder.build(state)

    @Test fun startingAndLimited() {
        assertEquals("Finding surfaces", copy(MeasureUiState()).title)
        assertEquals("Move more slowly", copy(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.MOTION)).title)
        assertEquals("More light needed", copy(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.LIGHT)).title)
        assertEquals("Point at something with more detail", copy(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.FEATURES)).title)
    }

    @Test fun searching() {
        assertEquals("Aim at a surface", copy(MeasureUiState(phase = TrackingPhase.SEARCHING)).title)
    }

    @Test fun readyWithoutDraftDependsOnModeAndLock() {
        val ready = MeasureUiState(phase = TrackingPhase.READY)
        assertEquals(StatusCopy("Aim at a starting point", "Tap + to place", null, null), copy(ready))
        assertEquals("Aim at the base", copy(ready.copy(mode = MeasureMode.HEIGHT)).title)
        assertEquals("Aim at the first corner", copy(ready.copy(mode = MeasureMode.AREA)).title)
        assertEquals(StatusCopy("Edge locked", "Tap + to place on the edge", null, null), copy(ready.copy(lock = LockKind.EDGE)))
        assertEquals("Corner locked", copy(ready.copy(lock = LockKind.CORNER)).title)
        assertEquals("Point locked", copy(ready.copy(lock = LockKind.POINT)).title)
    }

    @Test fun readoutWhileDrawing() {
        val drawing = MeasureUiState(phase = TrackingPhase.READY, draftSize = 1, readout = Readout("14.8", "cm"))
        val c = copy(drawing.copy(lock = LockKind.CORNER))
        assertEquals("14.8", c.readoutValue)
        assertEquals("cm", c.readoutUnit)
        assertEquals("Corner locked · tap + to finish", c.caption)
        assertEquals("Tap + to finish", copy(drawing).caption)
        assertEquals("Height above the base · tap + to finish", copy(drawing.copy(mode = MeasureMode.HEIGHT)).caption)
    }

    @Test fun areaReadout() {
        val area = MeasureUiState(mode = MeasureMode.AREA, phase = TrackingPhase.READY, draftSize = 3, readout = Readout("311", "cm²"), perimeter = "71.6 cm")
        assertEquals("Perimeter 71.6 cm · add corners", copy(area).caption)
        assertEquals("Perimeter 71.6 cm · tap + to close", copy(area.copy(lock = LockKind.CLOSE)).caption)
    }

    @Test fun drawingWithoutSurfaceStillShowsLastReadoutHint() {
        val c = copy(MeasureUiState(phase = TrackingPhase.SEARCHING, draftSize = 1))
        assertEquals("Aim at a surface", c.title)
        assertNull(c.readoutValue)
    }

    @Test fun rectangleOffer() {
        val c = copy(MeasureUiState(phase = TrackingPhase.READY, rectangleOffer = true))
        assertEquals(StatusCopy("Rectangle found", "Tap + to add all four sides", null, null), c)
    }

    @Test fun nextPointAfterAMeasurement() {
        val ready = MeasureUiState(phase = TrackingPhase.READY, hasContent = true)
        assertEquals(StatusCopy("Aim at the next point", null, null, null), copy(ready))
        assertEquals("Aim at the first corner", copy(ready.copy(mode = MeasureMode.AREA)).title)
    }

    @Test fun detectedObjectWhenIdle() {
        val idle = MeasureUiState(phase = TrackingPhase.SEARCHING, detectedObject = "Object")
        assertEquals(StatusCopy("Object detected", null, null, null), copy(idle))
        assertEquals("Edge locked", copy(idle.copy(phase = TrackingPhase.READY, lock = LockKind.EDGE)).title)
        assertEquals("Finding surfaces", copy(idle.copy(phase = TrackingPhase.STARTING)).title)
    }

    @Test fun detectedNameKeepsOnlyPlainWords() {
        assertEquals("Plant", detectedName("Plant"))
        assertEquals("Object", detectedName("Home good"))
    }

    @Test fun tapHintExplainsWhyNothingWasPlaced() {
        assertEquals("Still finding surfaces" to "Sweep slowly across a table or the floor", StatusCopyBuilder.tapHint(MeasureUiState()))
        assertEquals("No surface here" to "Aim at a table, the floor or a wall", StatusCopyBuilder.tapHint(MeasureUiState(phase = TrackingPhase.SEARCHING)))
        assertEquals("Can't find the top" to "Tilt the phone toward the top",
            StatusCopyBuilder.tapHint(MeasureUiState(phase = TrackingPhase.SEARCHING, mode = MeasureMode.HEIGHT, draftSize = 1)))
        assertEquals("Move more slowly", StatusCopyBuilder.tapHint(MeasureUiState(phase = TrackingPhase.LIMITED, limitReason = LimitReason.MOTION)).first)
    }
}
