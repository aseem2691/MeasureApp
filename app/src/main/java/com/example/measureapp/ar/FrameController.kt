package com.example.measureapp.ar

import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.hit.HitResolver
import com.example.measureapp.engine.hit.PlacementStabilizer
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.OverlayBuilder
import com.example.measureapp.engine.overlay.OverlayFrames
import com.example.measureapp.engine.overlay.OverlayInput
import com.example.measureapp.engine.overlay.ReticleStyle
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.session.HeightSolver
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PlacementDecision
import com.example.measureapp.engine.session.PlacementPlanner
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.SnapResolver
import com.example.measureapp.engine.snap.SnapTargets
import com.example.measureapp.engine.snap.SnapTargetsBuilder
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState

/**
 * Per-frame orchestration on the main thread (ARSceneView.onSessionUpdated):
 * ARCore hits → [HitResolver] → [SnapResolver] → session live point → [OverlayBuilder].
 * Shutter taps go through [PlacementPlanner]; anchors live in [AnchorStore].
 */
class FrameController(val session: MeasurementSession) {
    val projector = ScreenProjector()
    val frames = OverlayFrames()

    private val builder = OverlayBuilder(session, projector)
    private val hitResolver = HitResolver()
    private val stabilizer = PlacementStabilizer()
    private val snapTargets = SnapTargets()
    private var snapResolver = SnapResolver(1f)
    private val planes = PlaneRegistry()
    private val hitSource = ArHitSource(planes)
    private val anchors = AnchorStore()
    private val input = OverlayInput()
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val seenPlanes = HashSet<Long>()
    private var latticeUntilMs = 0L

    private var arSession: Session? = null
    private var currentHit: HitCandidate? = null
    private var heightTop: Vec3? = null
    private var lockedPlaneId = HitCandidate.NO_PLANE
    private var everTracked = false

    var density: Float = 1f
        set(value) {
            field = value
            input.density = value
            snapResolver = SnapResolver(value)
        }

    var units: Units
        get() = input.units
        set(value) {
            input.units = value
        }

    var edgesEnabled = true

    var phase = TrackingPhase.STARTING
        private set
    var limitReason: LimitReason? = null
        private set
    var lock: Lock? = null
        private set

    val canPlace: Boolean get() = phase == TrackingPhase.READY

