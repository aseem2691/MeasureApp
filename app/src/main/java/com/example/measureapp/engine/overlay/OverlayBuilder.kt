package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.math.Geometry
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.HeightMeasurement
import com.example.measureapp.engine.session.LineMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.Measurement
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.LockKind
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-frame inputs that are not session state. Mutated in place by the frame controller. */
class OverlayInput {
    var units = Units.METRIC
    var density = 1f
    var reticle = ReticleStyle.HIDDEN
    var aim: Vec3? = null
    var aimNormal: Vec3? = null
    var lock: Lock? = null
    var cameraPosition: Vec3 = Vec3.ZERO
    var latticeCenter: Vec3? = null
    var latticeNormal: Vec3? = null
    var latticeAlpha = 0f
    /** Confirmed rectangle offer: 4 world corners (12 floats) and its side lengths in metres. */
    var rectangle: FloatArray? = null
    var rectangleWidth = 0f
    var rectangleHeight = 0f
    /** ML object box in view px: left, top, right, bottom. */
    var objectBox: FloatArray? = null
    /** Person indicator in view px: head x, head y, feet x, feet y. */
    var person: FloatArray? = null
    var personLabel: FormattedValue? = null
    var personStable = false
    /** Display-only motion (pop progress per point); null in tests that don't need it. */
    var motion: ReticleAnimator? = null
    var nowMs = 0L
    /** Reticle size relative to the surface ring; ≤ 0 means "the style's own size". */
    var reticleScale = -1f
    /** Lock pulse progress 0..1, or -1. Drawn only on a locked reticle. */
    var pulseProgress = -1f
    /** ML label of the scene while a rectangle is offered ("Notebook"), shown under its size. */
    var rectangleName: String? = null
    /** Suggested object footprint: two world points (6 floats) where the box meets the surface. */
    var objectFootprint: FloatArray? = null
    var objectWidthLabel: FormattedValue? = null
}

/** Turns session state into one [OverlayFrame] of screen-space primitives (spec §4). */
class OverlayBuilder(private val session: MeasurementSession, private val projector: ScreenProjector) {
    private val seg = FloatArray(4)
    private val pt = FloatArray(2)
    private val pt2 = FloatArray(2)
    private val labels = LabelCache()
    private val layout = LabelLayout()

    fun build(out: OverlayFrame, input: OverlayInput) {
        out.reset(projector.width, projector.height)
        if (!projector.isReady) return
        for (m in session.measurements) drawMeasurement(out, m, input)
        drawDraft(out, input)
        if (session.draft.isEmpty()) drawRectangle(out, input)
        drawObjectBox(out, input)
        drawObjectFootprint(out, input)
        drawPerson(out, input)
        drawLattice(out, input)
        drawReticle(out, input)
        layout.resolve(out, input.density)
    }

    // ---- finished measurements ----

    private fun drawMeasurement(out: OverlayFrame, m: Measurement, input: OverlayInput) {
        when (m) {
            is LineMeasurement -> drawSegment(out, m.start, pos(m.start), m.end, pos(m.end), normalOf(m.start, m.end), input,
                LineStyle.MEASURED, LabelStyle.VALUE, labels.distance(m.id shl 8, session.valueOf(m), input.units))
            is HeightMeasurement -> {
                baseRing(out, m.base, input, done = true)
                drawSegment(out, m.base, pos(m.base), m.top, pos(m.top), null, input,
                    LineStyle.MEASURED, LabelStyle.VALUE, labels.distance(m.id shl 8, session.valueOf(m), input.units))
            }
            is AreaMeasurement -> drawArea(out, m, input)
        }
    }

    private fun drawSegment(
        out: OverlayFrame, idA: PointId?, a: Vec3, idB: PointId?, b: Vec3, normal: Vec3?, input: OverlayInput,
        lineStyle: LineStyle, labelStyle: LabelStyle, label: FormattedValue?,
    ) {
        if (projector.projectSegment(a, b, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], lineStyle)
        appendTicks(out, a, b, normal, input)
        endpoint(out, idA, a, input)
        endpoint(out, idB, b, input)
        if (label != null && projector.project((a.x + b.x) / 2f, (a.y + b.y) / 2f, (a.z + b.z) / 2f, pt)) {
            out.addLabel(label.value, label.unit, pt[0], pt[1], labelStyle)
        }
    }

