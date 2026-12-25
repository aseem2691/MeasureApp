package com.example.measureapp.ar.perception

import android.os.Handler
import android.os.HandlerThread
import com.example.measureapp.BuildConfig
import com.example.measureapp.engine.perception.EdgeAnalyzer
import com.example.measureapp.engine.perception.PerceptionResult
import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.example.measureapp.engine.perception.QuadFinder
import com.example.measureapp.engine.perception.QuadSnapshot

/**
 * The single background thread for edge and rectangle analysis (spec §7.2). The GL thread fills
 * a snapshot only while its job is idle, then submits it; results are published with a sequence
 * number and copied out on the GL thread. Jobs are preallocated Runnables: nothing is allocated
 * per analysis.
 */
class PerceptionWorker(private val dump: SnapshotDump? = null) : AutoCloseable {
    private val thread = HandlerThread("measure-perception").apply { start() }
    private val handler = Handler(thread.looper)

    val edgeSnapshot = PerceptionSnapshot()
    val quadSnapshot = QuadSnapshot()
    val quadFinder = QuadFinder()

    private val analyzer = EdgeAnalyzer()
    private val edgeWork = PerceptionResult()
    private val edgeShared = PerceptionResult()
    private val lock = Any()

    @Volatile private var edgeBusy = false
    @Volatile private var quadBusy = false
    @Volatile private var edgeSeq = 0
    @Volatile private var quadSeq = 0
    @Volatile private var quadFound = false
    private var edgeConsumed = 0
    private var quadConsumed = 0

    private val edgeJob = Runnable {
        try {
            analyzer.analyze(edgeSnapshot, edgeWork)
            if (BuildConfig.DEBUG) dump?.offer(edgeSnapshot, edgeWork)
            synchronized(lock) { edgeShared.copyFrom(edgeWork) }
            edgeSeq += 1
        } finally {
            edgeBusy = false
        }
    }

    private val quadJob = Runnable {
        try {
            quadFound = quadFinder.find(quadSnapshot)
            quadSeq += 1
        } finally {
            quadBusy = false
        }
    }

    val canSubmitEdges: Boolean get() = !edgeBusy

    /** Also waits until the previous rectangle result was read, so [quadFinder] is never overwritten early. */
    val canSubmitQuad: Boolean get() = !quadBusy && quadSeq == quadConsumed

    fun submitEdges() {
        edgeBusy = true
        handler.post(edgeJob)
    }

    fun submitQuad() {
        quadBusy = true
        handler.post(quadJob)
    }

    fun pollEdges(out: PerceptionResult): Boolean {
        val seq = edgeSeq
        if (seq == edgeConsumed) return false
        synchronized(lock) { out.copyFrom(edgeShared) }
        edgeConsumed = seq
        return true
    }

    /** null = nothing new; otherwise whether the finished search found a rectangle (held by [quadFinder]). */
    fun pollQuad(): Boolean? {
        val seq = quadSeq
        if (seq == quadConsumed) return null
        quadConsumed = seq
        return quadFound
    }

    override fun close() {
        thread.quitSafely()
    }
}