    /** Returns true when the lock target changed this frame (used for the lock haptic). */
    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int, nowMs: Long): Boolean {
        this.arSession = arSession
        val previousLock = lock
        val camera = frame.camera
        anchors.refresh(session)

        if (camera.trackingState != TrackingState.TRACKING || width == 0 || height == 0) {
            val reason = camera.trackingFailureReason
            phase = if (everTracked && reason != TrackingFailureReason.NONE) TrackingPhase.LIMITED else TrackingPhase.STARTING
            limitReason = mapReason(reason)
            clearAim()
            frames.back.reset(width.toFloat(), height.toFloat())
            frames.swap()
            return previousLock != null
        }

        everTracked = true
        limitReason = null
        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projectionMatrix, 0, NEAR, FAR)
        projector.update(viewMatrix, projectionMatrix, width.toFloat(), height.toFloat())
        val camPose = camera.pose
        input.cameraPosition = Vec3(camPose.tx(), camPose.ty(), camPose.tz())

        if (session.mode == MeasureMode.HEIGHT && session.draft.size == 1) {
            updateHeight(camera)
        } else {
            updateSurface(frame, camPose, width, height, nowMs)
        }

        builder.build(frames.back, input)
        frames.swap()
        return !sameTarget(previousLock, lock)
    }

    fun place(): List<SessionEvent> {
        val wasEmpty = session.draft.isEmpty()
        val decision = PlacementPlanner.plan(
            mode = session.mode,
            draftSize = session.draft.size,
            tracking = phase == TrackingPhase.READY,
            hit = currentHit,
            lock = lock,
            stable = stabilizer.stablePosition(),
            heightTop = heightTop,
        )
        val events = when (decision) {
            PlacementDecision.Reject -> listOf(SessionEvent.Rejected)
            is PlacementDecision.UseExisting -> session.placeExisting(decision.id)
            is PlacementDecision.CreateAt -> {
                val anchor = createAnchor(decision) ?: return listOf(SessionEvent.Rejected)
                val id = anchors.newId()
                anchors.put(id, anchor)
                val result = session.placeNew(id, decision.position, decision.normal)
                if (SessionEvent.Rejected in result) anchors.remove(id)
                result
            }
        }
        if (wasEmpty && SessionEvent.Rejected !in events && session.draft.isNotEmpty()) {
            lockedPlaneId = currentHit?.planeId ?: HitCandidate.NO_PLANE
        }
        stabilizer.reset()
        return handled(events)
    }

    fun undo(): List<SessionEvent> = handled(session.undo())
    fun clear(): List<SessionEvent> = handled(session.clear())
    fun closeArea(): List<SessionEvent> = handled(session.closeArea())
    fun setMode(mode: MeasureMode): List<SessionEvent> = handled(session.setMode(mode))

    /** A new ARSceneView means a new ARCore session: old anchors and planes are meaningless. */
    fun resetForNewSession() {
        session.clear()
        anchors.clear()
        planes.clear()
        seenPlanes.clear()
        lock = null
        currentHit = null
        heightTop = null
        lockedPlaneId = HitCandidate.NO_PLANE
        everTracked = false
        phase = TrackingPhase.STARTING
    }

    private fun updateHeight(camera: Camera) {
        val base = session.position(session.draft[0]) ?: return
        val pose = camera.displayOrientedPose
        val dir = pose.rotateVector(FORWARD)
        val result = HeightSolver.solve(base, Vec3(pose.tx(), pose.ty(), pose.tz()), Vec3(dir[0], dir[1], dir[2]))
        heightTop = result?.top
        currentHit = null
        lock = null
        stabilizer.reset()
        session.updateLive(result?.top)
        phase = if (result != null) TrackingPhase.READY else TrackingPhase.SEARCHING
        input.reticle = ReticleStyle.HIDDEN
        input.aim = null
        input.lock = null
        input.latticeAlpha = 0f
    }

    private fun updateSurface(frame: Frame, camPose: Pose, width: Int, height: Int, nowMs: Long) {
        heightTop = null
        val samples = hitSource.sample(frame, camPose, width / 2f, height / 2f, SAMPLE_RADIUS_DP * density)
        val planeLock = if (session.draft.isEmpty()) HitCandidate.NO_PLANE else lockedPlaneId
        val hit = hitResolver.resolve(samples, planeLock)
        currentHit = hit
        if (hit == null) {
            lock = null
            stabilizer.reset()
            session.updateLive(null)
            phase = TrackingPhase.SEARCHING
            input.reticle = ReticleStyle.SEARCHING
            input.aim = null
            input.lock = null
            input.latticeAlpha = 0f
            return
        }

        snapTargets.clear()
        SnapTargetsBuilder.addSessionTargets(session, snapTargets)
        val newLock = snapResolver.resolve(hit.position, snapTargets, projector, lock, edgesEnabled)
        lock = newLock
        if (newLock == null) stabilizer.add(hit.position) else stabilizer.reset()

        val aim = newLock?.position ?: hit.position
        session.updateLive(if (session.draft.isEmpty()) null else aim)
        phase = TrackingPhase.READY
        input.reticle = if (newLock != null) ReticleStyle.LOCKED else ReticleStyle.SURFACE
        input.aim = aim
        input.aimNormal = hit.normal
        input.lock = newLock
        updateLattice(hit, nowMs)
    }

    /** A short dot-lattice flourish when the aim lands on a plane for the first time (spec §4). */
    private fun updateLattice(hit: HitCandidate, nowMs: Long) {
        val idle = session.draft.isEmpty()
        if (idle && hit.kind == HitKind.PLANE && seenPlanes.add(hit.planeId)) latticeUntilMs = nowMs + LATTICE_MS
        val remaining = latticeUntilMs - nowMs
        if (!idle || remaining <= 0) {
            input.latticeAlpha = 0f
            return
        }
        input.latticeCenter = hit.position
        input.latticeNormal = hit.normal
        input.latticeAlpha = (remaining.toFloat() / LATTICE_FADE_MS).coerceIn(0f, 1f)
    }

    private fun createAnchor(d: PlacementDecision.CreateAt): Anchor? {
        val pose = Pose.makeTranslation(d.position.x, d.position.y, d.position.z)
        val arHit = d.hit?.handle as? HitResult
        return runCatching { arHit?.trackable?.createAnchor(pose) }.getOrNull()
            ?: runCatching { arSession?.createAnchor(pose) }.getOrNull()
            ?: runCatching { arHit?.createAnchor() }.getOrNull()
    }

    private fun handled(events: List<SessionEvent>): List<SessionEvent> {
        for (e in events) {
            when (e) {
                is SessionEvent.PointRemoved -> anchors.remove(e.id)
                SessionEvent.Cleared -> anchors.clear()
                else -> Unit
            }
        }
        if (session.draft.isEmpty()) lockedPlaneId = HitCandidate.NO_PLANE
        lock = null
        return events
    }

    private fun clearAim() {
        lock = null
        currentHit = null
        heightTop = null
        stabilizer.reset()
        session.updateLive(null)
        input.reticle = ReticleStyle.HIDDEN
        input.aim = null
        input.lock = null
        input.latticeAlpha = 0f
    }

    private fun sameTarget(a: Lock?, b: Lock?): Boolean = if (a == null || b == null) a == b else a.sameTargetAs(b)

    private fun mapReason(reason: TrackingFailureReason): LimitReason? = when (reason) {
        TrackingFailureReason.NONE -> null
        TrackingFailureReason.EXCESSIVE_MOTION -> LimitReason.MOTION
        TrackingFailureReason.INSUFFICIENT_LIGHT -> LimitReason.LIGHT
        TrackingFailureReason.INSUFFICIENT_FEATURES -> LimitReason.FEATURES
        else -> LimitReason.OTHER
    }

    private companion object {
        const val NEAR = 0.01f
        const val FAR = 100f
        const val SAMPLE_RADIUS_DP = 12f
        const val LATTICE_MS = 2_000L
        const val LATTICE_FADE_MS = 600f
        val FORWARD = floatArrayOf(0f, 0f, -1f)
    }
}
