package com.example.measureapp.engine.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class EdgeDetector2DTest {

    private val w = 160
    private val h = 160

    private fun image(f: (Int, Int) -> Int): ByteArray = ByteArray(w * h) { i -> f(i % w, i / w).coerceIn(0, 255).toByte() }

    @Test fun findsVerticalEdgeAtTheRightPlace() {
        val d = EdgeDetector2D(w, h)
        val n = d.detect(image { x, _ -> if (x < 80) 60 else 180 }, w, h)
        assertEquals(1, n)
        val theta = d.lineTheta[0]
        assertTrue("normal should be horizontal", abs(sin(theta)) < 0.04f)
        assertEquals(79.5f, (d.lineX1[0] + d.lineX2[0]) / 2f, 1.0f)
        assertTrue(d.lineSupport[0] >= 140)
        assertTrue(d.lineContrast[0] >= 100f)
    }

    @Test fun findsDiagonalEdgeAngle() {
        val angle = 30.0 * PI / 180.0 // line direction 30° from the x axis
        val nx = -sin(angle)
        val ny = cos(angle)
        val d = EdgeDetector2D(w, h)
        val n = d.detect(image { x, y -> if ((x - 79.5) * nx + (y - 79.5) * ny < 0) 50 else 200 }, w, h)
        assertEquals(1, n)
        val normalAngle = d.lineTheta[0].toDouble()
        val expected = (angle + PI / 2) % PI
        val diff = abs(normalAngle - expected).let { minOf(it, PI - it) }
        assertTrue("angle off by ${Math.toDegrees(diff)}°", diff < Math.toRadians(2.0))
    }

    @Test fun cornerGivesTwoLines() {
        val d = EdgeDetector2D(w, h)
        val n = d.detect(image { x, y -> if (x >= 80 && y >= 80) 190 else 50 }, w, h)
        assertEquals(2, n)
        assertTrue(abs(cos(d.lineTheta[0] - d.lineTheta[1])) < 0.1f)
    }

    @Test fun noiseYieldsNoLines() {
        val rnd = java.util.Random(7)
        val d = EdgeDetector2D(w, h)
        assertEquals(0, d.detect(image { _, _ -> 120 + rnd.nextInt(21) - 10 }, w, h))
    }

    @Test fun flatImageYieldsNoLines() {
        assertEquals(0, EdgeDetector2D(w, h).detect(image { _, _ -> 128 }, w, h))
    }

    @Test fun steadyStateIsAllocationFree() {
        val d = EdgeDetector2D(w, h)
        val img = image { x, y -> if (x >= 80 && y >= 80) 190 else 50 }
        repeat(3) { d.detect(img, w, h) } // warm up
        val bytes = allocatedBytes { repeat(50) { d.detect(img, w, h) } }
        assertTrue("allocated $bytes bytes", bytes < 2048)
    }

    /** Broken grain lines out-vote a real edge but never form one; they must not use up the search. */
    @Test fun textureDoesNotHideARealEdge() {
        val img = ByteArray(160 * 160)
        for (y in 0 until 160) for (x in 0 until 160) {
            val grain = x % 24 in 4..5 && y % 18 < 10
            img[y * 160 + x] = (if (grain) 200 else if (y >= 120 && x < 70) 130 else 60).toByte()
        }
        val detector = EdgeDetector2D(160, 160, 4)
        fun findsTheEdge(): Boolean {
            detector.detect(img, 160, 160)
            return (0 until detector.lineCount).any { kotlin.math.abs(detector.lineTheta[it] - Math.PI.toFloat() / 2) < 0.06f }
        }
        detector.maxAttempts = 4
        org.junit.Assert.assertFalse("the scene no longer shows the problem", findsTheEdge())
        detector.maxAttempts = 12
        org.junit.Assert.assertTrue(findsTheEdge())
    }
}
