package com.example.measureapp.ar

import android.util.Log
import com.example.measureapp.BuildConfig
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.perception.PerceptionResult
import com.example.measureapp.engine.snap.Lock
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState

/**
 * Debug-only diagnostics, tag MEASURE_DIAG: anchor sources and tracking-state changes, tracking
 * phase changes, lock changes, and a ~5 Hz aim sample (hit kind, normal, displayed vs true aim).
 * Read with `adb logcat -s MEASURE_DIAG`.
 */
object DiagLog {
    private const val TAG = "MEASURE_DIAG"

    fun anchorCreated(id: Long, source: String, pose: Pose) {
        if (BuildConfig.DEBUG) Log.i(TAG, "anchor+ id=$id src=$source at=${fmt(pose)}")
    }

    fun anchorState(id: Long, from: TrackingState?, to: TrackingState, pose: Pose) {
        if (BuildConfig.DEBUG) Log.i(TAG, "anchor~ id=$id $from->$to at=${fmt(pose)}")
    }

    fun phase(from: TrackingPhase, to: TrackingPhase, reason: LimitReason?) {
        if (BuildConfig.DEBUG) Log.i(TAG, "phase $from->$to reason=$reason")
    }

    fun lock(from: Lock?, to: Lock?) {
        if (BuildConfig.DEBUG) Log.i(TAG, "lock ${name(from)}->${name(to)}")
    }

    fun aim(frame: Long, hit: HitCandidate?, aim: Vec3?, shown: Vec3?, scale: Float, anchors: String) {
        if (!BuildConfig.DEBUG) return
        val h = hit?.let {
            "hit=${it.kind} pl=${it.planeId} d=%.3f n=%.2f,%.2f,%.2f".format(it.distance, it.normal.x, it.normal.y, it.normal.z)
        } ?: "hit=none"
        Log.i(TAG, "f=$frame $h aim=${fmt(aim)} shown=${fmt(shown)} scale=%.2f $anchors".format(scale))
    }

    /** What one edge analysis found: raised, surface and dropped lines, corners, confirmed tracks. */
    fun edges(r: PerceptionResult, confirmed: Int) {
        if (!BuildConfig.DEBUG) return
        var raised = 0
        for (i in 0 until r.lineCount) if (r.lineRaised[i]) raised++
        Log.i(TAG, "edges raised=$raised surface=${r.lineCount - raised} dropped=${r.droppedCount} corners=${r.cornerCount} confirmed=$confirmed")
    }

    fun points(text: String) {
        if (BuildConfig.DEBUG) Log.i(TAG, "pts $text")
    }

    private fun name(l: Lock?) = l?.let { "${it.kind}#${it.key}" + if (it.free) "(free)" else "" } ?: "none"

    private fun fmt(p: Pose) = "%.3f,%.3f,%.3f".format(p.tx(), p.ty(), p.tz())

    private fun fmt(v: Vec3?) = v?.let { "%.3f,%.3f,%.3f".format(it.x, it.y, it.z) } ?: "-"
}
