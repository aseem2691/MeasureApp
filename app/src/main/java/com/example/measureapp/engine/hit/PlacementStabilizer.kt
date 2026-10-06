package com.example.measureapp.engine.hit

import com.example.measureapp.engine.math.Vec3

/**
 * Tap-time jitter filter (spec §6.3): the component-wise median of the last [window] surface
 * samples, when at least [minSamples] exist and they all lie within [maxSpread] metres per axis.
 * Allocation-free except for the returned Vec3.
 */
class PlacementStabilizer(
    private val window: Int = 6,
    private val minSamples: Int = 4,
    private val maxSpread: Float = 0.02f,
) {
    private val xs = FloatArray(window)
    private val ys = FloatArray(window)
    private val zs = FloatArray(window)
    private val scratch = FloatArray(window)
    private var head = 0
    private var count = 0

    fun add(p: Vec3) {
        xs[head] = p.x
        ys[head] = p.y
        zs[head] = p.z
        head = (head + 1) % window
        if (count < window) count++
    }

    fun reset() {
        count = 0
        head = 0
    }

    fun stablePosition(): Vec3? {
        if (count < minSamples) return null
        val mx = medianIfTight(xs) ?: return null
        val my = medianIfTight(ys) ?: return null
        val mz = medianIfTight(zs) ?: return null
        return Vec3(mx, my, mz)
    }

    private fun medianIfTight(values: FloatArray): Float? {
        System.arraycopy(values, 0, scratch, 0, count)
        java.util.Arrays.sort(scratch, 0, count)
        if (scratch[count - 1] - scratch[0] > maxSpread) return null
        return scratch[count / 2]
    }
}
