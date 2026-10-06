package com.example.measureapp.ui.level

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LevelMathTest {
    private val g = 9.81f
    private fun rad(d: Float) = Math.toRadians(d.toDouble()).toFloat()

    @Test fun flatOnTableIsLevel() {
        val r = LevelMath.read(0f, 0f, g, null)
        assertEquals(LevelOrientation.FLAT, r.orientation)
        assertEquals(0f, r.angleDegrees, 1e-4f)
        assertTrue(r.isLevel)
    }

    @Test fun flatTiltIsMeasured() {
        val r = LevelMath.read(g * sin(rad(2f)), 0f, g * cos(rad(2f)), null)
        assertEquals(2f, r.angleDegrees, 1e-3f)
        assertEquals(2f, r.rollDegrees, 1e-3f)
        assertFalse(r.isLevel)
        assertTrue(r.bubbleX > 0f)
    }

    @Test fun uprightEdgeMode() {
        val upright = LevelMath.read(0f, g, 0f, null)
        assertEquals(LevelOrientation.EDGE, upright.orientation)
        assertEquals(0f, upright.angleDegrees, 1e-4f)
        val tilted = LevelMath.read(g * sin(rad(3f)), g * cos(rad(3f)), 0f, null)
        assertEquals(3f, tilted.angleDegrees, 1e-3f)
    }

    @Test fun landscapeEdgeIsAlsoLevel() {
        assertEquals(0f, LevelMath.read(g, 0f, 0f, null).angleDegrees, 1e-4f)
        assertEquals(0f, LevelMath.read(-g, 0f, 0f, null).angleDegrees, 1e-4f)
    }

    @Test fun zeroCalibrationSubtractsReference() {
        val gx = g * sin(rad(4f))
        val gz = g * cos(rad(4f))
        val zero = LevelMath.zeroFor(gx, 0f, gz)
        assertEquals(0f, LevelMath.read(gx, 0f, gz, zero).angleDegrees, 1e-3f)
        val edgeZero = LevelMath.zeroFor(g * sin(rad(5f)), g * cos(rad(5f)), 0f)
        assertEquals(0f, LevelMath.read(g * sin(rad(5f)), g * cos(rad(5f)), 0f, edgeZero).angleDegrees, 1e-3f)
    }

    @Test fun noGravityReturnsNone() {
        assertEquals(LevelReading.NONE, LevelMath.read(0f, 0f, 0f, null))
    }
}
