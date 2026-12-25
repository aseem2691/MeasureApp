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

    /** Each image line of one analysis: outcome, px from the aim, settled depth on both sides, lifted depth. */
    fun edges(r: PerceptionResult, confirmed: Int) {
        if (!BuildConfig.DEBUG) return
        val sb = StringBuilder("edges kept=").append(r.lineCount).append(" corners=").append(r.cornerCount).append(" confirmed=").append(confirmed)
        for (i in 0 until r.seenCount) {
            val outcome = when (r.seenOutcome[i]) {
                PerceptionResult.SEEN_RAISED -> "RAISED"
                PerceptionResult.SEEN_SURFACE -> "SURFACE"
                else -> "DROP"
            }
            sb.append(" [").append(outcome).append(" z=").append(r.seenLiftedMm[i].toInt())
                .append(" sides=").append(r.seenDepthA[i].toInt()).append('/').append(r.seenDepthB[i].toInt())
                .append(" rho=").append(r.seenRho[i].toInt()).append(']')
        }
        Log.i(TAG, sb.toString())
    }

    fun points(text: String) {
        if (BuildConfig.DEBUG) Log.i(TAG, "pts $text")
    }

    private fun name(l: Lock?) = l?.let { "${it.kind}#${it.key}" + if (it.free) "(free)" else "" } ?: "none"

    private fun fmt(p: Pose) = "%.3f,%.3f,%.3f".format(p.tx(), p.ty(), p.tz())

    private fun fmt(v: Vec3?) = v?.let { "%.3f,%.3f,%.3f".format(it.x, it.y, it.z) } ?: "-"
}
