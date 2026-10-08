package com.example.measureapp.ar.perception

import com.example.measureapp.engine.hit.HitCandidate
import com.example.measureapp.engine.hit.HitKind
import com.example.measureapp.engine.math.Vec3
import com.example.measureapp.engine.overlay.ScreenProjector
import com.example.measureapp.engine.perception.DepthAim
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * A DEPTH_SAMPLE hit candidate read from the depth image at the aim (spec §7.2 step 3). ARCore's
 * DepthPoint hit test often returns nothing on glossy or lit surfaces — on device, a laptop screen
 * — which left only the desk plane behind it; the dense depth image still has a value there. At a
 * silhouette it reads the foreground object, not the smear towards the background.
 */
class AimDepthSampler {
    private val view = FloatArray(2)
    private val image = FloatArray(2)
    private val window = ShortArray(WINDOW * WINDOW)
    private val scratch = IntArray(WINDOW * WINDOW)
    private val point = FloatArray(3)
    private var cpuImageWidth = 0

    fun sample(frame: Frame, projector: ScreenProjector, cx: Float, cy: Float, camera: Vec3): HitCandidate? {
        view[0] = cx
        view[1] = cy
        try {
            frame.transformCoordinates2d(Coordinates2d.VIEW, view, Coordinates2d.IMAGE_PIXELS, image)
            if (cpuImageWidth <= 0) cpuImageWidth = frame.camera.imageIntrinsics.imageDimensions[0]
        } catch (e: Exception) {
            return null
        }
        if (cpuImageWidth <= 0) return null
        val depth = try {
            frame.acquireDepthImage16Bits()
        } catch (e: Exception) {
            return null // depth disabled or not yet available
        }
        try {
            val scale = depth.width.toFloat() / cpuImageWidth
            val px = (image[0] * scale).roundToInt()
            val py = (image[1] * scale).roundToInt()
            if (px < HALF || py < HALF || px >= depth.width - HALF || py >= depth.height - HALF) return null
            val plane = depth.planes[0]
            val buffer = plane.buffer.order(ByteOrder.nativeOrder())
            var k = 0
            for (dy in -HALF..HALF) {
                for (dx in -HALF..HALF) window[k++] = buffer.getShort((py + dy) * plane.rowStride + (px + dx) * plane.pixelStride)
            }
            val mm = DepthAim.aimMillimeters(window, scratch)
            if (mm == 0 || !projector.pointAtDepth(cx, cy, mm / 1000f, point)) return null
            val p = Vec3(point[0], point[1], point[2])
            return HitCandidate(HitKind.DEPTH_SAMPLE, p, Vec3.UP, p.distanceTo(camera))
        } finally {
            depth.close()
        }
    }

    fun reset() {
        cpuImageWidth = 0
    }

    private companion object {
        /** 7×7 depth pixels around the aim; see [DepthAim.aimMillimeters]. */
        const val WINDOW = 7
        const val HALF = WINDOW / 2
    }
}
