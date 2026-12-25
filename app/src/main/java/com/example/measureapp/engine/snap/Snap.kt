package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.PointId
import kotlin.math.sqrt

enum class LockKind { CLOSE, POINT, CORNER, EDGE }

/** Snap target classes in priority order (spec §7.4). */
enum class TargetKind(val lockKind: LockKind, val radiusDp: Float, val capMeters: Float, val isLine: Boolean) {
    CLOSE(LockKind.CLOSE, 28f, 0.08f, false),
    VERTEX(LockKind.POINT, 24f, 0.06f, false),
    CORNER(LockKind.CORNER, 24f, 0.06f, false),
    SEGMENT(LockKind.POINT, 16f, 0.04f, true),
    EDGE(LockKind.EDGE, 16f, 0.04f, true),
}

class Lock(
    val kind: LockKind,
    val target: TargetKind,
    val key: Long,
    val position: Vec3,
    val pointId: PointId?,
    val guideStart: Vec3? = null,
    val guideEnd: Vec3? = null,
) {
    fun sameTargetAs(other: Lock?): Boolean = other != null && other.target == target && other.key == key
}

/** Snap candidates for one frame; storage is reused across frames. */
class SnapTargets(private val capacity: Int = 256) {
    private val kinds = arrayOfNulls<TargetKind>(capacity)
    private val keys = LongArray(capacity)
    private val coords = FloatArray(capacity * 6)
    private val raised = BooleanArray(capacity)

    var count = 0
        private set

    fun clear() {
        count = 0
    }

    fun addClose(id: PointId, p: Vec3) = add(TargetKind.CLOSE, id.value, p, p)
    fun addVertex(id: PointId, p: Vec3) = add(TargetKind.VERTEX, id.value, p, p)
    fun addSegment(key: Long, a: Vec3, b: Vec3) = add(TargetKind.SEGMENT, key, a, b)
    fun addCorner(key: Long, p: Vec3) = addCorner(key, p.x, p.y, p.z)
    fun addEdge(key: Long, a: Vec3, b: Vec3) = addEdge(key, a.x, a.y, a.z, b.x, b.y, b.z)

    /** [raised]: the edge or corner stands in front of what is behind it (an object's silhouette). */
    fun addCorner(key: Long, x: Float, y: Float, z: Float, raised: Boolean = false) =
        addRaw(TargetKind.CORNER, key, x, y, z, x, y, z, raised)

    fun addEdge(key: Long, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, raised: Boolean = false) =
        addRaw(TargetKind.EDGE, key, ax, ay, az, bx, by, bz, raised)

    private fun addRaw(
        kind: TargetKind, key: Long, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, raisedEdge: Boolean,
    ) {
        if (count >= capacity) return
        raised[count] = raisedEdge
        val o = count * 6
        coords[o] = ax; coords[o + 1] = ay; coords[o + 2] = az
        coords[o + 3] = bx; coords[o + 4] = by; coords[o + 5] = bz
        kinds[count] = kind
        keys[count] = key
        count++
    }

    fun kindAt(i: Int): TargetKind = kinds[i]!!
    fun keyAt(i: Int): Long = keys[i]
    fun raisedAt(i: Int): Boolean = raised[i]

    /** c = 0..2 → start x,y,z; 3..5 → end x,y,z (points repeat the start). */
    fun coord(i: Int, c: Int): Float = coords[i * 6 + c]

    private fun add(kind: TargetKind, key: Long, a: Vec3, b: Vec3) = addRaw(kind, key, a.x, a.y, a.z, b.x, b.y, b.z, false)
}

/**
 * Picks the lock for this frame (spec §7.4): targets are compared in screen space with a world
 * distance cap, by priority. A previous lock survives out to [hysteresis] × its radius unless a
 * higher-priority target qualifies. Allocates only the returned Lock.
 */
class SnapResolver(private val density: Float, private val hysteresis: Float = 1.5f) {
    private val hitPx = FloatArray(2)
    private val targetPx = FloatArray(2)

    fun resolve(hit: Vec3, targets: SnapTargets, projector: ScreenProjector, previous: Lock?, edgesEnabled: Boolean): Lock? {
        if (!projector.project(hit, hitPx)) return null
        for (kind in ORDER) {
            if (!edgesEnabled && (kind == TargetKind.CORNER || kind == TargetKind.EDGE)) continue
            // Spec §7.4: the lock persists out to hysteresis × radius; only a higher-priority kind
            // (an earlier one in ORDER) may take it — never a nearer target of the same kind.
            if (previous != null && previous.target == kind) {
                best(kind, hit, targets, projector, hysteresis, previous.key)?.let { return it }
            }
            best(kind, hit, targets, projector, 1f, NO_KEY)?.let { return it }
        }
        return null
    }

    private fun best(
        kind: TargetKind,
        hit: Vec3,
        targets: SnapTargets,
        projector: ScreenProjector,
        scale: Float,
        onlyKey: Long,
    ): Lock? {
        val radius = kind.radiusDp * density * scale
        val cap = kind.capMeters * scale
        var bestIndex = -1
        var bestDistance = Float.MAX_VALUE
        var bx = 0f
        var by = 0f
        var bz = 0f
        for (i in 0 until targets.count) {
            if (targets.kindAt(i) != kind) continue
            if (onlyKey != NO_KEY && targets.keyAt(i) != onlyKey) continue
            var px = targets.coord(i, 0)
            var py = targets.coord(i, 1)
            var pz = targets.coord(i, 2)
            if (kind.isLine) {
                val ex = targets.coord(i, 3) - px
                val ey = targets.coord(i, 4) - py
                val ez = targets.coord(i, 5) - pz
                val lenSq = ex * ex + ey * ey + ez * ez
                if (lenSq > 1e-12f) {
                    val t = (((hit.x - px) * ex + (hit.y - py) * ey + (hit.z - pz) * ez) / lenSq).coerceIn(0f, 1f)
                    px += ex * t; py += ey * t; pz += ez * t
                }
            }
            val dx = px - hit.x
            val dy = py - hit.y
            val dz = pz - hit.z
            if (dx * dx + dy * dy + dz * dz > cap * cap) continue
            if (!projector.project(px, py, pz, targetPx)) continue
            val sx = targetPx[0] - hitPx[0]
            val sy = targetPx[1] - hitPx[1]
            val d = sqrt(sx * sx + sy * sy)
            if (d <= radius && d < bestDistance) {
                bestDistance = d
                bestIndex = i
                bx = px; by = py; bz = pz
            }
        }
        if (bestIndex < 0) return null
        val key = targets.keyAt(bestIndex)
        val pointId = if (kind == TargetKind.CLOSE || kind == TargetKind.VERTEX) PointId(key) else null
        val isEdge = kind == TargetKind.EDGE
        return Lock(
            kind = kind.lockKind,
            target = kind,
            key = key,
            position = Vec3(bx, by, bz),
            pointId = pointId,
            guideStart = if (isEdge) Vec3(targets.coord(bestIndex, 0), targets.coord(bestIndex, 1), targets.coord(bestIndex, 2)) else null,
            guideEnd = if (isEdge) Vec3(targets.coord(bestIndex, 3), targets.coord(bestIndex, 4), targets.coord(bestIndex, 5)) else null,
        )
    }

    private companion object {
        val ORDER = TargetKind.entries.toTypedArray()
        const val NO_KEY = Long.MIN_VALUE
    }
}
