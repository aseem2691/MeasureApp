package com.example.measureapp.engine.format

import org.junit.Assert.assertEquals
import org.junit.Test

class MeasureFormatterTest {

    private fun d(m: Float, u: Units = Units.METRIC) = MeasureFormatter.distance(m, u)
    private fun a(m2: Float, u: Units = Units.METRIC) = MeasureFormatter.area(m2, u)

    @Test fun metricDistance() {
        assertEquals(FormattedValue("4", "mm"), d(0.004f))
        assertEquals(FormattedValue("14.8", "cm"), d(0.148f))
        assertEquals(FormattedValue("21.0", "cm"), d(0.21f))
        assertEquals(FormattedValue("2.03", "m"), d(2.031f))
        assertEquals(FormattedValue("14.8", "cm"), d(-0.148f))
    }

    @Test fun metricBoundariesPromote() {
        assertEquals(FormattedValue("1.0", "cm"), d(0.00996f))
        assertEquals(FormattedValue("1.00", "m"), d(0.9996f))
        assertEquals(FormattedValue("99.9", "cm"), d(0.9994f))
    }

    @Test fun imperialDistance() {
        assertEquals(FormattedValue("5.8", "in"), d(0.148f, Units.IMPERIAL))
        assertEquals(FormattedValue("5′ 10″", ""), d(1.778f, Units.IMPERIAL))
        assertEquals(FormattedValue("1′", ""), d(0.3038f, Units.IMPERIAL))
        assertEquals("5′ 10″", d(1.778f, Units.IMPERIAL).text)
    }

    @Test fun area() {
        assertEquals(FormattedValue("311", "cm²"), a(0.03108f))
        assertEquals(FormattedValue("2.41", "m²"), a(2.41f))
        assertEquals(FormattedValue("1.00", "m²"), a(0.99996f))
        assertEquals(FormattedValue("48", "in²"), a(0.031f, Units.IMPERIAL))
        assertEquals(FormattedValue("25.94", "ft²"), a(2.41f, Units.IMPERIAL))
    }

    @Test fun textJoinsValueAndUnit() {
        assertEquals("14.8 cm", d(0.148f).text)
    }
}
