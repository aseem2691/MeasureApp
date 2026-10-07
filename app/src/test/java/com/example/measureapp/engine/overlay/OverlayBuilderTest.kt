package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.LockKind
import com.example.measureapp.engine.snap.TargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OverlayBuilderTest {

    private val projector = ScreenProjector()
    private val session = MeasurementSession()
    private val builder = OverlayBuilder(session, projector)
    private val frame = OverlayFrame()
    private val input = OverlayInput()
    private var nextId = 1L

    @Before fun setUp() {
        val view = FloatArray(16).also { Mat4.identity(it) }
        val proj = FloatArray(16).also { Mat4.perspective(it, 60f, 0.5f, 0.01f, 100f) }
        projector.update(view, proj, 1000f, 2000f)
        input.density = 1f
        input.units = Units.METRIC
    }

    private fun place(p: Vec3) = session.placeNew(PointId(nextId++), p, Vec3(0f, 0f, 1f))

    private fun labels(style: LabelStyle) = (0 until frame.labelCount)
        .filter { frame.labelStyle[it] == style }
        .map { frame.labelValue[it] + "|" + frame.labelUnit[it] }

    @Test fun finishedLineDrawsLineEndpointsLabelAndTicks() {
        place(Vec3(-0.074f, 0f, -1f)); place(Vec3(0.074f, 0f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.MEASURED))
        assertEquals(2, frame.countDots(DotStyle.ENDPOINT))
        assertEquals(listOf("14.8|cm"), labels(LabelStyle.VALUE))
        assertEquals(14, frame.countLines(LineStyle.TICK))
        assertEquals(listOf("5|", "10|"), labels(LabelStyle.TICK_NUMBER))
    }

    @Test fun distantLineHasNoTicks() {
        place(Vec3(-0.5f, 0f, -10f)); place(Vec3(0.5f, 0f, -10f))
        builder.build(frame, input)
        assertEquals(0, frame.countLines(LineStyle.TICK))
    }

    @Test fun lineCrossingBehindCameraIsClipped() {
        place(Vec3(0.1f, 0f, 1f)); place(Vec3(0.1f, 0f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.MEASURED))
        for (i in 0 until frame.lineCount * 4) assertTrue(frame.lineXY[i].isFinite())
        assertEquals(1, frame.countDots(DotStyle.ENDPOINT))
    }

    @Test fun areaDrawsFillSidesAndBadge() {
        session.setMode(MeasureMode.AREA)
        place(Vec3(-0.1f, -0.1f, -1f)); place(Vec3(0.1f, -0.1f, -1f)); place(Vec3(0.1f, 0.1f, -1f)); place(Vec3(-0.1f, 0.1f, -1f))
        session.closeArea()
        builder.build(frame, input)
        assertEquals(1, frame.polygonCount)
        assertEquals(4, frame.polygonSize[0])
        assertEquals(4, frame.countLines(LineStyle.MEASURED))
        assertEquals(listOf("400|cm²"), labels(LabelStyle.AREA_BADGE))
        assertEquals(4, labels(LabelStyle.SIDE_VALUE).size)
    }

    @Test fun lineDraftShowsLiveLineAndLabel() {
        place(Vec3(0f, 0f, -1f))
        session.updateLive(Vec3(0.1f, 0f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.LIVE))
        assertEquals(listOf("10.0|cm"), labels(LabelStyle.LIVE_VALUE))
    }

    @Test fun areaDraftShowsClosingEdgeAndPreviewFill() {
        session.setMode(MeasureMode.AREA)
        place(Vec3(-0.1f, -0.1f, -1f)); place(Vec3(0.1f, -0.1f, -1f))
        session.updateLive(Vec3(0.1f, 0.1f, -1f))
        builder.build(frame, input)
        assertEquals(1, frame.countLines(LineStyle.LIVE))
        assertEquals(1, frame.countLines(LineStyle.CLOSING))
        assertEquals(1, frame.polygonCount)
    }

    @Test fun surfaceReticleLiesInPlaneWithTicks() {
        input.reticle = ReticleStyle.SURFACE
        input.aim = Vec3(0f, -0.2f, -1f)
        input.aimNormal = Vec3.UP
        builder.build(frame, input)
        assertEquals(ReticleStyle.SURFACE, frame.reticleStyle)
        assertEquals(OverlayFrame.RETICLE_SEGMENTS, frame.reticlePointCount)
        assertEquals(4, frame.reticleTickCount)
        val surfaceSpread = spreadX()
        input.reticle = ReticleStyle.LOCKED
        input.lock = Lock(LockKind.CORNER, TargetKind.CORNER, 1, Vec3(0f, -0.2f, -1f), null)
        builder.build(frame, input)
        assertEquals(0, frame.reticleTickCount)
        assertEquals(LockKind.CORNER, frame.lockKind)
        assertTrue(spreadX() < surfaceSpread * 0.6f)
    }

    @Test fun aimMarkShowsWhenLockPullsReticleOffCentre() {
        input.reticle = ReticleStyle.LOCKED
        input.aim = Vec3(0.05f, 0f, -1f)
        input.aimNormal = Vec3(0f, 0f, 1f)
        input.lock = Lock(LockKind.EDGE, TargetKind.EDGE, 1, Vec3(0.05f, 0f, -1f), null, Vec3(0.05f, -0.1f, -1f), Vec3(0.05f, 0.1f, -1f))
        builder.build(frame, input)
        assertTrue(frame.aimMarkVisible)
        assertEquals(1, frame.countLines(LineStyle.GUIDE))
    }

    @Test fun latticeDrawsFadingDots() {
        input.latticeCenter = Vec3(0f, -0.3f, -1f)
        input.latticeNormal = Vec3.UP
        input.latticeAlpha = 1f
        builder.build(frame, input)
        assertTrue(frame.countDots(DotStyle.LATTICE) > 100)
    }

    @Test fun overlappingLabelsAreSeparated() {
        place(Vec3(-0.05f, 0f, -1f)); place(Vec3(0.05f, 0f, -1f))
        place(Vec3(-0.05f, 0.001f, -1f)); place(Vec3(0.05f, 0.001f, -1f))
        builder.build(frame, input)
        val ys = (0 until frame.labelCount).filter { frame.labelStyle[it] == LabelStyle.VALUE }.map { frame.labelXY[it * 2 + 1] }
        assertEquals(2, ys.size)
        assertTrue(kotlin.math.abs(ys[0] - ys[1]) >= 28f)
    }

    @Test fun reticleScaleFollowsTheAnimator() {
        input.reticle = ReticleStyle.SURFACE
        input.aim = Vec3(0f, -0.2f, -1f)
        input.aimNormal = Vec3.UP
        builder.build(frame, input)
        val full = spreadX()
        input.reticleScale = 0.5f
        builder.build(frame, input)
        assertEquals(full * 0.5f, spreadX(), full * 0.02f)
    }

    @Test fun liveEndFollowsDisplayedAimButLabelStaysTrue() {
        place(Vec3(0f, 0f, -1f))
        session.updateLive(Vec3(0.1f, 0f, -1f))
        input.reticle = ReticleStyle.LOCKED
        input.aim = Vec3(0.08f, 0f, -1f) // still gliding toward the lock at 0.1
        input.aimNormal = Vec3(0f, 0f, 1f)
        builder.build(frame, input)
        val i = (0 until frame.lineCount).first { frame.lineStyle[it] == LineStyle.LIVE }
        val expected = FloatArray(2).also { projector.project(0.08f, 0f, -1f, it) }
        assertEquals(expected[0], frame.lineXY[i * 4 + 2], 0.5f)
        assertEquals(listOf("10.0|cm"), labels(LabelStyle.LIVE_VALUE))
    }

    @Test fun newPointPopsWithARipple() {
        val motion = ReticleAnimator()
        input.motion = motion
        place(Vec3(0f, 0f, -1f))
        motion.pop(nextId - 1, 0)
        input.nowMs = 15 // just started: still smaller than a settled endpoint
        builder.build(frame, input)
        val dot = (0 until frame.dotCount).first { frame.dotStyle[it] == DotStyle.ENDPOINT }
        assertTrue(frame.dotRadius[dot] < 4.5f)
        assertEquals(1, frame.countDots(DotStyle.RIPPLE))
        input.nowMs = 1_000
        builder.build(frame, input)
        assertEquals(0, frame.countDots(DotStyle.RIPPLE))
    }

    @Test fun pulseOnlyShowsOnALockedReticle() {
        input.aim = Vec3(0f, -0.2f, -1f)
        input.aimNormal = Vec3.UP
        input.pulseProgress = 0.3f
        input.reticle = ReticleStyle.SURFACE
        builder.build(frame, input)
        assertEquals(-1f, frame.pulseProgress, 0f)
        input.reticle = ReticleStyle.LOCKED
        input.lock = Lock(LockKind.CORNER, TargetKind.CORNER, 1, Vec3(0f, -0.2f, -1f), null)
        builder.build(frame, input)
        assertEquals(0.3f, frame.pulseProgress, 0f)
    }

    @Test fun heightDraftDrawsBaseRingAndVerticalChip() {
        session.setMode(MeasureMode.HEIGHT)
        session.placeNew(PointId(nextId++), Vec3(0f, -0.2f, -1f), Vec3.UP)
        session.updateLive(Vec3(0f, -0.08f, -1f))
        builder.build(frame, input)
        val ring = (0 until frame.polygonCount).single { frame.polygonStyle[it] == PolygonStyle.BASE_RING }
        assertEquals(24, frame.polygonSize[ring])
        assertTrue(frame.verticalChipVisible)
    }

    @Test fun finishedHeightKeepsAnOutlineRing() {
        session.setMode(MeasureMode.HEIGHT)
        session.placeNew(PointId(nextId++), Vec3(0f, -0.2f, -1f), Vec3.UP)
        session.updateLive(Vec3(0f, -0.08f, -1f))
        session.placeNew(PointId(nextId++), Vec3(0f, -0.08f, -1f), Vec3.UP)
        builder.build(frame, input)
        assertEquals(1, (0 until frame.polygonCount).count { frame.polygonStyle[it] == PolygonStyle.BASE_RING_DONE })
        assertTrue(!frame.verticalChipVisible)
    }

    @Test fun closeLockTurnsTheLastSideIntoTheDashedClosingEdge() {
        session.setMode(MeasureMode.AREA)
        place(Vec3(-0.1f, -0.1f, -1f)); place(Vec3(0.1f, -0.1f, -1f)); place(Vec3(0.1f, 0.1f, -1f))
        session.updateLive(Vec3(-0.1f, -0.1f, -1f))
        input.lock = Lock(LockKind.CLOSE, TargetKind.CLOSE, 1, Vec3(-0.1f, -0.1f, -1f), PointId(1))
        builder.build(frame, input)
        assertEquals(0, frame.countLines(LineStyle.LIVE))
        assertEquals(1, frame.countLines(LineStyle.CLOSING))
        assertEquals(3, frame.polygonSize[0])
    }

    @Test fun dotReticleIsJustTheCentre() {
        input.reticle = ReticleStyle.DOT
        input.aim = Vec3(0f, -0.2f, -1f)
        builder.build(frame, input)
        assertEquals(ReticleStyle.DOT, frame.reticleStyle)
        assertEquals(0, frame.reticlePointCount)
        assertTrue(!frame.aimMarkVisible)
    }

    private fun spreadX(): Float {
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (k in 0 until frame.reticlePointCount) {
            min = minOf(min, frame.reticleXY[k * 2]); max = maxOf(max, frame.reticleXY[k * 2])
        }
        return max - min
    }
}
