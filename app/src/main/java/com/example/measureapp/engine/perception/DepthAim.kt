package com.example.measureapp.engine.perception

/** Reading the depth image at the aim (spec §7.2 step 3). Pure, so it is unit-tested. */
object DepthAim {
    /**
     * Median of the valid (non-zero) readings in a small window, in millimetres; 0 when none is
     * valid. Values are unsigned 16-bit millimetres (acquireDepthImage16Bits).
     */
    fun medianMillimeters(window: ShortArray, scratch: IntArray = IntArray(window.size)): Int {
        var n = 0
        val valid = scratch
        for (v in window) {
            val mm = v.toInt() and 0xFFFF
            if (mm > 0) valid[n++] = mm
        }
        if (n == 0) return 0
        valid.sort(0, n)
        return valid[n / 2]
    }
}
