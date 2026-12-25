package com.example.measureapp.engine.session

import com.example.measureapp.engine.math.Vec3
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapGuardTest {
    private val here = Vec3(0f, 0f, -0.4f)
    private val near = Vec3(0.0135f, 0f, -0.4f)

    @Test fun doubleTapIsIgnored() {
        val g = TapGuard()
        assertTrue(g.accept(1000, here))
        assertFalse(g.accept(1200, near))
    }

    @Test fun aDeliberateShortLineWorks() {
        val g = TapGuard()
        g.accept(1000, here)
        assertTrue(g.accept(1400, near))
    }

    @Test fun quickTapsOnDifferentPointsWork() {
        val g = TapGuard()
        g.accept(1000, here)
        assertTrue(g.accept(1200, Vec3(0.03f, 0f, -0.4f)))
    }

    @Test fun resetForgetsTheLastTap() {
        val g = TapGuard()
        g.accept(1000, here)
        g.reset()
        assertTrue(g.accept(1100, here))
    }
}
