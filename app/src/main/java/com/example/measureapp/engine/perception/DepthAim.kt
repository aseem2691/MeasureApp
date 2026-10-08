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

    /**
     * Depth to use at the aim from a 7×7 window (row-major, millimetres). On a smooth surface: the
     * median of the centre 3×3. At a silhouette (depths spanning more than [SILHOUETTE_MM]) the
     * coarse map smears near and far together — on device a laptop screen's corner read 450 mm
     * between the screen at 270 and the floor — so take the median of the nearest cluster: aiming
     * at an object's edge means the object. A cluster smaller than [MIN_CLUSTER] is treated as noise.
     */
    fun aimMillimeters(window: ShortArray, scratch: IntArray): Int {
        var n = 0
        var min = Int.MAX_VALUE
        var max = 0
        for (v in window) {
            val mm = v.toInt() and 0xFFFF
            if (mm == 0) continue
            if (mm < min) min = mm
            if (mm > max) max = mm
            n++
        }
        if (n == 0) return 0
        if (max - min > SILHOUETTE_MM) {
            var c = 0
            for (v in window) {
                val mm = v.toInt() and 0xFFFF
                if (mm != 0 && mm <= min + CLUSTER_MM) scratch[c++] = mm
            }
            if (c >= MIN_CLUSTER) {
                scratch.sort(0, c)
                return scratch[c / 2]
            }
        }
        var c = 0
        for (y in 2..4) {
            for (x in 2..4) {
                val mm = window[y * 7 + x].toInt() and 0xFFFF
                if (mm != 0) scratch[c++] = mm
            }
        }
        if (c == 0) {
            for (v in window) {
                val mm = v.toInt() and 0xFFFF
                if (mm != 0) scratch[c++] = mm
            }
        }
        scratch.sort(0, c)
        return scratch[c / 2]
    }

    private const val SILHOUETTE_MM = 80
    private const val CLUSTER_MM = 30
    private const val MIN_CLUSTER = 4
}
