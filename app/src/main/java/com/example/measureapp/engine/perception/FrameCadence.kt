package com.example.measureapp.engine.perception

/**
 * Counts camera images, not frame callbacks. With `UpdateMode.LATEST_CAMERA_IMAGE` the callback
 * runs at the display rate (~57 Hz on the S25 Ultra) and half the frames repeat the last 30 fps
 * camera image; perception, rectangle and ML rates (spec §7.6) are per camera image.
 */
class FrameCadence {
    var cameraFrame = 0L
        private set
    private var lastTimestamp = Long.MIN_VALUE

    /** True when [timestampNs] belongs to a new camera image. */
    fun advance(timestampNs: Long): Boolean {
        if (timestampNs == lastTimestamp) return false
        lastTimestamp = timestampNs
        cameraFrame++
        return true
    }

    fun reset() {
        cameraFrame = 0L
        lastTimestamp = Long.MIN_VALUE
    }
}
