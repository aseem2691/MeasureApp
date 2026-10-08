package com.example.measureapp.engine.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCadenceTest {
    private val cadence = FrameCadence()

    /** Device round 2026-10-07: 4452 of 8880 callbacks repeated the previous camera image. */
    @Test fun repeatedCameraImagesDoNotAdvance() {
        assertTrue(cadence.advance(1_000))
        assertFalse(cadence.advance(1_000))
        assertTrue(cadence.advance(34_000))
        assertFalse(cadence.advance(34_000))
        assertEquals(2L, cadence.cameraFrame)
    }

    @Test fun resetStartsCountingAgain() {
        cadence.advance(1_000)
        cadence.advance(2_000)
        cadence.reset()
        assertEquals(0L, cadence.cameraFrame)
        assertTrue(cadence.advance(2_000))
        assertEquals(1L, cadence.cameraFrame)
    }
}
