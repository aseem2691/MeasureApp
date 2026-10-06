package com.example.measureapp.ar.ml

import android.media.Image
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions

/**
 * ML Kit pose detection on the shared camera image. Keeps the latest nose and feet positions in
 * CPU-image pixels; [SmartSuggestions] turns them into a height with plane and depth hit tests.
 */
class PersonHeightEstimator : AutoCloseable {
    private val detector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .setPreferredHardwareConfigs(PoseDetectorOptions.CPU_GPU)
            .build(),
    )
    private val landmarks = FloatArray(4)
    private var lastPoseMs = 0L

    /** Takes ownership of [image]: it is closed when inference completes. */
    fun process(image: Image, rotation: Int, onDone: () -> Unit) {
        val width = image.width
        val height = image.height
        try {
            detector.process(InputImage.fromMediaImage(image, rotation))
                .addOnSuccessListener { handle(it, width, height, rotation) }
                .addOnCompleteListener {
                    image.close()
                    onDone()
                }
        } catch (e: Exception) {
            image.close()
            onDone()
        }
    }

    /** Nose x/y then feet x/y in CPU-image px, when the last pose is fresh. */
    fun latest(nowMs: Long, out: FloatArray): Boolean {
        if (lastPoseMs == 0L || nowMs - lastPoseMs > POSE_TIMEOUT_MS) return false
        landmarks.copyInto(out)
        return true
    }

    fun reset() {
        lastPoseMs = 0L
    }

    override fun close() = detector.close()

    private fun handle(pose: Pose, width: Int, height: Int, rotation: Int) {
        val nose = pose.getPoseLandmark(PoseLandmark.NOSE)?.takeIf { it.inFrameLikelihood >= MIN_CONFIDENCE } ?: return
        var fx = 0f
        var fy = 0f
        var n = 0
        for (type in FEET) {
            val l = pose.getPoseLandmark(type) ?: continue
            if (l.inFrameLikelihood < MIN_CONFIDENCE) continue
            fx += l.position.x
            fy += l.position.y
            n++
        }
        if (n == 0) return
        uprightToSensor(nose.position.x, nose.position.y, width, height, rotation, landmarks, 0)
        uprightToSensor(fx / n, fy / n, width, height, rotation, landmarks, 2)
        lastPoseMs = SystemClock.uptimeMillis()
    }

    private companion object {
        const val MIN_CONFIDENCE = 0.6f
        const val POSE_TIMEOUT_MS = 1_500L
        val FEET = intArrayOf(PoseLandmark.LEFT_HEEL, PoseLandmark.RIGHT_HEEL, PoseLandmark.LEFT_FOOT_INDEX, PoseLandmark.RIGHT_FOOT_INDEX)
    }
}

/** ML Kit reports upright-image coordinates; convert back to sensor CPU-image px. */
internal fun uprightToSensor(x: Float, y: Float, width: Int, height: Int, rotation: Int, out: FloatArray, o: Int) {
    when (rotation) {
        90 -> { out[o] = y; out[o + 1] = height - x }
        180 -> { out[o] = width - x; out[o + 1] = height - y }
        270 -> { out[o] = width - y; out[o + 1] = x }
        else -> { out[o] = x; out[o + 1] = y }
    }
}
