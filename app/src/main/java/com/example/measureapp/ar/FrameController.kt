package com.example.measureapp.ar

import com.example.measureapp.BuildConfig
import com.example.measureapp.ar.ml.SmartSuggestions
import com.example.measureapp.ar.perception.PerceptionPipeline
import com.example.measureapp.ar.perception.SnapshotDump
import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.hit.HitResolver
import com.example.measureapp.engine.hit.PlacementStabilizer
import com.example.measureapp.engine.hit.SurfaceNormal
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.OverlayBuilder
import com.example.measureapp.engine.overlay.OverlayFrames
import com.example.measureapp.engine.overlay.OverlayInput
import com.example.measureapp.engine.overlay.ReticleAnimator
import com.example.measureapp.engine.overlay.ReticleStyle
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.perception.FrameCadence
import com.example.measureapp.engine.perception.PerformanceLevel
import com.example.measureapp.engine.session.HeightSolver
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.PlacementDecision
import com.example.measureapp.engine.session.PlacementPlanner
import com.example.measureapp.engine.session.PointId
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.engine.session.TapGuard
import com.example.measureapp.engine.snap.AlignSnapper
import com.example.measureapp.engine.snap.Lock
import com.example.measureapp.engine.snap.ParallelDepth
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
import kotlin.math.abs

/**
 * Per-frame orchestration on the main thread (ARSceneView.onSessionUpdated):
 * ARCore hits → [HitResolver] → [SnapResolver] (own geometry + confirmed edges/corners +
 * rectangle) → session live point → [OverlayBuilder]. Perception, rectangles and ML are scheduled
 * through [PerceptionPipeline] at the rates the thermal [performance] level allows, and pause
 * while a full-screen overlay is open ([smartPaused]).
 */
