package com.example.measureapp.ar.ml

import android.content.Context
import android.media.Image
import com.example.measureapp.engine.perception.PerformanceLevel
import com.google.ar.core.Anchor
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import kotlin.math.sqrt

/**
 * Turns ML detections into one-tap suggestions using trusted plane geometry (spec §6.9):
 * an object's width from where its box meets the surface, and a person's height from the floor
 * under their feet to their nose (+12 cm to the crown). Person wins when both are present.
 */
class SmartSuggestions(context: Context) : AutoCloseable {

    sealed interface Suggestion {
        data class ObjectWidth(val widthMeters: Float, val category: String) : Suggestion
        data class PersonHeight(val heightMeters: Float, val stable: Boolean) : Suggestion
    }

    private val ml = MlCoordinator(context)

    var personEnabled: Boolean
        get() = ml.personEnabled
        set(value) {
            ml.personEnabled = value
            if (!value) clearPerson()
        }

    var objectsEnabled: Boolean
        get() = ml.objectsEnabled
        set(value) {
            ml.objectsEnabled = value
            if (!value) clearObject()
        }

    var suggestion: Suggestion? = null
        private set

    /** View-px box of the suggested object: left, top, right, bottom. */
    val objectBox = FloatArray(4)
    var hasObjectBox = false
        private set

    /** World footprint of the suggested width: two points where the box meets the surface. */
    val objectFootprint = FloatArray(6)
    val hasFootprint: Boolean get() = objectPose1 != null

    /** View-px person indicator: head x/y, feet x/y. */
    val person = FloatArray(4)
    var hasPerson = false
        private set
    var personHeight = 0f
        private set
    var personStable = false
        private set

    private val landmarks = FloatArray(4)
    private val view = FloatArray(4)
    private val heights = ArrayDeque<Float>()
    private val widths = ArrayDeque<Float>()
    private var objectPlane: Plane? = null
    private var objectPose1: Pose? = null
    private var objectPose2: Pose? = null
    private var objectWidth = 0f

    fun consumer(frameIndex: Long, level: PerformanceLevel, session: Session): ((Image) -> Unit)? =
        ml.consumer(frameIndex, level, session)

    fun requestLabel(onResult: (String?) -> Unit) = ml.requestLabel(onResult)

    val labelPending: Boolean get() = ml.labelPending

    fun update(frame: Frame, lineIdle: Boolean, nowMs: Long) {
        updatePerson(frame, nowMs)
        updateObject(frame, lineIdle, nowMs)
        suggestion = when {
            hasPerson -> Suggestion.PersonHeight(personHeight, personStable)
            hasObjectBox && objectPose1 != null -> Suggestion.ObjectWidth(objectWidth, ml.objects.category)
            else -> null
        }
    }

    /** Anchors for the suggested footprint line, on the plane the object stands on. */
    fun objectAnchors(): Pair<Anchor, Anchor>? {
        val plane = objectPlane ?: return null
        val p1 = objectPose1 ?: return null
        val p2 = objectPose2 ?: return null
        return runCatching { plane.createAnchor(p1) to plane.createAnchor(p2) }.getOrNull()
    }

    fun clear() {
        clearPerson()
        clearObject()
        ml.reset()
        suggestion = null
    }

    override fun close() = ml.close()

    private fun updatePerson(frame: Frame, nowMs: Long) {
        if (!ml.personEnabled || !ml.person.latest(nowMs, landmarks)) {
            clearPerson()
            return
        }
        try {
            frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, landmarks, Coordinates2d.VIEW, view)
        } catch (e: Exception) {
            clearPerson()
            return
        }
        val floorY = upwardPlaneHit(frame, view[2], view[3])?.hitPose?.ty()
        val noseY = bodyHit(frame, view[0], view[1])?.hitPose?.ty()
        if (floorY == null || noseY == null) {
            clearPerson()
            return
        }
        val raw = noseY - floorY + NOSE_TO_CROWN_METERS
        if (raw < MIN_PERSON_METERS || raw > MAX_PERSON_METERS) {
            clearPerson()
            return
        }
        heights.addLast(raw)
        while (heights.size > PERSON_WINDOW) heights.removeFirst()
        val sorted = heights.sorted()
        personHeight = sorted[sorted.size / 2]
        personStable = heights.size >= PERSON_WINDOW && sorted.last() - sorted.first() < PERSON_STABLE_RANGE
        person[0] = view[0]
        person[1] = view[1] - (view[3] - view[1]) * 0.08f
        person[2] = view[2]
        person[3] = view[3]
        hasPerson = true
    }

    private fun updateObject(frame: Frame, lineIdle: Boolean, nowMs: Long) {
        if (!lineIdle || !ml.objectsEnabled || !ml.objects.trackedBox(frame, nowMs, objectBox)) {
            clearObject()
            return
        }
        hasObjectBox = true
        val left = upwardPlaneHit(frame, objectBox[0], objectBox[3])
        val right = upwardPlaneHit(frame, objectBox[2], objectBox[3])
        if (left == null || right == null || left.trackable != right.trackable) {
            objectPose1 = null
            widths.clear()
            return
        }
        val w = distance(left.hitPose, right.hitPose)
        if (w < MIN_OBJECT_METERS || w > MAX_OBJECT_METERS) {
            objectPose1 = null
            widths.clear()
            return
        }
        widths.addLast(w)
        while (widths.size > OBJECT_WINDOW) widths.removeFirst()
        if (widths.size < OBJECT_MIN_SAMPLES) return
        val sorted = widths.sorted()
        if (sorted.last() - sorted.first() > OBJECT_STABLE_RANGE) return
        objectWidth = sorted[sorted.size / 2]
        objectPlane = left.trackable as Plane
        objectPose1 = left.hitPose
        objectPose2 = right.hitPose
        objectFootprint[0] = left.hitPose.tx(); objectFootprint[1] = left.hitPose.ty(); objectFootprint[2] = left.hitPose.tz()
        objectFootprint[3] = right.hitPose.tx(); objectFootprint[4] = right.hitPose.ty(); objectFootprint[5] = right.hitPose.tz()
    }

    private fun clearPerson() {
        hasPerson = false
        personStable = false
        heights.clear()
    }

    private fun clearObject() {
        hasObjectBox = false
        objectPlane = null
        objectPose1 = null
        objectPose2 = null
        widths.clear()
    }

    private fun upwardPlaneHit(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = runCatching { frame.hitTest(x, y) }.getOrNull() ?: return null
        return hits.firstOrNull { hit ->
            val t = hit.trackable
            t is Plane && t.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(hit.hitPose)
        }
    }

    private fun bodyHit(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = runCatching { frame.hitTest(x, y) }.getOrNull() ?: return null
        return hits.firstOrNull { it.trackable is DepthPoint } ?: hits.firstOrNull { it.trackable is Point }
    }

    private fun distance(a: Pose, b: Pose): Float {
        val dx = a.tx() - b.tx()
        val dy = a.ty() - b.ty()
        val dz = a.tz() - b.tz()
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val NOSE_TO_CROWN_METERS = 0.12f
        const val MIN_PERSON_METERS = 0.5f
        const val MAX_PERSON_METERS = 2.5f
        const val PERSON_WINDOW = 6
        const val PERSON_STABLE_RANGE = 0.08f
        const val MIN_OBJECT_METERS = 0.03f
        const val MAX_OBJECT_METERS = 3f
        const val OBJECT_WINDOW = 5
        const val OBJECT_MIN_SAMPLES = 4
        const val OBJECT_STABLE_RANGE = 0.03f
    }
}
