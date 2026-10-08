package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.math.Vec3

/**
 * World → screen-pixel projection with near-plane clipping. Updated once per frame from the
 * ARCore camera; allocation-free after construction.
 */
class ScreenProjector {
    private val viewMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val vp = FloatArray(16)
    private val invVp = FloatArray(16)
    private val ca = FloatArray(4)
    private val cb = FloatArray(4)
    private val ray = FloatArray(6)

    var width = 0f
        private set
    var height = 0f
        private set
    val isReady: Boolean get() = width > 0f && height > 0f

    fun update(view: FloatArray, projection: FloatArray, width: Float, height: Float) {
        view.copyInto(viewMatrix)
        projection.copyInto(projectionMatrix)
        Mat4.multiply(vp, projectionMatrix, viewMatrix)
        Mat4.invert(invVp, vp)
        this.width = width
        this.height = height
    }

    fun project(x: Float, y: Float, z: Float, out: FloatArray, offset: Int = 0): Boolean {
        val cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        if (cw <= W_EPSILON) return false
        val cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
        val cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
        out[offset] = (cx / cw + 1f) * 0.5f * width
        out[offset + 1] = (1f - cy / cw) * 0.5f * height
        return true
    }

    fun project(p: Vec3, out: FloatArray, offset: Int = 0): Boolean = project(p.x, p.y, p.z, out, offset)

    /** Projects a segment into out[0..3] (x1, y1, x2, y2), clipping it at the near plane. */
    fun projectSegment(a: Vec3, b: Vec3, out: FloatArray): Boolean =
        projectSegment(a.x, a.y, a.z, b.x, b.y, b.z, out)

    fun projectSegment(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, out: FloatArray): Boolean {
        clip(ax, ay, az, ca)
        clip(bx, by, bz, cb)
        val wa = ca[3]
        val wb = cb[3]
        if (wa <= W_EPSILON && wb <= W_EPSILON) return false
        if (wa <= W_EPSILON) moveToNearPlane(ca, cb) else if (wb <= W_EPSILON) moveToNearPlane(cb, ca)
        out[0] = (ca[0] / ca[3] + 1f) * 0.5f * width
        out[1] = (1f - ca[1] / ca[3]) * 0.5f * height
        out[2] = (cb[0] / cb[3] + 1f) * 0.5f * width
        out[3] = (1f - cb[1] / cb[3]) * 0.5f * height
        return true
    }

    /** Ray through a screen pixel (see [Mat4.unprojectRay]). */
    fun unproject(sx: Float, sy: Float, out: FloatArray): Boolean = Mat4.unprojectRay(invVp, width, height, sx, sy, out)

    fun copyInverseViewProjection(out: FloatArray) {
        invVp.copyInto(out)
    }

    /** World-space viewing direction of the camera. */
    fun cameraForward(out: FloatArray) {
        out[0] = -viewMatrix[2]
        out[1] = -viewMatrix[6]
        out[2] = -viewMatrix[10]
    }

    /** Distance in front of the camera along its viewing axis (positive = visible side). */
    fun depthOf(p: Vec3): Float = depthOf(p.x, p.y, p.z)

    fun depthOf(x: Float, y: Float, z: Float): Float =
        -(viewMatrix[2] * x + viewMatrix[6] * y + viewMatrix[10] * z + viewMatrix[14])

    /**
     * The point on the ray through pixel (sx, sy) whose depth along the viewing axis is
     * [depthMeters] — how a depth-image reading is unprojected (depth maps store axis depth, not
     * ray length). False for implausible depths or a ray that does not move away from the camera.
     */
    fun pointAtDepth(sx: Float, sy: Float, depthMeters: Float, out: FloatArray): Boolean {
        if (depthMeters < MIN_DEPTH_METERS || depthMeters > MAX_DEPTH_METERS) return false
        if (!unproject(sx, sy, ray)) return false
        val originDepth = depthOf(ray[0], ray[1], ray[2])
        val depthPerMeter = -(viewMatrix[2] * ray[3] + viewMatrix[6] * ray[4] + viewMatrix[10] * ray[5])
        if (depthPerMeter < 1e-3f) return false
        val t = (depthMeters - originDepth) / depthPerMeter
        out[0] = ray[0] + ray[3] * t
        out[1] = ray[1] + ray[4] * t
        out[2] = ray[2] + ray[5] * t
        return true
    }

    /** Screen pixels covered by one metre parallel to the image plane at [depth] metres. */
    fun pixelsPerMeter(depth: Float): Float =
        if (depth <= 1e-4f) 0f else projectionMatrix[0] * 0.5f * width / depth

    private fun clip(x: Float, y: Float, z: Float, out: FloatArray) {
        for (i in 0 until 4) out[i] = vp[i] * x + vp[4 + i] * y + vp[8 + i] * z + vp[12 + i]
    }

    private fun moveToNearPlane(behind: FloatArray, front: FloatArray) {
        val t = (W_EPSILON - behind[3]) / (front[3] - behind[3])
        for (i in 0 until 4) behind[i] += (front[i] - behind[i]) * t
    }

    companion object {
        const val W_EPSILON = 0.01f
        const val MIN_DEPTH_METERS = 0.1f
        const val MAX_DEPTH_METERS = 8f
    }
}
