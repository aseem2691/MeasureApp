package com.example.measureapp.engine.overlay

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Display-only motion (spec §12 phase 6): the reticle glides onto a new lock target instead of
 * jumping, its size springs between the surface ring and the locked marker, a new lock pulses
 * once, and placed points pop. Placement never reads any of this — taps use the true hit and
 * lock positions. Driven by `nowMs`, so 30 fps and 60 fps look the same; nothing allocates.
 */
class ReticleAnimator {
    /** Displayed aim in world metres; meaningful while [visible]. */
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set

    /** Ring size relative to the surface reticle: 1 on a surface, [LOCKED_SCALE] when locked. */
    var scale = 1f
        private set
    var visible = false
        private set

    private var ox = 0f
    private var oy = 0f
    private var oz = 0f
    private var scaleVelocity = 0f
    private var lastMs = 0L
    private var pulseStartMs = NEVER
    private val popIds = LongArray(POP_SLOTS)
    private val popStartMs = LongArray(POP_SLOTS) { NEVER }
    private var popNext = 0

    /**
     * Advances to [nowMs] toward the live target. [retarget] is true on the frame a lock is
     * acquired, released or switched: the reticle then glides from where it was drawn.
     */
    fun update(nowMs: Long, tx: Float, ty: Float, tz: Float, locked: Boolean, retarget: Boolean) {
        val goal = if (locked) LOCKED_SCALE else 1f
        val dt = nowMs - lastMs
        if (!visible || dt < 0 || dt > MAX_GAP_MS) {
            snap(nowMs, tx, ty, tz, goal)
            return
        }
        if (retarget) {
            ox = x - tx; oy = y - ty; oz = z - tz
            if (ox * ox + oy * oy + oz * oz > MAX_GLIDE_METERS * MAX_GLIDE_METERS) {
                ox = 0f; oy = 0f; oz = 0f
            }
        }
        val seconds = dt / 1000f
        val decay = exp(-seconds / GLIDE_TAU_S)
        ox *= decay; oy *= decay; oz *= decay
        springScale(goal, seconds)
        x = tx + ox; y = ty + oy; z = tz + oz
        lastMs = nowMs
    }

    /** No reticle this frame (searching, height mode, rectangle offer): the next one appears in place. */
    fun hide() {
        visible = false
    }

    /** Forgets everything, e.g. after tracking loss or a new AR session. */
    fun reset() {
        visible = false
        pulseStartMs = NEVER
        for (i in 0 until POP_SLOTS) popStartMs[i] = NEVER
    }

    fun pulse(nowMs: Long) {
        pulseStartMs = nowMs
    }

    /** 0..1 through the lock pulse, or -1 when none is running. */
    fun pulseProgress(nowMs: Long): Float = progress(pulseStartMs, nowMs, PULSE_MS)

    fun pop(id: Long, nowMs: Long) {
        popIds[popNext] = id
        popStartMs[popNext] = nowMs
        popNext = (popNext + 1) % POP_SLOTS
    }

    /** 0..1 through point [id]'s pop, or -1 when it is not popping. */
    fun popProgress(id: Long, nowMs: Long): Float {
        for (i in 0 until POP_SLOTS) {
            if (popIds[i] != id) continue
            val p = progress(popStartMs[i], nowMs, POP_MS)
            if (p >= 0f) return p
        }
        return -1f
    }

    private fun snap(nowMs: Long, tx: Float, ty: Float, tz: Float, goal: Float) {
        x = tx; y = ty; z = tz
        ox = 0f; oy = 0f; oz = 0f
        scale = goal
        scaleVelocity = 0f
        visible = true
        lastMs = nowMs
    }

    /** Exact damped-spring step (closed form), so the result does not depend on the frame rate. */
    private fun springScale(goal: Float, seconds: Float) {
        val x0 = scale - goal
        val v0 = scaleVelocity
        if (abs(x0) < 1e-4f && abs(v0) < 1e-3f) {
            scale = goal
            scaleVelocity = 0f
            return
        }
        val b = (v0 + ZETA_OMEGA * x0) / OMEGA_D
        val e = exp(-ZETA_OMEGA * seconds)
        val c = cos(OMEGA_D * seconds)
        val s = sin(OMEGA_D * seconds)
        scale = goal + e * (x0 * c + b * s)
        scaleVelocity = e * (c * (b * OMEGA_D - ZETA_OMEGA * x0) - s * (x0 * OMEGA_D + ZETA_OMEGA * b))
    }

    private fun progress(startMs: Long, nowMs: Long, durationMs: Long): Float {
        if (startMs == NEVER) return -1f
        val elapsed = nowMs - startMs
        return if (elapsed < 0 || elapsed >= durationMs) -1f else elapsed.toFloat() / durationMs
    }

    companion object {
        const val LOCKED_SCALE = 0.45f
        const val PULSE_MS = 360L
        const val POP_MS = 300L
        const val POP_SLOTS = 8
        private const val NEVER = Long.MIN_VALUE / 4
        private const val MAX_GAP_MS = 250L
        private const val MAX_GLIDE_METERS = 0.10f
        private const val GLIDE_TAU_S = 0.06f
        private const val OMEGA = 24f
        private const val ZETA = 0.62f
        private const val ZETA_OMEGA = ZETA * OMEGA
        private val OMEGA_D = OMEGA * sqrt(1f - ZETA * ZETA)
        private const val POP_PEAK = 0.4f
        private const val POP_OVERSHOOT = 1.35f
        private const val POP_START = 0.4f

        /** Endpoint radius multiplier through a pop: 0.4 → 1.35 at 40 % → 1.0. */
        fun popScale(p: Float): Float {
            if (p < 0f || p >= 1f) return 1f
            if (p < POP_PEAK) {
                val t = p / POP_PEAK
                return POP_START + (POP_OVERSHOOT - POP_START) * (1f - (1f - t) * (1f - t))
            }
            val t = (p - POP_PEAK) / (1f - POP_PEAK)
            val eased = if (t < 0.5f) 2f * t * t else 1f - 2f * (1f - t) * (1f - t)
            return POP_OVERSHOOT + (1f - POP_OVERSHOOT) * eased
        }
    }
}
