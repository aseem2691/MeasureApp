package com.example.measureapp.engine.overlay

import com.example.measureapp.engine.perception.allocatedBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReticleAnimatorTest {
    private val a = ReticleAnimator()

    @Test fun firstFrameAppearsInPlace() {
        a.update(0, 1f, 2f, 3f, locked = false, retarget = true)
        assertEquals(1f, a.x, 0f); assertEquals(3f, a.z, 0f); assertEquals(1f, a.scale, 0f)
        assertTrue(a.visible)
    }

    @Test fun steadyTrackingHasNoLag() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(33, 0.02f, 0f, -1f, false, false)
        assertEquals(0.02f, a.x, 0f)
    }

    @Test fun retargetGlidesThenSettles() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(33, 0.05f, 0f, -1f, true, true)
        assertTrue(a.x > 0f && a.x < 0.04f)
        var t = 33L
        while (t < 400) { t += 33; a.update(t, 0.05f, 0f, -1f, true, false) }
        assertEquals(0.05f, a.x, 1e-4f)
    }

    @Test fun farRetargetSnaps() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(33, 0.3f, 0f, -1f, true, true)
        assertEquals(0.3f, a.x, 0f)
    }

    @Test fun largeGapSnaps() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.update(600, 0.05f, 0f, -1f, true, true)
        assertEquals(0.05f, a.x, 0f)
        assertEquals(ReticleAnimator.LOCKED_SCALE, a.scale, 0f)
    }

    @Test fun hiddenReticleReappearsInPlace() {
        a.update(0, 0f, 0f, -1f, false, false)
        a.hide()
        a.update(33, 0.05f, 0f, -1f, false, true)
        assertEquals(0.05f, a.x, 0f)
    }

    @Test fun scaleSpringsToLockedWithSmallOvershoot() {
        a.update(0, 0f, 0f, -1f, false, false)
        var min = 1f
        var t = 0L
        while (t < 600) { t += 16; a.update(t, 0f, 0f, -1f, true, t == 16L); min = minOf(min, a.scale) }
        assertTrue("overshoots below the locked size", min < ReticleAnimator.LOCKED_SCALE)
        assertTrue("but only a little", min > 0.38f)
        assertEquals(ReticleAnimator.LOCKED_SCALE, a.scale, 0.005f)
    }

    @Test fun motionIsFrameRateIndependent() {
        val b = ReticleAnimator()
        a.update(0, 0f, 0f, -1f, false, false); b.update(0, 0f, 0f, -1f, false, false)
        a.update(17, 0.05f, 0f, -1f, true, true); b.update(17, 0.05f, 0f, -1f, true, true)
        val at30 = longArrayOf(50, 83, 117, 150, 183, 217)
        for (t in at30) a.update(t, 0.05f, 0f, -1f, true, false)
        var t = 17L
        while (t < 217) { t += 8; if (t > 217) t = 217; b.update(t, 0.05f, 0f, -1f, true, false) }
        assertEquals(b.x, a.x, 1e-4f)
        assertEquals(b.scale, a.scale, 1e-3f)
    }

    @Test fun pulseRunsOnceForItsDuration() {
        assertEquals(-1f, a.pulseProgress(0), 0f)
        a.pulse(100)
        assertEquals(0f, a.pulseProgress(100), 0f)
        assertEquals(0.5f, a.pulseProgress(280), 1e-3f)
        assertEquals(-1f, a.pulseProgress(460), 0f)
    }

    @Test fun popRemembersTheLastEightPoints() {
        for (id in 1L..9L) a.pop(id, 0)
        assertEquals(-1f, a.popProgress(1, 10), 0f)
        assertTrue(a.popProgress(9, 10) > 0f)
        assertEquals(-1f, a.popProgress(9, ReticleAnimator.POP_MS), 0f)
        assertEquals(-1f, a.popProgress(42, 10), 0f)
    }

    @Test fun popScaleGrowsPastFullSizeAndSettles() {
        assertEquals(0.4f, ReticleAnimator.popScale(0f), 1e-4f)
        assertEquals(1.35f, ReticleAnimator.popScale(0.4f), 1e-4f)
        assertEquals(1f, ReticleAnimator.popScale(1f), 0f)
        assertEquals(1f, ReticleAnimator.popScale(-1f), 0f)
    }

    @Test fun updateDoesNotAllocate() {
        var t = 0L
        repeat(200) { t += 33; a.update(t, 0f, 0f, -1f, it % 20 == 0, it % 20 == 0) } // warm up
        val bytes = allocatedBytes {
            repeat(1000) { t += 33; a.update(t, 0.001f * it, 0f, -1f, it % 20 < 10, it % 10 == 0); a.popProgress(3, t) }
        }
        assertTrue("allocated $bytes bytes", bytes < 1024)
    }
}
