package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Geometry
import com.example.measureapp.engine.math.Vec3
import kotlin.math.abs

enum class MeasureMode { LINE, HEIGHT, AREA }

@JvmInline
value class PointId(val value: Long)

class SessionPoint internal constructor(val id: PointId, position: Vec3, val normal: Vec3) {
    var position: Vec3 = position
        internal set
}

sealed interface Measurement {
    val id: Long
    val pointIds: List<PointId>
}

data class LineMeasurement(override val id: Long, val start: PointId, val end: PointId) : Measurement {
    override val pointIds: List<PointId> get() = listOf(start, end)
}

data class HeightMeasurement(override val id: Long, val base: PointId, val top: PointId) : Measurement {
    override val pointIds: List<PointId> get() = listOf(base, top)
}

data class AreaMeasurement(override val id: Long, val corners: List<PointId>) : Measurement {
    override val pointIds: List<PointId> get() = corners
}

sealed interface SessionEvent {
    data class PointAdded(val id: PointId) : SessionEvent
    data class PointRemoved(val id: PointId) : SessionEvent
    data class Completed(val measurement: Measurement) : SessionEvent
    data class Reopened(val measurement: Measurement) : SessionEvent
    data object Cleared : SessionEvent
    data object Rejected : SessionEvent
}

data class LivePreview(val mode: MeasureMode, val value: Float, val perimeter: Float? = null)

/**
 * The measuring state machine (spec §5). Owns points, finished measurements and the draft being
 * drawn; knows nothing about ARCore. Callers turn [SessionEvent]s into anchors, haptics and
 * persistence.
 */
class MeasurementSession {

    var mode: MeasureMode = MeasureMode.LINE
        private set

    private val points = LinkedHashMap<PointId, SessionPoint>()
    private val completed = ArrayList<Measurement>()
    private val draftIds = ArrayList<PointId>()
    private var nextMeasurementId = 1L

    val measurements: List<Measurement> get() = completed
    val draft: List<PointId> get() = draftIds

    var liveEnd: Vec3? = null
        private set

    val hasContent: Boolean get() = completed.isNotEmpty() || draftIds.isNotEmpty()

    fun point(id: PointId): SessionPoint? = points[id]
    fun position(id: PointId): Vec3? = points[id]?.position
    fun allPoints(): Collection<SessionPoint> = points.values

    fun updatePosition(id: PointId, position: Vec3) {
        points[id]?.position = position
    }

    fun updateLive(end: Vec3?) {
        liveEnd = end
    }

    /** The first corner of an open area, once closing would make a valid polygon. */
    fun closeCandidate(): PointId? =
        if (mode == MeasureMode.AREA && draftIds.size >= 3) draftIds.first() else null

    fun setMode(newMode: MeasureMode): List<SessionEvent> {
        if (newMode == mode) return emptyList()
        val events = if (mode == MeasureMode.AREA && draftIds.size >= 3) completeDraft() else discardDraft()
        mode = newMode
        liveEnd = null
        return events
    }

    fun placeNew(id: PointId, position: Vec3, normal: Vec3): List<SessionEvent> {
        require(!points.containsKey(id)) { "Point ${id.value} already exists" }
        if (tooCloseToLast(position)) return listOf(SessionEvent.Rejected)
        points[id] = SessionPoint(id, position, normal)
        draftIds += id
        return listOf<SessionEvent>(SessionEvent.PointAdded(id)) + completeIfReady()
    }

    fun placeExisting(id: PointId): List<SessionEvent> {
        val p = points[id] ?: return listOf(SessionEvent.Rejected)
        if (mode == MeasureMode.AREA && draftIds.size >= 3 && id == draftIds.first()) return completeDraft()
        if (id in draftIds || tooCloseToLast(p.position)) return listOf(SessionEvent.Rejected)
        draftIds += id
        return completeIfReady()
    }

    fun closeArea(): List<SessionEvent> =
        if (mode == MeasureMode.AREA && draftIds.size >= 3) completeDraft() else emptyList()

    /** Adds a detected rectangle as one finished Area (spec §5). Only when nothing is being drawn. */
    fun addRectangle(corners: List<Pair<PointId, Vec3>>, normal: Vec3): List<SessionEvent> {
        if (corners.size != 4 || draftIds.isNotEmpty()) return listOf(SessionEvent.Rejected)
        val events = ArrayList<SessionEvent>(5)
        for ((id, p) in corners) {
            require(!points.containsKey(id)) { "Point ${id.value} already exists" }
            points[id] = SessionPoint(id, p, normal)
            events += SessionEvent.PointAdded(id)
        }
        val m = AreaMeasurement(nextMeasurementId++, corners.map { it.first })
        completed += m
        events += SessionEvent.Completed(m)
        return events
    }

