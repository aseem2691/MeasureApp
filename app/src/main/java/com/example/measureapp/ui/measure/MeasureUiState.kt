package com.example.measureapp.ui.measure

import com.example.measureapp.ar.LimitReason
import com.example.measureapp.ar.TrackingPhase
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.snap.LockKind

enum class ToolMode { LINE, HEIGHT, AREA, LEVEL }

enum class Overlay { NONE, HISTORY, SETTINGS, LEVEL }

data class Readout(val value: String, val unit: String)

/** [hint] toasts explain why nothing happened (info icon) instead of confirming (check icon). */
data class ToastMessage(val id: Long, val title: String, val subtitle: String?, val hint: Boolean = false)

data class SuggestionUi(val text: String, val tappable: Boolean)

data class MeasureUiState(
    val mode: MeasureMode = MeasureMode.LINE,
    val overlay: Overlay = Overlay.NONE,
    val phase: TrackingPhase = TrackingPhase.STARTING,
    val limitReason: LimitReason? = null,
    val lock: LockKind? = null,
    val draftSize: Int = 0,
    val readout: Readout? = null,
    val perimeter: String? = null,
    val hasContent: Boolean = false,
    val shutterEnabled: Boolean = false,
    val shutterLocked: Boolean = false,
    val showDone: Boolean = false,
    val toast: ToastMessage? = null,
    val suggestion: SuggestionUi? = null,
    val rectangleOffer: Boolean = false,
    /** What the object detector sees while idle ("Object", "Plant"), for the status capsule. */
    val detectedObject: String? = null,
    /** The AR session failed (spec §10): show "Restart AR". */
    val sessionFailed: Boolean = false,
    /** Bumped by Restart AR; the AR view is keyed on it, so a new value remounts it. */
    val arGeneration: Int = 0,
) {
    val toolMode: ToolMode
        get() = if (overlay == Overlay.LEVEL) ToolMode.LEVEL else when (mode) {
            MeasureMode.LINE -> ToolMode.LINE
            MeasureMode.HEIGHT -> ToolMode.HEIGHT
            MeasureMode.AREA -> ToolMode.AREA
        }

    val showCoach: Boolean get() = phase == TrackingPhase.STARTING
}

fun ToolMode.toMeasureMode(): MeasureMode? = when (this) {
    ToolMode.LINE -> MeasureMode.LINE
    ToolMode.HEIGHT -> MeasureMode.HEIGHT
    ToolMode.AREA -> MeasureMode.AREA
    ToolMode.LEVEL -> null
}
