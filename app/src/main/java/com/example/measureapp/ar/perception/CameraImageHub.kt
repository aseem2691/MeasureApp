package com.example.measureapp.ar.perception

import android.media.Image
import com.example.measureapp.engine.perception.PerceptionSnapshot
import com.example.measureapp.engine.perception.QuadSnapshot
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * At most one acquireCameraImage() per frame (spec §7.2). Copies what the perception worker needs
 * out of the YUV_420_888 Y plane into preallocated snapshots; the caller then hands the Image to
 * ML Kit or closes it.
 */
class CameraImageHub {
    private val src = FloatArray(6)
    private val dst = FloatArray(6)
    private val viewPoint = FloatArray(2)
    private val imagePoint = FloatArray(2)

    fun acquire(frame: Frame): Image? = try {
        frame.acquireCameraImage()
    } catch (e: Exception) {
        null // NotYetAvailable / ResourceExhausted: skip this frame
    }

    /** Copies the square Y window centred on view point (viewX, viewY) into [s]. */
    fun fillEdgeWindow(image: Image, frame: Frame, viewX: Float, viewY: Float, s: PerceptionSnapshot): Boolean {
        val size = s.maxWindow
        if (image.width < size || image.height < size) return false
        viewPoint[0] = viewX
        viewPoint[1] = viewY
        frame.transformCoordinates2d(Coordinates2d.VIEW, viewPoint, Coordinates2d.IMAGE_PIXELS, imagePoint)
        val ox = (imagePoint[0].roundToInt() - size / 2).coerceIn(0, image.width - size)
        val oy = (imagePoint[1].roundToInt() - size / 2).coerceIn(0, image.height - size)
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        for (row in 0 until size) {
            buffer.position((oy + row) * rowStride + ox)
            buffer.get(s.gray, row * size, size)
        }
        s.windowWidth = size
        s.windowHeight = size
        s.windowOriginX = ox.toFloat()
        s.windowOriginY = oy.toFloat()
        imageToView(frame, s.imageToView, 1f)
        return true
    }

    /** Subsamples the whole Y plane into [q] (e.g. 1280×720 → 320×180). */
    fun fillQuad(image: Image, frame: Frame, q: QuadSnapshot): Boolean {
        val step = image.width / q.maxWidth
        if (step < 1) return false
        val w = min(q.maxWidth, image.width / step)
        val h = min(q.maxHeight, image.height / step)
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        for (y in 0 until h) {
            val rowBase = y * step * rowStride
            for (x in 0 until w) q.gray[y * w + x] = buffer.get(rowBase + x * step)
        }
        q.width = w
        q.height = h
        imageToView(frame, q.imageToView, step.toFloat())
        return true
    }

    /** CPU-image px (in units of [scale] px) → view px, from three transformed reference points. */
    private fun imageToView(frame: Frame, out: FloatArray, scale: Float) {
        src[0] = 0f; src[1] = 0f
        src[2] = REF; src[3] = 0f
        src[4] = 0f; src[5] = REF
        frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, src, Coordinates2d.VIEW, dst)
        val ox = dst[0]
        val oy = dst[1]
        out[0] = (dst[2] - ox) / REF * scale
        out[1] = (dst[4] - ox) / REF * scale
        out[2] = ox
        out[3] = (dst[3] - oy) / REF * scale
        out[4] = (dst[5] - oy) / REF * scale
        out[5] = oy
    }

    private companion object {
        const val REF = 1000f
    }
}