    fun undo(): List<SessionEvent> {
        if (draftIds.isNotEmpty()) {
            return releaseIfUnreferenced(draftIds.removeAt(draftIds.lastIndex))
        }
        val last = completed.removeLastOrNull() ?: return emptyList()
        val events = ArrayList<SessionEvent>()
        events += SessionEvent.Reopened(last)
        liveEnd = null
        when (last) {
            is LineMeasurement -> {
                mode = MeasureMode.LINE
                draftIds += last.start
                events += releaseIfUnreferenced(last.end)
            }
            is HeightMeasurement -> {
                mode = MeasureMode.HEIGHT
                draftIds += last.base
                events += releaseIfUnreferenced(last.top)
            }
            is AreaMeasurement -> {
                mode = MeasureMode.AREA
                draftIds += last.corners
            }
        }
        return events
    }

    fun clear(): List<SessionEvent> {
        val events = ArrayList<SessionEvent>(points.size + 1)
        for (id in points.keys) events += SessionEvent.PointRemoved(id)
        points.clear()
        completed.clear()
        draftIds.clear()
        liveEnd = null
        events += SessionEvent.Cleared
        return events
    }

    fun valueOf(m: Measurement): Float = when (m) {
        is LineMeasurement -> pos(m.start).distanceTo(pos(m.end))
        is HeightMeasurement -> abs(pos(m.top).y - pos(m.base).y)
        is AreaMeasurement -> Geometry.polygonArea(m.corners.map(::pos))
    }

    fun perimeterOf(m: AreaMeasurement): Float = Geometry.perimeter(m.corners.map(::pos), closed = true)

    fun livePreview(): LivePreview? {
        val end = liveEnd ?: return null
        if (draftIds.isEmpty()) return null
        val placed = draftIds.map(::pos)
        return when (mode) {
            MeasureMode.LINE -> LivePreview(MeasureMode.LINE, placed.last().distanceTo(end))
            MeasureMode.HEIGHT -> LivePreview(MeasureMode.HEIGHT, abs(end.y - placed.first().y))
            MeasureMode.AREA ->
                if (placed.size < 2) {
                    LivePreview(MeasureMode.AREA, 0f, placed.last().distanceTo(end))
                } else {
                    val polygon = placed + end
                    LivePreview(MeasureMode.AREA, Geometry.polygonArea(polygon), Geometry.perimeter(polygon, closed = true))
                }
        }
    }

    private fun tooCloseToLast(p: Vec3): Boolean {
        val last = draftIds.lastOrNull()?.let { points[it]?.position } ?: return false
        return last.distanceTo(p) < MIN_SEGMENT_METERS
    }

    private fun completeIfReady(): List<SessionEvent> = when (mode) {
        MeasureMode.LINE, MeasureMode.HEIGHT -> if (draftIds.size == 2) completeDraft() else emptyList()
        MeasureMode.AREA -> emptyList()
    }

    private fun completeDraft(): List<SessionEvent> {
        val id = nextMeasurementId++
        val m = when (mode) {
            MeasureMode.LINE -> LineMeasurement(id, draftIds[0], draftIds[1])
            MeasureMode.HEIGHT -> HeightMeasurement(id, draftIds[0], draftIds[1])
            MeasureMode.AREA -> AreaMeasurement(id, draftIds.toList())
        }
        completed += m
        draftIds.clear()
        liveEnd = null
        return listOf(SessionEvent.Completed(m))
    }

    private fun discardDraft(): List<SessionEvent> {
        val events = ArrayList<SessionEvent>()
        while (draftIds.isNotEmpty()) events += releaseIfUnreferenced(draftIds.removeAt(draftIds.lastIndex))
        return events
    }

    private fun releaseIfUnreferenced(id: PointId): List<SessionEvent> {
        if (id in draftIds || completed.any { id in it.pointIds }) return emptyList()
        points.remove(id)
        return listOf(SessionEvent.PointRemoved(id))
    }

    private fun pos(id: PointId): Vec3 = points.getValue(id).position

    companion object {
        const val MIN_SEGMENT_METERS = 0.002f
    }
}
