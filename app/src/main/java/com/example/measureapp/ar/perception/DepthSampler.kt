package com.example.measureapp.ar.perception

import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.google.ar.core.Frame
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Copies a depth window (16-bit millimetres, sensor-aligned with the CPU image) around the edge
 * window into the snapshot. We read the depth image directly rather than relying on ARCore's
 * DepthPoint hit test, which is unreliable on the S25 Ultra at session start (spec §2).
 */
class DepthSampler {
    var everAcquired = false
        private set

    fun fill(frame: Frame, s: PerceptionSnapshot, cpuImageWidth: Int) {
        s.hasDepth = false
        val image = try {
            frame.acquireDepthImage16Bits()
        } catch (e: Exception) {
            return
        }
        try {
            everAcquired = true
            val size = s.maxDepth
            if (image.width < size || image.height < size || cpuImageWidth <= 0) return
            val scale = image.width.toFloat() / cpuImageWidth
            val cx = ((s.windowOriginX + s.windowWidth / 2f) * scale).roundToInt()
            val cy = ((s.windowOriginY + s.windowHeight / 2f) * scale).roundToInt()
            val ox = (cx - size / 2).coerceIn(0, image.width - size)
            val oy = (cy - size / 2).coerceIn(0, image.height - size)
            val plane = image.planes[0]
            val buffer = plane.buffer.order(ByteOrder.nativeOrder())
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            for (row in 0 until size) {
                val base = (oy + row) * rowStride + ox * pixelStride
                for (col in 0 until size) s.depthMm[row * size + col] = buffer.getShort(base + col * pixelStride)
            }
            s.depthWidth = size
            s.depthHeight = size
            s.depthOriginX = ox
            s.depthOriginY = oy
            s.depthPerImagePixel = scale
            s.hasDepth = true
        } finally {
            image.close()
        }
    }

    /** Debug captures: ARCore's unsmoothed depth and confidence for the window [fill] just chose. */
    fun fillRaw(frame: Frame, s: PerceptionSnapshot) {
        s.hasRawDepth = false
        if (!s.hasDepth) return
        try {
            frame.acquireRawDepthImage16Bits().use { raw ->
                frame.acquireRawDepthConfidenceImage().use { confidence ->
                    val size = s.maxDepth
                    if (s.depthOriginX + size > raw.width || s.depthOriginY + size > raw.height) return
                    if (confidence.width != raw.width || confidence.height != raw.height) return
                    val rp = raw.planes[0]
                    val cp = confidence.planes[0]
                    val rb = rp.buffer.order(ByteOrder.nativeOrder())
                    for (row in 0 until size) for (col in 0 until size) {
                        val x = s.depthOriginX + col
                        val y = s.depthOriginY + row
                        s.rawDepthMm[row * size + col] = rb.getShort(y * rp.rowStride + x * rp.pixelStride)
                        s.rawConfidence[row * size + col] = cp.buffer.get(y * cp.rowStride + x * cp.pixelStride)
                    }
                    s.hasRawDepth = true
                }
            }
        } catch (e: Exception) {
            return // not available for this frame
        }
    }
}
