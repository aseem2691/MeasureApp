package com.example.measureapp.engine.overlay

import kotlin.math.tan

/** Column-major 4×4 helpers (OpenGL layout — what ARCore fills). */
object Mat4 {
    fun identity(out: FloatArray) {
        out.fill(0f)
        out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
    }

    /** out = a × b. [out] must not alias [a] or [b]. */
    fun multiply(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (c in 0 until 4) {
            for (r in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) sum += a[k * 4 + r] * b[c * 4 + k]
                out[c * 4 + r] = sum
            }
        }
    }

    fun perspective(out: FloatArray, fovYDegrees: Float, aspect: Float, near: Float, far: Float) {
        val f = 1f / tan(Math.toRadians(fovYDegrees / 2.0)).toFloat()
        out.fill(0f)
        out[0] = f / aspect
        out[5] = f
        out[10] = (far + near) / (near - far)
        out[11] = -1f
        out[14] = 2f * far * near / (near - far)
    }

    /** General 4×4 inverse (cofactor expansion). Returns false for a singular matrix. */
    fun invert(out: FloatArray, m: FloatArray): Boolean {
        val i0 = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        val i4 = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        val i8 = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        val i12 = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        val det = m[0] * i0 + m[1] * i4 + m[2] * i8 + m[3] * i12
        if (kotlin.math.abs(det) < 1e-12f) return false
        val i1 = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        val i5 = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        val i9 = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        val i13 = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        val i2 = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        val i6 = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        val i10 = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        val i14 = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        val i3 = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        val i7 = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        val i11 = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        val i15 = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        val s = 1f / det
        out[0] = i0 * s; out[1] = i1 * s; out[2] = i2 * s; out[3] = i3 * s
        out[4] = i4 * s; out[5] = i5 * s; out[6] = i6 * s; out[7] = i7 * s
        out[8] = i8 * s; out[9] = i9 * s; out[10] = i10 * s; out[11] = i11 * s
        out[12] = i12 * s; out[13] = i13 * s; out[14] = i14 * s; out[15] = i15 * s
        return true
    }

    /**
     * Ray through screen pixel (sx, sy) for an inverse view-projection matrix: out[0..2] = point
     * on the near plane, out[3..5] = unit direction. Allocation-free.
     */
    fun unprojectRay(invVp: FloatArray, width: Float, height: Float, sx: Float, sy: Float, out: FloatArray): Boolean {
        if (width <= 0f || height <= 0f) return false
        val nx = 2f * sx / width - 1f
        val ny = 1f - 2f * sy / height
        val nearW = invVp[3] * nx + invVp[7] * ny - invVp[11] + invVp[15]
        val farW = invVp[3] * nx + invVp[7] * ny + invVp[11] + invVp[15]
        if (kotlin.math.abs(nearW) < 1e-9f || kotlin.math.abs(farW) < 1e-9f) return false
        val n0 = (invVp[0] * nx + invVp[4] * ny - invVp[8] + invVp[12]) / nearW
        val n1 = (invVp[1] * nx + invVp[5] * ny - invVp[9] + invVp[13]) / nearW
        val n2 = (invVp[2] * nx + invVp[6] * ny - invVp[10] + invVp[14]) / nearW
        val f0 = (invVp[0] * nx + invVp[4] * ny + invVp[8] + invVp[12]) / farW
        val f1 = (invVp[1] * nx + invVp[5] * ny + invVp[9] + invVp[13]) / farW
        val f2 = (invVp[2] * nx + invVp[6] * ny + invVp[10] + invVp[14]) / farW
        val dx = f0 - n0
        val dy = f1 - n1
        val dz = f2 - n2
        val len = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-9f) return false
        out[0] = n0; out[1] = n1; out[2] = n2
        out[3] = dx / len; out[4] = dy / len; out[5] = dz / len
        return true
    }
}
