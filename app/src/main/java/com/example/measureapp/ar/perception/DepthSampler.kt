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
}
