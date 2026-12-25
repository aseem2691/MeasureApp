package com.example.measureapp.ui.measure

import com.example.measureapp.ar.LimitReason
import com.example.measureapp.ar.TrackingPhase
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.snap.LockKind

/** What the status capsule says: an instruction (title + caption) or a live readout. */
data class StatusCopy(
    val title: String,
    val caption: String?,
    val readoutValue: String?,
    val readoutUnit: String?,
) {
    val isReadout: Boolean get() = readoutValue != null
}

/** ML Kit's coarse object classes are not names a person would say, except these two. */
fun detectedName(category: String): String = if (category == "Food" || category == "Plant") category else "Object"

/** Copy rules for the status capsule (spec §4, §10). Pure, so it is unit-tested. */
object StatusCopyBuilder {
    fun build(state: MeasureUiState): StatusCopy {
        val idle = state.draftSize == 0 && state.lock == null && !state.rectangleOffer
        if (idle && state.detectedObject != null && (state.phase == TrackingPhase.READY || state.phase == TrackingPhase.SEARCHING)) {
            return StatusCopy("${state.detectedObject} detected", null, null, null)
        }
        return byPhase(state)
    }

    /** Why a tap on the shutter placed nothing (spec §10: error haptic plus a hint). */
    fun tapHint(state: MeasureUiState): Pair<String, String> = when (state.phase) {
        TrackingPhase.STARTING -> "Still finding surfaces" to "Sweep slowly across a table or the floor"
        TrackingPhase.LIMITED -> byPhase(state).let { it.title to (it.caption ?: "") }
        TrackingPhase.SEARCHING, TrackingPhase.READY ->
            if (state.mode == MeasureMode.HEIGHT && state.draftSize == 1) "Can't find the top" to "Tilt the phone toward the top"
            else "No surface here" to "Aim at a table, the floor or a wall"
    }

    private fun byPhase(state: MeasureUiState): StatusCopy = when (state.phase) {
        TrackingPhase.STARTING -> StatusCopy("Finding surfaces", "Point at a table or the floor", null, null)
        TrackingPhase.LIMITED -> when (state.limitReason) {
            LimitReason.MOTION -> StatusCopy("Move more slowly", "Tracking catches up in a moment", null, null)
            LimitReason.LIGHT -> StatusCopy("More light needed", "Turn on a light or move somewhere brighter", null, null)
            LimitReason.FEATURES -> StatusCopy("Point at something with more detail", "Plain walls and glossy surfaces are hard to track", null, null)
            LimitReason.OTHER, null -> StatusCopy("Tracking limited", "Hold steady for a moment", null, null)
        }
        TrackingPhase.SEARCHING -> StatusCopy("Aim at a surface", "Move closer or sweep slowly", null, null)
        TrackingPhase.READY -> ready(state)
    }

    private fun ready(state: MeasureUiState): StatusCopy {
        if (state.rectangleOffer && state.draftSize == 0) {
            return StatusCopy("Rectangle found", "Tap + to add all four sides", null, null)
        }
        val readout = state.readout
        if (state.draftSize > 0 && readout != null) {
            return StatusCopy(readout.value + " " + readout.unit, drawingCaption(state), readout.value, readout.unit)
        }
        return when (state.lock) {
            LockKind.CORNER -> StatusCopy("Corner locked", "Tap + to place", null, null)
            LockKind.EDGE -> StatusCopy("Edge locked", "Tap + to place on the edge", null, null)
            LockKind.POINT -> StatusCopy("Point locked", "Tap + to start from here", null, null)
            LockKind.CLOSE, LockKind.ALIGN, null -> when (state.mode) {
                MeasureMode.LINE ->
                    if (state.hasContent) StatusCopy("Aim at the next point", null, null, null)
                    else StatusCopy("Aim at a starting point", "Tap + to place", null, null)
                MeasureMode.HEIGHT -> StatusCopy("Aim at the base", "Tap + where it meets the floor or table", null, null)
                MeasureMode.AREA -> StatusCopy("Aim at the first corner", "Tap + on each corner", null, null)
            }
        }
    }

    private fun drawingCaption(state: MeasureUiState): String = when (state.mode) {
        MeasureMode.LINE -> when (state.lock) {
            LockKind.CORNER -> "Corner locked · tap + to finish"
            LockKind.EDGE -> "Edge locked · tap + to finish"
            LockKind.POINT -> "Point locked · tap + to finish"
            LockKind.ALIGN -> "Aligned · tap + to finish"
            else -> "Tap + to finish"
        }
        MeasureMode.HEIGHT -> "Height above the base · tap + to finish"
        MeasureMode.AREA -> {
            val perimeter = state.perimeter?.let { "Perimeter $it" } ?: "Add corners"
            if (state.lock == LockKind.CLOSE) "$perimeter · tap + to close" else if (state.perimeter != null) "$perimeter · add corners" else perimeter
        }
    }
}
