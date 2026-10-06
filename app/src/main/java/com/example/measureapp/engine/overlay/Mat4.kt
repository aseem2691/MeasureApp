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
}
