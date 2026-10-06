package com.example.measureapp.ui.level

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

enum class LevelOrientation { FLAT, EDGE }

/** Reference angles captured by "Set current angle as zero" (a, b = roll, pitch or edge, 0). */
data class LevelZero(val orientation: LevelOrientation, val a: Float, val b: Float)

data class LevelReading(
    val orientation: LevelOrientation,
    val angleDegrees: Float,
    val pitchDegrees: Float,
    val rollDegrees: Float,
    val bubbleX: Float,
    val bubbleY: Float,
) {
    val isLevel: Boolean get() = abs(angleDegrees) < LEVEL_THRESHOLD

    companion object {
        const val LEVEL_THRESHOLD = 0.5f
        val NONE = LevelReading(LevelOrientation.FLAT, 0f, 0f, 0f, 0f, 0f)
    }
}

/** Spirit-level maths from the gravity vector (device coordinates). Pure, so it is unit-tested. */
object LevelMath {
    private const val FLAT_THRESHOLD = 0.6f      // |gz|/|g| — within ~53° of lying flat
    private const val MAX_BUBBLE_DEGREES = 10f

    fun read(gx: Float, gy: Float, gz: Float, zero: LevelZero?): LevelReading {
        val g = sqrt(gx * gx + gy * gy + gz * gz)
        if (g < 1e-3f) return LevelReading.NONE
        return if (abs(gz) / g >= FLAT_THRESHOLD) {
            var roll = degrees(atan2(gx, abs(gz)))
            var pitch = degrees(atan2(gy, abs(gz)))
            if (zero?.orientation == LevelOrientation.FLAT) {
                roll -= zero.a
                pitch -= zero.b
            }
            LevelReading(
                orientation = LevelOrientation.FLAT,
                angleDegrees = sqrt(roll * roll + pitch * pitch),
                pitchDegrees = pitch,
                rollDegrees = roll,
                bubbleX = (roll / MAX_BUBBLE_DEGREES).coerceIn(-1f, 1f),
                bubbleY = (-pitch / MAX_BUBBLE_DEGREES).coerceIn(-1f, 1f),
            )
        } else {
            var edge = toQuarter(degrees(atan2(gx, gy)))
            if (zero?.orientation == LevelOrientation.EDGE) edge = toQuarter(edge - zero.a)
            LevelReading(LevelOrientation.EDGE, edge, 0f, edge, 0f, 0f)
        }
    }

    fun zeroFor(gx: Float, gy: Float, gz: Float): LevelZero {
        val raw = read(gx, gy, gz, null)
        return if (raw.orientation == LevelOrientation.FLAT) {
            LevelZero(LevelOrientation.FLAT, raw.rollDegrees, raw.pitchDegrees)
        } else {
            LevelZero(LevelOrientation.EDGE, raw.angleDegrees, 0f)
        }
    }

    /** Maps an angle to [-45, 45] around the nearest multiple of 90° (any edge can be the base). */
    private fun toQuarter(degrees: Float): Float {
        var x = degrees % 90f
        if (x > 45f) x -= 90f
        if (x < -45f) x += 90f
        return x
    }

    private fun degrees(radians: Float): Float = Math.toDegrees(radians.toDouble()).toFloat()
}
