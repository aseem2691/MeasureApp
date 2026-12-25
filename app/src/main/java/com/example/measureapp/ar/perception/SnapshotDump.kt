package com.example.measureapp.ar.perception

import com.example.measureapp.engine.perception.PerceptionResult
import com.example.measureapp.engine.perception.PerceptionSnapshot
import timber.log.Timber
import java.io.DataOutputStream
import java.io.File

/**
 * Debug builds only: keeps the last [MAX_FILES] edge analyses that saw a raised or dropped line,
 * at most two a second, so a device round can be replayed through EdgeAnalyzer on the JVM. Each
 * file is one [PerceptionSnapshot] (a 160 px grey crop around the aim plus its depth), big-endian.
 */
class SnapshotDump(private val dir: File) {
    private var lastMs = 0L

    init {
        dir.mkdirs()
    }

    fun offer(s: PerceptionSnapshot, r: PerceptionResult) {
        if (!s.hasDepth || s.timestampMs - lastMs < INTERVAL_MS) return
        if ((0 until r.seenCount).none { r.seenOutcome[it] != PerceptionResult.SEEN_SURFACE }) return
        lastMs = s.timestampMs
        try {
            // Named by wall clock, to line up with logcat.
            DataOutputStream(File(dir, "${System.currentTimeMillis()}.snap").outputStream().buffered()).use { write(it, s) }
            val files = dir.listFiles { f -> f.extension == "snap" } ?: return
            if (files.size > MAX_FILES) files.minByOrNull { it.name }?.delete()
        } catch (e: Exception) {
            Timber.w(e, "Snapshot dump failed")
        }
    }

    private fun write(o: DataOutputStream, s: PerceptionSnapshot) {
        o.writeInt(VERSION)
        o.writeLong(s.timestampMs)
        o.writeInt(s.windowWidth); o.writeInt(s.windowHeight)
        o.writeFloat(s.windowOriginX); o.writeFloat(s.windowOriginY)
        o.writeInt(s.depthWidth); o.writeInt(s.depthHeight)
        o.writeInt(s.depthOriginX); o.writeInt(s.depthOriginY)
        o.writeFloat(s.depthPerImagePixel)
        o.writeFloat(s.viewWidth); o.writeFloat(s.viewHeight)
        for (a in arrayOf(s.imageToView, s.invViewProjection, s.cameraPosition, s.cameraForward, s.planePoint, s.planeNormal)) {
            for (v in a) o.writeFloat(v)
        }
        o.writeBoolean(s.hasPlane)
        o.writeInt(s.planeCount)
        for (i in 0 until s.planeCount * 3) { o.writeFloat(s.planePoints[i]); o.writeFloat(s.planeNormals[i]) }
        o.write(s.gray, 0, s.windowWidth * s.windowHeight)
        for (i in 0 until s.depthWidth * s.depthHeight) o.writeShort(s.depthMm[i].toInt())
        o.writeBoolean(s.hasUpright)
        for (v in s.uprightPoint) o.writeFloat(v)
        for (v in s.uprightNormal) o.writeFloat(v)
        o.writeBoolean(s.hasRawDepth)
        if (s.hasRawDepth) {
            for (i in 0 until s.depthWidth * s.depthHeight) o.writeShort(s.rawDepthMm[i].toInt())
            o.write(s.rawConfidence, 0, s.depthWidth * s.depthHeight)
        }
    }

    private companion object {
        const val VERSION = 2 // 2: upright plane, raw depth and confidence
        const val INTERVAL_MS = 500L
        const val MAX_FILES = 400
    }
}
