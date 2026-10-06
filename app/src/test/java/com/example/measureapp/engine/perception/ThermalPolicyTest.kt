package com.example.measureapp.engine.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalPolicyTest {

    @Test fun mapsStatusToLevel() {
        assertEquals(PerformanceLevel.NORMAL, ThermalPolicy.target(0))
        assertEquals(PerformanceLevel.NORMAL, ThermalPolicy.target(1))
        assertEquals(PerformanceLevel.MODERATE, ThermalPolicy.target(2))
        assertEquals(PerformanceLevel.SEVERE, ThermalPolicy.target(3))
        assertEquals(PerformanceLevel.CRITICAL, ThermalPolicy.target(4))
        assertEquals(PerformanceLevel.CRITICAL, ThermalPolicy.target(6))
    }

    @Test fun escalatesImmediately() {
        assertEquals(PerformanceLevel.CRITICAL, ThermalPolicy.next(PerformanceLevel.NORMAL, 4))
    }

    @Test fun recoversOneLevelAtATime() {
        var level = PerformanceLevel.CRITICAL
        level = ThermalPolicy.next(level, 0)
        assertEquals(PerformanceLevel.SEVERE, level)
        level = ThermalPolicy.next(level, 0)
        assertEquals(PerformanceLevel.MODERATE, level)
        level = ThermalPolicy.next(level, 0)
        assertEquals(PerformanceLevel.NORMAL, level)
        assertEquals(PerformanceLevel.NORMAL, ThermalPolicy.next(level, 0))
    }

    @Test fun criticalSuspendsSmartFeatures() {
        assertTrue(PerformanceLevel.CRITICAL.smartPaused)
        assertFalse(PerformanceLevel.SEVERE.smartPaused)
        assertEquals(4, PerformanceLevel.SEVERE.edgeEvery)
        assertEquals(20, PerformanceLevel.MODERATE.mlEvery)
    }
}
