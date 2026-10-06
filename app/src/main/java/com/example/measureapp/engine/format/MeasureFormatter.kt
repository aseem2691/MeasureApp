package com.example.measureapp.engine.format

import kotlin.math.abs
import kotlin.math.roundToInt

enum class Units { METRIC, IMPERIAL }

data class FormattedValue(val value: String, val unit: String) {
    val text: String get() = if (unit.isEmpty()) value else "$value $unit"
}

/** Unit formatting per spec §5. String building is manual, so output never depends on Locale. */
object MeasureFormatter {
    private const val INCHES_PER_METER = 39.370079f
    private const val SQ_FEET_PER_SQ_METER = 10.76391f

    fun distance(meters: Float, units: Units): FormattedValue {
        val m = abs(meters)
        return when (units) {
            Units.METRIC -> metricDistance(m)
            Units.IMPERIAL -> imperialDistance(m * INCHES_PER_METER)
        }
    }

    fun area(squareMeters: Float, units: Units): FormattedValue {
        val a = abs(squareMeters)
        return when (units) {
            Units.METRIC -> {
                val cm2 = (a * 10_000f).roundToInt()
                if (cm2 < 10_000) FormattedValue(cm2.toString(), "cm²")
                else FormattedValue(twoDecimals((a * 100f).roundToInt()), "m²")
            }
            Units.IMPERIAL -> {
                val ft2 = a * SQ_FEET_PER_SQ_METER
                val in2 = (ft2 * 144f).roundToInt()
                if (in2 < 144) FormattedValue(in2.toString(), "in²")
                else FormattedValue(twoDecimals((ft2 * 100f).roundToInt()), "ft²")
            }
        }
    }

    private fun metricDistance(m: Float): FormattedValue {
        val mm = (m * 1000f).roundToInt()
        if (mm < 10) return FormattedValue(mm.toString(), "mm")
        // A millimetre is a tenth of a centimetre.
        if (mm < 1000) return FormattedValue(oneDecimal(mm), "cm")
        return FormattedValue(twoDecimals((m * 100f).roundToInt()), "m")
    }

    private fun imperialDistance(inches: Float): FormattedValue {
        val tenths = (inches * 10f).roundToInt()
        if (tenths < 120) return FormattedValue(oneDecimal(tenths), "in")
        val total = inches.roundToInt()
        val feet = total / 12
        val rem = total % 12
        return FormattedValue(if (rem == 0) "$feet′" else "$feet′ $rem″", "")
    }

    private fun oneDecimal(tenths: Int) = "${tenths / 10}.${tenths % 10}"

    private fun twoDecimals(hundredths: Int) =
        "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
}
