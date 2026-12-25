package com.example.measureapp.engine.snap

import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.PointId
import kotlin.math.max
import kotlin.math.sqrt

enum class LockKind { CLOSE, POINT, CORNER, EDGE, ALIGN }

/** Snap target classes in priority order (spec §7.4). */
enum class TargetKind(val lockKind: LockKind, val radiusDp: Float, val capMeters: Float, val isLine: Boolean) {
    CLOSE(LockKind.CLOSE, 28f, 0.08f, false),
    VERTEX(LockKind.POINT, 24f, 0.06f, false),
    CORNER(LockKind.CORNER, 24f, 0.06f, false),
    SEGMENT(LockKind.POINT, 16f, 0.04f, true),
    EDGE(LockKind.EDGE, 16f, 0.04f, true),
    /** Parallel or perpendicular to an existing line; produced by [AlignSnapper], never a listed target. */
    ALIGN(LockKind.ALIGN, 0f, 0f, false),
}

class Lock(
    val kind: LockKind,
    val target: TargetKind,
    val key: Long,
    val position: Vec3,
    val pointId: PointId?,
    val guideStart: Vec3? = null,
    val guideEnd: Vec3? = null,
    /** The target stands in front of the surface hit (or there is none): anchor it in free space. */
    val free: Boolean = false,
    /** An object's edge or corner standing in front of what is behind it. */
    val raised: Boolean = false,
) {
    /** The same lock at another distance along the line of sight; it then stands free of the surface hit. */
    fun at(p: Vec3) = Lock(kind, target, key, p, pointId, guideStart, guideEnd, free = true, raised = raised)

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
 * higher-priority target qualifies or one of its own kind is clearly nearer. Allocates only Locks.
 *
 * The world cap is measured from the surface hit, which is wrong at a silhouette: the hit is then
 * on the background, far behind the edge the user points at. So raised edges and corners, and the
 * user's own points, may also lock when they lie in front of the hit. The cap then limits the
 * distance from the aim ray, so only the difference in depth is ignored, never a sideways one.
 */
class SnapResolver(private val density: Float, private val hysteresis: Float = 1.5f) {
    private val aimPx = FloatArray(2)
    private val hitPx = FloatArray(2)
    private val targetPx = FloatArray(2)
    private val ray = FloatArray(6)
    private var hasRay = false
    private var hitDepth = 0f
    private var lastDistance = 0f

    // Best candidate of the current search.
    private var px = 0f
    private var py = 0f
    private var pz = 0f

    fun resolve(hit: Vec3?, targets: SnapTargets, projector: ScreenProjector, previous: Lock?, edgesEnabled: Boolean): Lock? {
        if (hit != null && !projector.project(hit, hitPx)) return null
        aimPx[0] = projector.width / 2f
        aimPx[1] = projector.height / 2f
        hasRay = projector.unproject(aimPx[0], aimPx[1], ray)
        hitDepth = if (hit != null) projector.depthOf(hit) else NO_HIT_REACH_METERS
        for (kind in ORDER) {
            if (!edgesEnabled && (kind == TargetKind.CORNER || kind == TargetKind.EDGE)) continue
            // Spec §7.4: the lock persists out to hysteresis × radius. A higher-priority kind (an
            // earlier one in ORDER) may take it; a target of the same kind only when it is clearly
            // nearer. Any nearer one used to, which flickered; none could, which held on to a
            // display's corner while the user aimed at the lid's, 1 cm away.
            var held: Lock? = null
            var heldDistance = 0f
            if (previous != null && previous.target == kind) {
                held = best(kind, hit, targets, projector, hysteresis, previous.key)
                heldDistance = lastDistance
            }
            val nearest = best(kind, hit, targets, projector, 1f, NO_KEY)
            if (held != null && (nearest == null || lastDistance > heldDistance - SWITCH_MARGIN_DP * density)) return held
            if (nearest != null) return nearest
        }
        return null
    }

    private fun best(
        kind: TargetKind,
        hit: Vec3?,
        targets: SnapTargets,
        projector: ScreenProjector,
        scale: Float,
        onlyKey: Long,
    ): Lock? {
        val radius = kind.radiusDp * density * scale
        val cap = kind.capMeters * scale
        var bestIndex = -1
        var bestDistance = Float.MAX_VALUE
        var bestFree = false
        var bx = 0f
        var by = 0f
        var bz = 0f
        for (i in 0 until targets.count) {
            if (targets.kindAt(i) != kind) continue
            if (onlyKey != NO_KEY && targets.keyAt(i) != onlyKey) continue
            var free = false
            var d = if (hit != null) distanceFromHit(targets, i, kind, hit, cap, projector) else NONE
            if (d == NONE) {
                // Own points may be aimed at against the background; own lines would grab too much.
                val mayFloat = kind == TargetKind.CLOSE || kind == TargetKind.VERTEX || targets.raisedAt(i)
                if (!hasRay || !mayFloat) continue
                d = distanceFromRay(targets, i, cap, projector)
                free = true
            }
            val reach = if (free) max(radius, FREE_RADIUS_DP * density * scale) else radius
            if (d != NONE && d <= reach && d < bestDistance) {
                bestDistance = d
                bestIndex = i
                bestFree = free
                bx = px; by = py; bz = pz
            }
        }
        if (bestIndex < 0) return null
        lastDistance = bestDistance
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
            free = bestFree,
            raised = targets.raisedAt(bestIndex),
        )
    }

    /** Pixels from the hit to the nearest point of target [i], or [NONE] when beyond [cap] metres. */
    private fun distanceFromHit(targets: SnapTargets, i: Int, kind: TargetKind, hit: Vec3, cap: Float, projector: ScreenProjector): Float {
        px = targets.coord(i, 0); py = targets.coord(i, 1); pz = targets.coord(i, 2)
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
        if (dx * dx + dy * dy + dz * dz > cap * cap) return NONE
        return pixelsFrom(hitPx, projector)
    }

    /** Pixels from the aim to where target [i] passes closest to the aim ray, if in front of the hit. */
    private fun distanceFromRay(targets: SnapTargets, i: Int, cap: Float, projector: ScreenProjector): Float {
        px = targets.coord(i, 0); py = targets.coord(i, 1); pz = targets.coord(i, 2)
        val ex = targets.coord(i, 3) - px
        val ey = targets.coord(i, 4) - py
        val ez = targets.coord(i, 5) - pz
        val wx = px - ray[0]
        val wy = py - ray[1]
        val wz = pz - ray[2]
        val b = ray[3] * ex + ray[4] * ey + ray[5] * ez
        val c = ex * ex + ey * ey + ez * ez
        val denom = c - b * b
        if (denom > 1e-10f) {
            val t = ((b * (ray[3] * wx + ray[4] * wy + ray[5] * wz) - (ex * wx + ey * wy + ez * wz)) / denom).coerceIn(0f, 1f)
            px += ex * t; py += ey * t; pz += ez * t
        }
        val depth = projector.depthOf(px, py, pz)
        if (depth < MIN_DEPTH_METERS || depth > hitDepth + cap) return NONE
        val qx = px - ray[0]
        val qy = py - ray[1]
        val qz = pz - ray[2]
        val s = qx * ray[3] + qy * ray[4] + qz * ray[5]
        if (qx * qx + qy * qy + qz * qz - s * s > cap * cap) return NONE
        return pixelsFrom(aimPx, projector)
    }

    /** Debug: the raised edge nearest the aim as out[0] = dp from the aim, out[1] = its depth in metres. */
    fun nearestRaisedEdge(targets: SnapTargets, projector: ScreenProjector, out: FloatArray): Boolean {
        aimPx[0] = projector.width / 2f
        aimPx[1] = projector.height / 2f
        if (!projector.unproject(aimPx[0], aimPx[1], ray)) return false
        hitDepth = NONE
        out[0] = NONE
        for (i in 0 until targets.count) {
            if (targets.kindAt(i) != TargetKind.EDGE || !targets.raisedAt(i)) continue
            val d = distanceFromRay(targets, i, NONE, projector) / density
            if (d < out[0]) {
                out[0] = d
                out[1] = projector.depthOf(px, py, pz)
            }
        }
        return out[0] != NONE
    }

    private fun pixelsFrom(origin: FloatArray, projector: ScreenProjector): Float {
        if (!projector.project(px, py, pz, targetPx)) return NONE
        val sx = targetPx[0] - origin[0]
        val sy = targetPx[1] - origin[1]
        return sqrt(sx * sx + sy * sy)
    }

    private companion object {
        val ORDER = TargetKind.entries.toTypedArray()
        const val NO_KEY = Long.MIN_VALUE
        const val NONE = Float.POSITIVE_INFINITY
        const val MIN_DEPTH_METERS = 0.1f
        const val SWITCH_MARGIN_DP = 8f
        /** People aim just past a silhouette (about 13 dp on 2026-12-25), so its reach is wider. */
        const val FREE_RADIUS_DP = 28f
        const val NO_HIT_REACH_METERS = 5f
    }
}