class FrameController(
    val session: MeasurementSession,
    private val smart: SmartSuggestions,
    dump: SnapshotDump? = null,
) : AutoCloseable {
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
    private val perception = PerceptionPipeline(dump)
    private val motion = ReticleAnimator()
    private val input = OverlayInput().also { it.motion = motion }
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val seenPlanes = HashSet<Long>()
    private var latticeUntilMs = 0L
    private var frameIndex = 0L
    private val cadence = FrameCadence()
    private var lastFrameMs = 0L
    private var lastAnchorSource = "none"
    private var lastCameraTimestamp = 0L
    private var duplicateFrames = 0
    private val diagEdge = FloatArray(2)

    private var arSession: Session? = null
    private var currentHit: HitCandidate? = null
    private var heightTop: Vec3? = null
    private var heldAim: Aim? = null
    private val tapGuard = TapGuard()
    private val alignSnapper = AlignSnapper()
    private var lockedPlaneId = HitCandidate.NO_PLANE
    private var everTracked = false
    private var personLabel: FormattedValue? = null
    private var personLabelHeight = -1f
    private var objectWidthLabel: FormattedValue? = null
    private var objectLabelWidth = -1f
    private var rectangleName: String? = null
    private var rectangleAsked = false
    private var rectangleGeneration = 0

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
            personLabelHeight = -1f
            objectLabelWidth = -1f
        }

    var edgesEnabled = true
    var rectanglesEnabled = false

    var objectsEnabled: Boolean
        get() = smart.objectsEnabled
        set(value) {
            smart.objectsEnabled = value
        }

    var personEnabled: Boolean
        get() = smart.personEnabled
        set(value) {
            smart.personEnabled = value
        }

    var performance = PerformanceLevel.NORMAL

    /** True while a full-screen overlay is open: perception and ML pause, stale results are dropped. */
    var smartPaused = false
        set(value) {
            if (value && !field) {
                perception.clear()
                smart.clear()
            }
            if (!value && field) motion.reset()
            field = value
        }

    var phase = TrackingPhase.STARTING
        private set
    var limitReason: LimitReason? = null
        private set
    var lock: Lock? = null
        private set

    val canPlace: Boolean get() = phase == TrackingPhase.READY
    val depthWorking: Boolean get() = perception.depthWorking

    val rectangleOffer: Boolean
        get() = rectanglesEnabled && !smartPaused && phase == TrackingPhase.READY &&
            session.mode == MeasureMode.LINE && session.draft.isEmpty() && perception.rectangles.confirmed

    val suggestion: SmartSuggestions.Suggestion?
        get() = if (smartPaused || session.draft.isNotEmpty()) null else smart.suggestion

    fun requestLabel(onResult: (String?) -> Unit) = smart.requestLabel(onResult)

    /** Returns true when the lock target changed this frame (used for the lock haptic). */
    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int, nowMs: Long): Boolean {
        this.arSession = arSession
        lastFrameMs = nowMs
        input.nowMs = nowMs
        if (BuildConfig.DEBUG) {
            if (frame.timestamp == lastCameraTimestamp) duplicateFrames++
            lastCameraTimestamp = frame.timestamp
        }
        val previousLock = lock
        val camera = frame.camera
        anchors.refresh(session)

        val phaseBefore = phase
        if (camera.trackingState != TrackingState.TRACKING || width == 0 || height == 0) {
            val reason = camera.trackingFailureReason
            phase = if (everTracked && reason != TrackingFailureReason.NONE) TrackingPhase.LIMITED else TrackingPhase.STARTING
            limitReason = mapReason(reason)
            if (BuildConfig.DEBUG && phase != phaseBefore) DiagLog.phase(phaseBefore, phase, limitReason)
            clearAim()
            frames.back.reset(width.toFloat(), height.toFloat())
            frames.swap()
            return previousLock != null
        }

        everTracked = true
        limitReason = null
        frameIndex++
        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projectionMatrix, 0, NEAR, FAR)
        projector.update(viewMatrix, projectionMatrix, width.toFloat(), height.toFloat())
        val camPose = camera.pose
        input.cameraPosition = Vec3(camPose.tx(), camPose.ty(), camPose.tz())

        perception.consume(nowMs)
        if (session.mode == MeasureMode.HEIGHT && session.draft.size == 1) {
            updateHeight(camera)
        } else {
            updateSurface(frame, camPose, width, height, nowMs)
        }
        if (!smartPaused) smart.update(frame, session.mode == MeasureMode.LINE && session.draft.isEmpty(), nowMs)
        fillSmartOverlay()
        // Perception/ML rates are per camera image; half the callbacks repeat the last one.
        if (cadence.advance(frame.timestamp)) schedule(frame, camPose, nowMs)

        val lockChanged = !sameTarget(previousLock, lock)
        val trueAim = input.aim
        animate(lockChanged, nowMs)
        if (BuildConfig.DEBUG) diagnostics(phaseBefore, previousLock, lockChanged, trueAim)
        builder.build(frames.back, input)
        frames.swap()
        return lockChanged
    }

    /** What a tap would use right now. */
    private class Aim(val hit: HitCandidate?, val lock: Lock?, val stable: Vec3?, val heightTop: Vec3?, val atMs: Long)

    private fun currentAim() = Aim(currentHit, lock, stabilizer.stablePosition(), heightTop, lastFrameMs)

    /**
     * Shutter pressed: remember the aim, because pressing the screen nudges the phone before the
     * tap completes on release. [place] uses it for a quick tap; a long press uses the live aim.
     */
    fun holdAim() {
        heldAim = if (phase == TrackingPhase.READY) currentAim() else null
    }

    fun place(): List<SessionEvent> {
        if (rectangleOffer) return placeRectangle()
        val wasEmpty = session.draft.isEmpty()
        val aim = heldAim?.takeIf { lastFrameMs - it.atMs <= HELD_AIM_MS } ?: currentAim()
        heldAim = null
        val decision = PlacementPlanner.plan(
            mode = session.mode,
            draftSize = session.draft.size,
            tracking = phase == TrackingPhase.READY,
            hit = aim.hit,
            lock = aim.lock,
            stable = aim.stable,
            heightTop = aim.heightTop,
        )
        val target = when (decision) {
            is PlacementDecision.CreateAt -> decision.position
            is PlacementDecision.UseExisting -> session.position(decision.id)
            PlacementDecision.Reject -> null
        }
        if (target != null && !tapGuard.accept(lastFrameMs, target)) return emptyList()
        QaLog.tap(session.mode.name, decision.javaClass.simpleName, aim.hit, aim.lock)
        val events = when (decision) {
            PlacementDecision.Reject -> listOf(SessionEvent.Rejected)
            is PlacementDecision.UseExisting -> session.placeExisting(decision.id)
            is PlacementDecision.CreateAt -> {
                val anchor = createAnchor(decision.position, decision.hit) ?: return listOf(SessionEvent.Rejected)
                val id = anchors.newId()
                anchors.put(id, anchor)
                if (BuildConfig.DEBUG) DiagLog.anchorCreated(id.value, lastAnchorSource, anchor.pose)
                val result = session.placeNew(id, decision.position, decision.normal)
                if (SessionEvent.Rejected in result) anchors.remove(id)
                result
            }
        }
        if (wasEmpty && SessionEvent.Rejected !in events && session.draft.isNotEmpty()) {
            // A free lock is not on the hit's plane, so it must not prefer that plane afterwards.
            lockedPlaneId = aim.hit?.planeId.takeIf { aim.lock?.free != true } ?: HitCandidate.NO_PLANE
        }
        stabilizer.reset()
        return handled(events)
    }

    /** One tap on the object suggestion: places both footprint anchors and finishes the line. */
    fun applyObjectSuggestion(): List<SessionEvent> {
        if (session.mode != MeasureMode.LINE || session.draft.isNotEmpty()) return listOf(SessionEvent.Rejected)
        val (a1, a2) = smart.objectAnchors() ?: return listOf(SessionEvent.Rejected)
        val id1 = anchors.newId()
        anchors.put(id1, a1)
        val id2 = anchors.newId()
        anchors.put(id2, a2)
        val events = session.placeNew(id1, a1.pose.toVec3(), Vec3.UP) + session.placeNew(id2, a2.pose.toVec3(), Vec3.UP)
        smart.clear()
        return handled(events)
    }

    fun undo(): List<SessionEvent> {
        tapGuard.reset()
        return handled(session.undo())
    }

    fun clear(): List<SessionEvent> {
        tapGuard.reset()
        return handled(session.clear())
    }

    fun closeArea(): List<SessionEvent> = handled(session.closeArea())
    fun setMode(mode: MeasureMode): List<SessionEvent> = handled(session.setMode(mode))

    /** A new ARSceneView means a new ARCore session: old anchors and planes are meaningless. */
    fun resetForNewSession() {
        session.clear()
        anchors.clear()
        planes.clear()
        seenPlanes.clear()
        perception.clear()
        smart.clear()
        lock = null
        currentHit = null
        heightTop = null
        heldAim = null
        tapGuard.reset()
        lockedPlaneId = HitCandidate.NO_PLANE
        everTracked = false
        frameIndex = 0L
        cadence.reset()
        motion.reset()
        phase = TrackingPhase.STARTING
    }

    override fun close() {
        perception.close()
        smart.close()
    }

    private fun placeRectangle(): List<SessionEvent> {
        val hit = currentHit ?: return listOf(SessionEvent.Rejected)
        val c = perception.rectangles.corners
        val created = ArrayList<Pair<PointId, Vec3>>(4)
        for (k in 0 until 4) {
            val p = Vec3(c[k * 3], c[k * 3 + 1], c[k * 3 + 2])
            val anchor = createAnchor(p, hit)
            if (anchor == null) {
                for ((id, _) in created) anchors.remove(id)
                return listOf(SessionEvent.Rejected)
            }
            val id = anchors.newId()
            anchors.put(id, anchor)
            if (BuildConfig.DEBUG) DiagLog.anchorCreated(id.value, lastAnchorSource, anchor.pose)
            created += id to p
        }
        QaLog.rectangle(perception.rectangles.widthMeters, perception.rectangles.heightMeters)
        val events = session.addRectangle(created, hit.normal)
        perception.rectangles.clear()
        return handled(events)
    }

    /** Debug builds only: MEASURE_DIAG lines for device rounds (see [DiagLog]). */
    private fun diagnostics(phaseBefore: TrackingPhase, previousLock: Lock?, lockChanged: Boolean, trueAim: Vec3?) {
        if (phase != phaseBefore) DiagLog.phase(phaseBefore, phase, limitReason)
        if (lockChanged) DiagLog.lock(previousLock, lock)
        if (frameIndex % DIAG_EVERY != 0L) return
        val planeCount = arSession?.let { planes.tracked(it).size } ?: -1
        val hitResult = currentHit?.handle as? HitResult
        val extentOnly = (hitResult?.trackable as? com.google.ar.core.Plane)?.let { !it.isPoseInPolygon(hitResult.hitPose) } == true
        val raisedEdge = if (snapResolver.nearestRaisedEdge(snapTargets, projector, diagEdge)) {
            " edge=%.0fdp@%.3f".format(diagEdge[0], diagEdge[1])
        } else {
            ""
        }
        DiagLog.aim(frameIndex, currentHit, trueAim, input.aim, input.reticleScale,
            "${anchors.summary()} planes=$planeCount ext=${if (extentOnly) 1 else 0} dup=$duplicateFrames/$DIAG_EVERY$raisedEdge")
        duplicateFrames = 0
        if (frameIndex % (DIAG_EVERY * 5) == 0L && session.hasContent) DiagLog.points(anchors.describe())
    }

    /**
     * Display-only motion: the reticle glides onto a new lock and springs to the locked size, and
     * a new lock pulses once. Only what is drawn moves; [place] keeps using the true hit and lock.
     */
    private fun animate(lockChanged: Boolean, nowMs: Long) {
        val aim = input.aim
        if (aim == null || (input.reticle != ReticleStyle.SURFACE && input.reticle != ReticleStyle.LOCKED)) {
            motion.hide()
            input.reticleScale = -1f
            input.pulseProgress = -1f
            return
        }
        val locked = input.reticle == ReticleStyle.LOCKED
        if (lockChanged && locked) motion.pulse(nowMs)
        motion.update(nowMs, aim.x, aim.y, aim.z, locked, lockChanged)
        input.aim = Vec3(motion.x, motion.y, motion.z)
        input.reticleScale = motion.scale
        input.pulseProgress = motion.pulseProgress(nowMs)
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
        val hit = hitResolver.resolve(samples, planeLock)?.let(::withSurfaceNormal)
        currentHit = hit

        snapTargets.clear()
        SnapTargetsBuilder.addSessionTargets(session, snapTargets)
        if (edgesEnabled && !smartPaused) perception.edges.addTargets(snapTargets)
        if (rectangleOffer) perception.rectangles.addTargets(snapTargets)
        // Without a surface hit an edge in front of the camera (or an own point) can still lock.
        val newLock = snapResolver.resolve(hit?.position, snapTargets, projector, lock, edgesEnabled)
            ?.let { if (onSurface(it, hit)) it else ParallelDepth.refine(session, it, input.cameraPosition) }
            ?: hit?.takeIf { edgesEnabled }?.let { alignSnapper.snap(session, it.position, it.normal, lock) }
        lock = newLock
        val aim = newLock?.position ?: hit?.position
        if (aim == null) {
            stabilizer.reset()
            session.updateLive(null)
            phase = TrackingPhase.SEARCHING
            input.reticle = ReticleStyle.SEARCHING
            input.aim = null
            input.lock = null
            input.latticeAlpha = 0f
            return
        }
        if (newLock == null) stabilizer.add(aim) else stabilizer.reset()

        session.updateLive(if (session.draft.isEmpty()) null else aim)
        phase = TrackingPhase.READY
        input.reticle = when {
            rectangleOffer -> ReticleStyle.DOT
            newLock != null -> ReticleStyle.LOCKED
            else -> ReticleStyle.SURFACE
        }
        input.aim = aim
        input.aimNormal = if (hit == null || newLock?.free == true) Vec3.UP else hit.normal
        input.lock = newLock
        if (hit != null) updateLattice(hit, nowMs) else input.latticeAlpha = 0f
    }

    /** A lock lying on the detected plane under the aim is already placed as well as it can be. */
    private fun onSurface(lock: Lock, hit: HitCandidate?): Boolean =
        hit != null && hit.kind == HitKind.PLANE && abs((lock.position - hit.position) dot hit.normal) < ON_SURFACE_METERS

    /**
     * Non-plane hits get a trustworthy orientation (see [SurfaceNormal]); ARCore's own DepthPoint
     * pose orientation is undefined and tilted the reticle, ticks and saved point normals.
     */
    private fun withSurfaceNormal(hit: HitCandidate): HitCandidate {
        if (hit.kind == HitKind.PLANE) return hit
        val s = arSession ?: return hit
        val normal = SurfaceNormal.choose(hit, input.cameraPosition, planes.tracked(s))
        return HitCandidate(hit.kind, hit.position, normal, hit.distance, hit.planeId, hit.handle)
    }

    private fun schedule(frame: Frame, camPose: Pose, nowMs: Long) {
        if (smartPaused) return
        val level = performance
        val cameraFrame = cadence.cameraFrame
        val wantEdges = edgesEnabled && cameraFrame % level.edgeEvery == 0L
        val wantQuad = rectanglesEnabled && level.rectEvery > 0 && cameraFrame % level.rectEvery == 0L &&
            session.mode == MeasureMode.LINE && session.draft.isEmpty()
        val ml = arSession?.let { smart.consumer(cameraFrame, level, it) }
        val tracked = if (wantEdges) arSession?.let(planes::tracked).orEmpty() else emptyList()
        perception.schedule(frame, projector, camPose, currentHit, tracked, session.draft.lastOrNull()?.let(session::position), wantEdges, wantQuad, ml, nowMs)
    }

    private fun fillSmartOverlay() {
        val rectangles = perception.rectangles
        input.rectangle = if (rectangleOffer) rectangles.corners else null
        input.rectangleWidth = rectangles.widthMeters
        input.rectangleHeight = rectangles.heightMeters
        updateRectangleName()
        input.rectangleName = rectangleName
        val idle = !smartPaused && session.draft.isEmpty()
        input.objectBox = if (idle && smart.hasObjectBox && !smart.hasPerson) smart.objectBox else null
        val width = (smart.suggestion as? SmartSuggestions.Suggestion.ObjectWidth)?.widthMeters
        if (input.objectBox != null && smart.hasFootprint && width != null) {
            if (kotlin.math.abs(width - objectLabelWidth) > 0.0005f) {
                objectLabelWidth = width
                objectWidthLabel = MeasureFormatter.distance(width, input.units)
            }
            input.objectFootprint = smart.objectFootprint
            input.objectWidthLabel = objectWidthLabel
        } else {
            input.objectFootprint = null
            input.objectWidthLabel = null
        }
        if (!smartPaused && smart.hasPerson) {
            input.person = smart.person
            if (kotlin.math.abs(smart.personHeight - personLabelHeight) > 0.0005f) {
                personLabelHeight = smart.personHeight
                personLabel = MeasureFormatter.distance(smart.personHeight, input.units)
            }
            input.personLabel = personLabel
            input.personStable = smart.personStable
        } else {
            input.person = null
            input.personLabel = null
        }
    }

    /**
     * Names the scene once per rectangle offer ("Notebook"), shown under its size. Never asks while
     * another label request is waiting, so a just-finished measurement keeps its auto-label.
     */
    private fun updateRectangleName() {
        if (!rectangleOffer) {
            if (rectangleAsked) rectangleGeneration++
            rectangleAsked = false
            rectangleName = null
            return
        }
        if (rectangleAsked || smart.labelPending) return
        rectangleAsked = true
        val generation = rectangleGeneration
        smart.requestLabel { name -> if (generation == rectangleGeneration) rectangleName = name }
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

    private fun createAnchor(position: Vec3, hit: HitCandidate?): Anchor? {
        val pose = Pose.makeTranslation(position.x, position.y, position.z)
        val arHit = hit?.handle as? HitResult
        runCatching { arHit?.trackable?.createAnchor(pose) }.getOrNull()?.let {
            lastAnchorSource = "trackable:${arHit?.trackable?.javaClass?.simpleName}"
            return it
        }
        runCatching { arSession?.createAnchor(pose) }.getOrNull()?.let {
            lastAnchorSource = "session"
            return it
        }
        lastAnchorSource = "hit"
        return runCatching { arHit?.createAnchor() }.getOrNull()
    }

    private fun handled(events: List<SessionEvent>): List<SessionEvent> {
        heldAim = null // the press belonged to the state before this change
        for (e in events) {
            when (e) {
                is SessionEvent.PointRemoved -> anchors.remove(e.id)
                is SessionEvent.PointAdded -> motion.pop(e.id.value, lastFrameMs)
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
        motion.reset()
        input.reticle = ReticleStyle.HIDDEN
        input.aim = null
        input.lock = null
        input.latticeAlpha = 0f
        input.rectangle = null
        input.objectBox = null
        input.objectFootprint = null
        input.person = null
    }

    private fun sameTarget(a: Lock?, b: Lock?): Boolean = if (a == null || b == null) a == b else a.sameTargetAs(b)

    private fun mapReason(reason: TrackingFailureReason): LimitReason? = when (reason) {
        TrackingFailureReason.NONE -> null
        TrackingFailureReason.EXCESSIVE_MOTION -> LimitReason.MOTION
        TrackingFailureReason.INSUFFICIENT_LIGHT -> LimitReason.LIGHT
        TrackingFailureReason.INSUFFICIENT_FEATURES -> LimitReason.FEATURES
        else -> LimitReason.OTHER
    }

    private fun Pose.toVec3() = Vec3(tx(), ty(), tz())

    private companion object {
        const val NEAR = 0.01f
        const val FAR = 100f
        const val SAMPLE_RADIUS_DP = 12f
        const val LATTICE_MS = 2_000L
        const val LATTICE_FADE_MS = 600f
        const val DIAG_EVERY = 6L
        const val ON_SURFACE_METERS = 0.02f
        /** Longer than any quick tap, shorter than holding the shutter to re-aim. */
        const val HELD_AIM_MS = 400L
        val FORWARD = floatArrayOf(0f, 0f, -1f)
    }
}