    private fun drawArea(out: OverlayFrame, m: AreaMeasurement, input: OverlayInput) {
        val corners = m.corners
        fillPolygon(out, corners, null)
        val n = corners.size
        for (i in 0 until n) {
            val a = pos(corners[i])
            val b = pos(corners[(i + 1) % n])
            if (projector.projectSegment(a, b, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.MEASURED)
            sideLabel(out, (m.id shl 8) + 1 + i, a, b, input)
        }
        for (id in corners) endpoint(out, id, pos(id), input)
        val c = Geometry.centroid(corners.map(::pos))
        if (projector.project(c, pt)) {
            val f = labels.area(m.id shl 8, session.valueOf(m), input.units)
            out.addLabel(f.value, f.unit, pt[0], pt[1], LabelStyle.AREA_BADGE)
        }
    }

    // ---- the measurement being drawn ----

    private fun drawDraft(out: OverlayFrame, input: OverlayInput) {
        val draft = session.draft
        if (draft.isEmpty()) return
        // The live end follows the drawn reticle (it may still be gliding onto a lock); the
        // readout keeps the true value from the session.
        val live = session.liveEnd?.let {
            if (input.reticle == ReticleStyle.SURFACE || input.reticle == ReticleStyle.LOCKED) input.aim ?: it else it
        }
        val preview = session.livePreview()
        when (session.mode) {
            MeasureMode.LINE -> {
                val a = pos(draft[0])
                if (live != null) {
                    drawSegment(out, draft[0], a, null, live, session.point(draft[0])?.normal, input, LineStyle.LIVE, LabelStyle.LIVE_VALUE,
                        preview?.let { labels.distance(LIVE_KEY, it.value, input.units) })
                } else {
                    endpoint(out, draft[0], a, input)
                }
            }
            MeasureMode.HEIGHT -> {
                val base = pos(draft[0])
                baseRing(out, draft[0], input, done = false)
                if (live != null) {
                    drawSegment(out, draft[0], base, null, live, null, input, LineStyle.LIVE, LabelStyle.LIVE_VALUE,
                        preview?.let { labels.distance(LIVE_KEY, it.value, input.units) })
                    drawHeightMarkers(out, base, live, input)
                    if (projector.project(live, pt)) {
                        out.verticalChipVisible = true
                        out.verticalChip[0] = pt[0] + VERTICAL_CHIP_DX_DP * input.density
                        out.verticalChip[1] = pt[1] - VERTICAL_CHIP_DY_DP * input.density
                    }
                } else {
                    endpoint(out, draft[0], base, input)
                }
            }
            MeasureMode.AREA -> {
                for (i in 0 until draft.size - 1) {
                    val a = pos(draft[i])
                    val b = pos(draft[i + 1])
                    if (projector.projectSegment(a, b, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.MEASURED)
                    sideLabel(out, DRAFT_SIDE_KEY + i, a, b, input)
                }
                if (live != null) {
                    val last = pos(draft.last())
                    // Locked on the first corner: the last side is the dashed closing edge (canvas board 6).
                    val closing = input.lock?.kind == LockKind.CLOSE && draft.size >= 3
                    if (closing) {
                        if (projector.projectSegment(last, pos(draft[0]), seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.CLOSING)
                        fillPolygon(out, draft, null)
                    } else {
                        if (projector.projectSegment(last, live, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.LIVE)
                        if (draft.size >= 2) {
                            if (projector.projectSegment(live, pos(draft[0]), seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.CLOSING)
                            fillPolygon(out, draft, live)
                        }
                    }
                }
                for (id in draft) endpoint(out, id, pos(id), input)
            }
        }
    }

    private fun drawHeightMarkers(out: OverlayFrame, base: Vec3, top: Vec3, input: OverlayInput) {
        // Level bar across the live top, perpendicular to the view direction.
        val toCam = input.cameraPosition - top
        val side = (toCam cross Vec3.UP).normalized()
        val bar = side * 0.02f
        if (projector.projectSegment(top - bar, top + bar, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.LEVEL_BAR)
        val plumbLength = max(0.03f, kotlin.math.abs(top.y - base.y) * 0.4f)
        val dir = if (top.y >= base.y) 1f else -1f
        if (projector.projectSegment(top, Vec3(top.x, top.y + plumbLength * dir, top.z), seg)) {
            out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.PLUMB)
        }
    }

    // ---- shared pieces ----

    /** A placed point; a freshly placed one pops and sends out a fading ripple. */
    /** A ring lying in the surface under a height's base, constant size on screen. */
    private fun baseRing(out: OverlayFrame, id: PointId, input: OverlayInput, done: Boolean) {
        val p = pos(id)
        val ppm = projector.pixelsPerMeter(projector.depthOf(p))
        if (ppm <= 0f || !out.beginPolygon(if (done) PolygonStyle.BASE_RING_DONE else PolygonStyle.BASE_RING)) return
        val n = (session.point(id)?.normal ?: Vec3.UP).normalized()
        val u = Geometry.anyPerpendicular(n)
        val v = n cross u
        val r = BASE_RING_DP * input.density / ppm
        var ok = true
        for (k in 0 until BASE_RING_SEGMENTS) {
            val theta = (2.0 * Math.PI * k / BASE_RING_SEGMENTS).toFloat()
            val cu = cos(theta) * r
            val sv = sin(theta) * r
            if (projector.project(p.x + u.x * cu + v.x * sv, p.y + u.y * cu + v.y * sv, p.z + u.z * cu + v.z * sv, pt)) {
                out.addPolygonPoint(pt[0], pt[1])
            } else {
                ok = false
            }
        }
        out.endPolygon(keep = ok)
    }

    private fun endpoint(out: OverlayFrame, id: PointId?, p: Vec3, input: OverlayInput) {
        if (!projector.project(p, pt)) return
        val radius = ENDPOINT_RADIUS_DP * input.density
        val pop = if (id == null) -1f else input.motion?.popProgress(id.value, input.nowMs) ?: -1f
        out.addDot(pt[0], pt[1], radius * ReticleAnimator.popScale(pop), DotStyle.ENDPOINT)
        if (pop >= 0f) out.addDot(pt[0], pt[1], radius * (1f + RIPPLE_GROWTH * pop), DotStyle.RIPPLE, RIPPLE_ALPHA * (1f - pop))
    }

    private fun sideLabel(out: OverlayFrame, key: Long, a: Vec3, b: Vec3, input: OverlayInput) {
        if (!projector.project((a.x + b.x) / 2f, (a.y + b.y) / 2f, (a.z + b.z) / 2f, pt)) return
        val f = labels.distance(key, a.distanceTo(b), input.units)
        out.addLabel(f.value, f.unit, pt[0], pt[1], LabelStyle.SIDE_VALUE)
    }

    /** Fills the polygon through [ids] (+ [extra]); skipped when any corner is behind the camera. */
    private fun fillPolygon(out: OverlayFrame, ids: List<PointId>, extra: Vec3?) {
        if (!out.beginPolygon()) return
        var ok = true
        for (id in ids) {
            if (projector.project(pos(id), pt)) out.addPolygonPoint(pt[0], pt[1]) else ok = false
        }
        if (extra != null) {
            if (projector.project(extra, pt)) out.addPolygonPoint(pt[0], pt[1]) else ok = false
        }
        out.endPolygon(keep = ok)
    }

    private fun appendTicks(out: OverlayFrame, a: Vec3, b: Vec3, normal: Vec3?, input: OverlayInput) {
        val metric = input.units == Units.METRIC
        val step = if (metric) 0.01f else 0.0254f
        val majorEvery = if (metric) 5 else 6
        val length = a.distanceTo(b)
        if (length < step * 2f) return
        val dx = (b.x - a.x) / length
        val dy = (b.y - a.y) / length
        val dz = (b.z - a.z) / length
        val mx = (a.x + b.x) / 2f
        val my = (a.y + b.y) / 2f
        val mz = (a.z + b.z) / 2f
        if (!projector.project(mx, my, mz, pt) || !projector.project(mx + dx * step, my + dy * step, mz + dz * step, pt2)) return
        val spacing = hypot(pt2[0] - pt[0], pt2[1] - pt[1])
        if (spacing < MIN_TICK_SPACING_DP * input.density) return

        // Ticks lie in the measured surface, perpendicular to the line; fall back to facing the camera.
        var nx: Float; var ny: Float; var nz: Float
        if (normal != null) {
            nx = normal.x; ny = normal.y; nz = normal.z
        } else {
            nx = input.cameraPosition.x - mx; ny = input.cameraPosition.y - my; nz = input.cameraPosition.z - mz
        }
        var sx = dy * nz - dz * ny
        var sy = dz * nx - dx * nz
        var sz = dx * ny - dy * nx
        var sl = sqrt(sx * sx + sy * sy + sz * sz)
        if (sl < 1e-3f) {
            nx = input.cameraPosition.x - mx; ny = input.cameraPosition.y - my; nz = input.cameraPosition.z - mz
            sx = dy * nz - dz * ny; sy = dz * nx - dx * nz; sz = dx * ny - dy * nx
            sl = sqrt(sx * sx + sy * sy + sz * sz)
            if (sl < 1e-6f) return
        }
        sx /= sl; sy /= sl; sz /= sl
        if (projector.project(mx + sx * 0.01f, my + sy * 0.01f, mz + sz * 0.01f, pt2) && pt2[1] > pt[1]) {
            sx = -sx; sy = -sy; sz = -sz
        }

        val showNumbers = spacing * majorEvery >= MIN_NUMBER_SPACING_DP * input.density
        val count = min((length / step).toInt(), MAX_TICKS)
        for (i in 1..count) {
            val along = i * step
            if (along >= length - step * 0.25f) break
            val major = i % majorEvery == 0
            val tickLength = if (major) 0.0125f else 0.006f
            val bx = a.x + dx * along
            val by = a.y + dy * along
            val bz = a.z + dz * along
            if (projector.projectSegment(
                    bx + sx * TICK_GAP, by + sy * TICK_GAP, bz + sz * TICK_GAP,
                    bx + sx * (TICK_GAP + tickLength), by + sy * (TICK_GAP + tickLength), bz + sz * (TICK_GAP + tickLength), seg,
                )
            ) {
                out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.TICK)
            }
            if (major && showNumbers) {
                val off = TICK_GAP + tickLength + 0.008f
                if (projector.project(bx + sx * off, by + sy * off, bz + sz * off, pt)) {
                    out.addLabel(tickNumber(i), "", pt[0], pt[1], LabelStyle.TICK_NUMBER)
                }
            }
        }
    }

    private fun drawLattice(out: OverlayFrame, input: OverlayInput) {
        val alpha = input.latticeAlpha
        if (alpha <= 0.01f) return
        val c = input.latticeCenter ?: return
        val n = (input.latticeNormal ?: Vec3.UP).normalized()
        val u = Geometry.anyPerpendicular(n)
        val v = n cross u
        for (i in -LATTICE_STEPS..LATTICE_STEPS) {
            for (j in -LATTICE_STEPS..LATTICE_STEPS) {
                val a = i * LATTICE_PITCH
                val b = j * LATTICE_PITCH
                val d = sqrt(a * a + b * b)
                if (d > LATTICE_RADIUS) continue
                val x = c.x + u.x * a + v.x * b
                val y = c.y + u.y * a + v.y * b
                val z = c.z + u.z * a + v.z * b
                if (!projector.project(x, y, z, pt)) continue
                val ppm = projector.pixelsPerMeter(projector.depthOf(x, y, z))
                val radius = max(1.2f * input.density, 0.0019f * ppm)
                out.addDot(pt[0], pt[1], radius, DotStyle.LATTICE, alpha * (1f - d / LATTICE_RADIUS) * 0.85f)
            }
        }
    }

    private fun drawReticle(out: OverlayFrame, input: OverlayInput) {
        when (input.reticle) {
            ReticleStyle.HIDDEN -> return
            ReticleStyle.DOT -> {
                // A rectangle is on offer: the tap adds it whole, so only the centre dot remains.
                out.reticleStyle = ReticleStyle.DOT
                val aim = input.aim
                if (aim == null || !projector.project(aim, out.reticleCenter)) {
                    out.reticleCenter[0] = projector.width / 2f
                    out.reticleCenter[1] = projector.height / 2f
                }
                return
            }
            ReticleStyle.SEARCHING -> {
                out.reticleStyle = ReticleStyle.SEARCHING
                out.reticleCenter[0] = projector.width / 2f
                out.reticleCenter[1] = projector.height / 2f
                out.reticleRadiusPx = SEARCHING_RADIUS_DP * input.density
                return
            }
            ReticleStyle.SURFACE, ReticleStyle.LOCKED -> Unit
        }
        val aim = input.aim ?: return
        if (!projector.project(aim, out.reticleCenter)) return
        val ppm = projector.pixelsPerMeter(projector.depthOf(aim))
        if (ppm <= 0f) return
        val locked = input.reticle == ReticleStyle.LOCKED
        val scale = if (input.reticleScale > 0f) input.reticleScale else if (locked) ReticleAnimator.LOCKED_SCALE else 1f
        val r = RETICLE_RADIUS_DP * input.density / ppm * scale
        val n = (input.aimNormal ?: (input.cameraPosition - aim)).normalized()
        val u = Geometry.anyPerpendicular(n)
        val v = n cross u
        var count = 0
        for (k in 0 until OverlayFrame.RETICLE_SEGMENTS) {
            val theta = (2.0 * Math.PI * k / OverlayFrame.RETICLE_SEGMENTS).toFloat()
            val cu = cos(theta) * r
            val sv = sin(theta) * r
            if (projector.project(aim.x + u.x * cu + v.x * sv, aim.y + u.y * cu + v.y * sv, aim.z + u.z * cu + v.z * sv, out.reticleXY, count * 2)) count++
        }
        out.reticlePointCount = count
        out.reticleRadiusPx = RETICLE_RADIUS_DP * input.density * scale
        out.reticleStyle = input.reticle
        out.lockKind = input.lock?.kind
        if (locked) out.pulseProgress = input.pulseProgress
        if (!locked) {
            var t = 0
            for (q in 0 until 4) {
                val du = when (q) { 0 -> 1f; 2 -> -1f; else -> 0f }
                val dv = when (q) { 1 -> 1f; 3 -> -1f; else -> 0f }
                val ix = aim.x + (u.x * du + v.x * dv) * r * 1.22f
                val iy = aim.y + (u.y * du + v.y * dv) * r * 1.22f
                val iz = aim.z + (u.z * du + v.z * dv) * r * 1.22f
                val ox = aim.x + (u.x * du + v.x * dv) * r * 1.55f
                val oy = aim.y + (u.y * du + v.y * dv) * r * 1.55f
                val oz = aim.z + (u.z * du + v.z * dv) * r * 1.55f
                if (projector.projectSegment(ix, iy, iz, ox, oy, oz, seg)) {
                    seg.copyInto(out.reticleTicks, t * 4)
                    t++
                }
            }
            out.reticleTickCount = t
        }
        val lock = input.lock ?: return
        val cx = projector.width / 2f
        val cy = projector.height / 2f
        if (hypot(out.reticleCenter[0] - cx, out.reticleCenter[1] - cy) > AIM_MARK_MIN_DP * input.density) {
            out.aimMarkVisible = true
            out.aimMark[0] = cx
            out.aimMark[1] = cy
        }
        val gs = lock.guideStart
        val ge = lock.guideEnd
        if (lock.kind == LockKind.EDGE && gs != null && ge != null) {
            val dir = (ge - gs).normalized() * GUIDE_EXTENSION
            if (projector.projectSegment(gs - dir, ge + dir, seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.GUIDE)
        }
    }

    private fun drawRectangle(out: OverlayFrame, input: OverlayInput) {
        val r = input.rectangle ?: return
        if (out.beginPolygon(PolygonStyle.RECTANGLE)) {
            var ok = true
            for (k in 0 until 4) {
                if (projector.project(r[k * 3], r[k * 3 + 1], r[k * 3 + 2], pt)) out.addPolygonPoint(pt[0], pt[1]) else ok = false
            }
            out.endPolygon(keep = ok)
        }
        for (k in 0 until 4) {
            val o = k * 3
            val n = ((k + 1) % 4) * 3
            val p = ((k + 3) % 4) * 3
            if (projector.projectSegment(r[o], r[o + 1], r[o + 2], r[n], r[n + 1], r[n + 2], seg)) {
                out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.RECT_EDGE)
            }
            bracketArm(out, r, o, n)
            bracketArm(out, r, o, p)
        }
        if (projector.project((r[0] + r[6]) / 2f, (r[1] + r[7]) / 2f, (r[2] + r[8]) / 2f, pt)) {
            val w = MeasureFormatter.distance(input.rectangleWidth, input.units)
            val h = MeasureFormatter.distance(input.rectangleHeight, input.units)
            val area = MeasureFormatter.area(input.rectangleWidth * input.rectangleHeight, input.units).text
            val sub = input.rectangleName?.let { "$area · $it" } ?: area
            if (w.unit == h.unit) {
                out.addLabel("${w.value} × ${h.value}", w.unit, pt[0], pt[1], LabelStyle.RECT_DIMS, sub)
            } else {
                out.addLabel("${w.text} × ${h.text}", "", pt[0], pt[1], LabelStyle.RECT_DIMS, sub)
            }
        }
    }

    /** A 2.4 cm corner arm from corner [o] toward corner [toward]. */
    private fun bracketArm(out: OverlayFrame, r: FloatArray, o: Int, toward: Int) {
        val dx = r[toward] - r[o]
        val dy = r[toward + 1] - r[o + 1]
        val dz = r[toward + 2] - r[o + 2]
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-4f) return
        val s = min(BRACKET_ARM_METERS, len / 3f) / len
        if (projector.projectSegment(r[o], r[o + 1], r[o + 2], r[o] + dx * s, r[o + 1] + dy * s, r[o + 2] + dz * s, seg)) {
            out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.RECT_BRACKET)
        }
    }

    private fun drawObjectBox(out: OverlayFrame, input: OverlayInput) {
        val b = input.objectBox ?: return
        val l = b[0]; val t = b[1]; val r = b[2]; val btm = b[3]
        val arm = min(OBJECT_ARM_DP * input.density, min((r - l) / 4f, (btm - t) / 4f))
        if (arm <= 0f) return
        out.addLine(l, t, l + arm, t, LineStyle.OBJECT_BRACKET); out.addLine(l, t, l, t + arm, LineStyle.OBJECT_BRACKET)
        out.addLine(r, t, r - arm, t, LineStyle.OBJECT_BRACKET); out.addLine(r, t, r, t + arm, LineStyle.OBJECT_BRACKET)
        out.addLine(l, btm, l + arm, btm, LineStyle.OBJECT_BRACKET); out.addLine(l, btm, l, btm - arm, LineStyle.OBJECT_BRACKET)
        out.addLine(r, btm, r - arm, btm, LineStyle.OBJECT_BRACKET); out.addLine(r, btm, r, btm - arm, LineStyle.OBJECT_BRACKET)
    }

    /** The suggested width along the object's contact line (canvas board 9). */
    private fun drawObjectFootprint(out: OverlayFrame, input: OverlayInput) {
        val f = input.objectFootprint ?: return
        if (projector.projectSegment(f[0], f[1], f[2], f[3], f[4], f[5], seg)) out.addLine(seg[0], seg[1], seg[2], seg[3], LineStyle.SUGGEST)
        val r = SUGGEST_DOT_DP * input.density
        if (projector.project(f[0], f[1], f[2], pt)) out.addDot(pt[0], pt[1], r, DotStyle.SUGGEST)
        if (projector.project(f[3], f[4], f[5], pt)) out.addDot(pt[0], pt[1], r, DotStyle.SUGGEST)
        val label = input.objectWidthLabel ?: return
        if (projector.project((f[0] + f[3]) / 2f, (f[1] + f[4]) / 2f, (f[2] + f[5]) / 2f, pt)) {
            out.addLabel(label.value, label.unit, pt[0], pt[1] + SUGGEST_LABEL_DY_DP * input.density, LabelStyle.SUGGEST_VALUE)
        }
    }

    private fun drawPerson(out: OverlayFrame, input: OverlayInput) {
        val p = input.person ?: return
        val style = if (input.personStable) LineStyle.PERSON_STABLE else LineStyle.PERSON
        val cap = PERSON_CAP_DP * input.density
        out.addLine(p[0], p[1], p[2], p[3], style)
        out.addLine(p[0] - cap, p[1], p[0] + cap, p[1], style)
        out.addLine(p[2] - cap, p[3], p[2] + cap, p[3], style)
        input.personLabel?.let { out.addLabel(it.value, it.unit, p[0], p[1] - PERSON_LABEL_OFFSET_DP * input.density, LabelStyle.VALUE) }
    }

    private fun normalOf(a: PointId, b: PointId): Vec3? {
        val na = session.point(a)?.normal ?: return null
        val nb = session.point(b)?.normal ?: return na
        val sum = na + nb
        return if (sum.length() < 1e-3f) na else sum.normalized()
    }

    private fun pos(id: PointId): Vec3 = session.position(id)!!

    private fun hypot(x: Float, y: Float) = sqrt(x * x + y * y)

    private fun tickNumber(i: Int): String = if (i < TICK_NUMBERS.size) TICK_NUMBERS[i] else i.toString()

    private companion object {
        const val LIVE_KEY = -1L
        const val DRAFT_SIDE_KEY = -1000L
        const val ENDPOINT_RADIUS_DP = 4.5f
        const val RIPPLE_GROWTH = 2.2f
        const val RIPPLE_ALPHA = 0.6f
        const val RETICLE_RADIUS_DP = 13f
        const val SEARCHING_RADIUS_DP = 23f
        const val AIM_MARK_MIN_DP = 4f
        const val GUIDE_EXTENSION = 0.03f
        const val MIN_TICK_SPACING_DP = 6f
        const val MIN_NUMBER_SPACING_DP = 22f
        const val TICK_GAP = 0.0025f
        const val MAX_TICKS = 300
        const val LATTICE_PITCH = 0.04f
        const val LATTICE_RADIUS = 0.32f
        const val LATTICE_STEPS = 8
        val TICK_NUMBERS = Array(401) { it.toString() }
        const val BRACKET_ARM_METERS = 0.024f
        const val OBJECT_ARM_DP = 18f
        const val PERSON_CAP_DP = 10f
        const val PERSON_LABEL_OFFSET_DP = 20f
        const val BASE_RING_DP = 12.5f
        const val BASE_RING_SEGMENTS = 24
        const val VERTICAL_CHIP_DX_DP = 42f
        const val VERTICAL_CHIP_DY_DP = 16f
        const val SUGGEST_DOT_DP = 4f
        const val SUGGEST_LABEL_DY_DP = 22f
    }
}

/** Formatted label cache keyed by a Long, re-formatting only when the value visibly changes. */
private class LabelCache(private val capacity: Int = 1024) {
    private val keys = LongArray(capacity)
    private val values = FloatArray(capacity)
    private val units = arrayOfNulls<Units>(capacity)
    private val area = BooleanArray(capacity)
    private val formatted = arrayOfNulls<FormattedValue>(capacity)
    private val used = BooleanArray(capacity)

    fun distance(key: Long, meters: Float, u: Units): FormattedValue = get(key, meters, u, false)
    fun area(key: Long, squareMeters: Float, u: Units): FormattedValue = get(key, squareMeters, u, true)

    private fun get(key: Long, value: Float, u: Units, isArea: Boolean): FormattedValue {
        var slot = ((key xor (key ushr 32)).toInt() and Int.MAX_VALUE) % capacity
        repeat(capacity) {
            if (!used[slot] || keys[slot] == key) {
                val current = formatted[slot]
                if (used[slot] && current != null && units[slot] == u && area[slot] == isArea &&
                    kotlin.math.abs(values[slot] - value) < 5e-5f
                ) return current
                val f = if (isArea) MeasureFormatter.area(value, u) else MeasureFormatter.distance(value, u)
                used[slot] = true; keys[slot] = key; values[slot] = value; units[slot] = u; area[slot] = isArea; formatted[slot] = f
                return f
            }
            slot = (slot + 1) % capacity
        }
        return if (isArea) MeasureFormatter.area(value, u) else MeasureFormatter.distance(value, u)
    }
}
