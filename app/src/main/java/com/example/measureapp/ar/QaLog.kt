package com.example.measureapp.ar

import android.util.Log
import com.example.measureapp.BuildConfig
import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.perception.PerformanceLevel
import com.example.measureapp.engine.snap.Lock

/**
 * Debug-only accuracy log, tag MEASURE_QA (spec §11): one line per tap, finished measurement,
 * rectangle and thermal change, so device rounds are graded from `adb logcat -s MEASURE_QA`.
 */
object QaLog {
    private const val TAG = "MEASURE_QA"

    fun tap(mode: String, decision: String, hit: HitCandidate?, lock: Lock?) {
        if (!BuildConfig.DEBUG) return
        val h = hit?.let { "hit=${it.kind} plane=${it.planeId} dist=%.3f".format(it.distance) } ?: "hit=none"
        val l = lock?.let { "lock=${it.kind} at=%.3f,%.3f,%.3f".format(it.position.x, it.position.y, it.position.z) } ?: "lock=none"
        Log.i(TAG, "tap mode=$mode decision=$decision $h $l")
    }

    fun measurement(kind: String, valueMeters: Float) {
        if (BuildConfig.DEBUG) Log.i(TAG, "done kind=$kind value=%.4f".format(valueMeters))
    }

    fun rectangle(widthMeters: Float, heightMeters: Float) {
        if (BuildConfig.DEBUG) Log.i(TAG, "rectangle w=%.4f h=%.4f".format(widthMeters, heightMeters))
    }

    fun thermal(status: Int, level: PerformanceLevel) {
        if (BuildConfig.DEBUG) Log.i(TAG, "thermal status=$status level=$level")
    }
}
