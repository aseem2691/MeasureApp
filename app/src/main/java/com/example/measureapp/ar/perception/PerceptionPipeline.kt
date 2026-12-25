package com.example.measureapp.ar.perception

import android.media.Image
import com.example.measureapp.BuildConfig
import com.example.measureapp.ar.DiagLog
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.hit.PlaneInfo
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.perception.EdgeTracker
import com.example.measureapp.engine.perception.PerceptionResult
import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.example.measureapp.engine.perception.QuadTracker
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import timber.log.Timber
import kotlin.math.sqrt

/** GL-thread side of perception: schedules analyses and folds finished results into the trackers. */
class PerceptionPipeline(dump: SnapshotDump? = null) : AutoCloseable {
    private val worker = PerceptionWorker(dump)
    private val hub = CameraImageHub()
    private val depth = DepthSampler()
    private val result = PerceptionResult()
    private var analyses = 0

    val edges = EdgeTracker()
    val rectangles = QuadTracker()
    val depthWorking: Boolean get() = depth.everAcquired

    fun consume(nowMs: Long) {
        if (worker.pollEdges(result)) {
            edges.update(result, nowMs)
            if (BuildConfig.DEBUG && ++analyses % DIAG_EVERY == 0) DiagLog.edges(result, edges.confirmedEdgeCount())
        }
        val found = worker.pollQuad()
        if (found != null) rectangles.update(worker.quadFinder, found, nowMs)
    }

    /**
     * Acquires at most one camera image and feeds whichever consumers are due. When [ml] is given
     * it receives the Image and becomes responsible for closing it.
     */
    fun schedule(
        frame: Frame,
        projector: ScreenProjector,
        cameraPose: Pose,
        hit: HitCandidate?,
        planes: List<PlaneInfo>,
        lineStart: Vec3?,
        wantEdges: Boolean,
        wantQuad: Boolean,
        ml: ((Image) -> Unit)?,
        nowMs: Long,
    ) {
        val edgesNow = wantEdges && worker.canSubmitEdges
        val quadNow = wantQuad && worker.canSubmitQuad && hit != null && hit.kind == HitKind.PLANE
        if (!edgesNow && !quadNow && ml == null) return
        val image = hub.acquire(frame) ?: return
        var handedOff = false
        try {
            if (edgesNow) {
                val s = worker.edgeSnapshot
                if (hub.fillEdgeWindow(image, frame, projector.width / 2f, projector.height / 2f, s)) {
                    projector.copyInverseViewProjection(s.invViewProjection)
                    projector.cameraForward(s.cameraForward)
                    s.viewWidth = projector.width
                    s.viewHeight = projector.height
                    s.cameraPosition[0] = cameraPose.tx(); s.cameraPosition[1] = cameraPose.ty(); s.cameraPosition[2] = cameraPose.tz()
                    s.hasPlane = fillPlane(hit, s.planePoint, s.planeNormal)
                    fillTrackedPlanes(planes, s)
                    fillUpright(lineStart, s)
                    depth.fill(frame, s, image.width)
                    if (BuildConfig.DEBUG) depth.fillRaw(frame, s)
                    s.timestampMs = nowMs
                    worker.submitEdges()
                }
            }
            if (quadNow) {
                val q = worker.quadSnapshot
                if (hub.fillQuad(image, frame, q)) {
                    projector.copyInverseViewProjection(q.invViewProjection)
                    q.viewWidth = projector.width
                    q.viewHeight = projector.height
                    q.cameraPosition[0] = cameraPose.tx(); q.cameraPosition[1] = cameraPose.ty(); q.cameraPosition[2] = cameraPose.tz()
                    q.hasPlane = fillPlane(hit, q.planePoint, q.planeNormal)
                    q.timestampMs = nowMs
                    worker.submitQuad()
                }
            }
            if (ml != null) {
                handedOff = true
                ml(image)
            }
        } catch (e: Exception) {
            Timber.w(e, "Perception scheduling failed")
        } finally {
            if (!handedOff) image.close()
        }
    }

    fun clear() {
        edges.clear()
        rectangles.clear()
    }

    override fun close() = worker.close()

    private fun fillTrackedPlanes(planes: List<PlaneInfo>, s: PerceptionSnapshot) {
        s.planeCount = minOf(planes.size, s.maxPlanes)
        for (i in 0 until s.planeCount) {
            val p = planes[i]
            val o = i * 3
            s.planePoints[o] = p.center.x; s.planePoints[o + 1] = p.center.y; s.planePoints[o + 2] = p.center.z
            s.planeNormals[o] = p.normal.x; s.planeNormals[o + 1] = p.normal.y; s.planeNormals[o + 2] = p.normal.z
        }
    }

    private fun fillUpright(start: Vec3?, s: PerceptionSnapshot) {
        val fx = s.cameraForward[0]
        val fz = s.cameraForward[2]
        val level = sqrt(fx * fx + fz * fz)
        s.hasUpright = start != null && level > MIN_LEVEL_LOOK
        if (start == null || !s.hasUpright) return
        s.uprightPoint[0] = start.x; s.uprightPoint[1] = start.y; s.uprightPoint[2] = start.z
        s.uprightNormal[0] = fx / level; s.uprightNormal[1] = 0f; s.uprightNormal[2] = fz / level
    }

    private fun fillPlane(hit: HitCandidate?, point: FloatArray, normal: FloatArray): Boolean {
        if (hit == null || hit.kind != HitKind.PLANE) return false
        point[0] = hit.position.x; point[1] = hit.position.y; point[2] = hit.position.z
        normal[0] = hit.normal.x; normal[1] = hit.normal.y; normal[2] = hit.normal.z
        return true
    }

    private companion object {
        const val DIAG_EVERY = 3
        /** Looking almost straight down, an upright plane says nothing about distance. */
        const val MIN_LEVEL_LOOK = 0.3f
    }
}
