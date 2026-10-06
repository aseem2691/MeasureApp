package com.example.measureapp.ar.ml

import android.media.Image
import android.os.SystemClock
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlin.math.max
import kotlin.math.min

/**
 * ML Kit object detection on the shared camera image: finds the prominent object near the centre
 * and keeps its box in sensor pixels, re-projected through each new frame so the brackets track
 * the camera at full frame rate. AI finds WHAT to measure; plane geometry measures it.
 */
class ObjectMeasureSuggester : AutoCloseable {
    private val detector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableClassification()
            .build(),
    )
    private val cornersSensor = FloatArray(8)
    private val cornersView = FloatArray(8)
    private var lastTrackingId: Int? = null
    private var stableCount = 0
    private var lastResultMs = 0L

    var category: String = "Object"
        private set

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

    /** Stable box mapped into current view px: left, top, right, bottom. */
    fun trackedBox(frame: Frame, nowMs: Long, out: FloatArray): Boolean {
        if (stableCount < STABLE_DETECTIONS || nowMs - lastResultMs > RESULT_TIMEOUT_MS) return false
        try {
            frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, cornersSensor, Coordinates2d.VIEW, cornersView)
        } catch (e: Exception) {
            return false
        }
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            minX = min(minX, cornersView[i * 2]); maxX = max(maxX, cornersView[i * 2])
            minY = min(minY, cornersView[i * 2 + 1]); maxY = max(maxY, cornersView[i * 2 + 1])
        }
        if (maxX <= minX || maxY <= minY) return false
        out[0] = minX; out[1] = minY; out[2] = maxX; out[3] = maxY
        return true
    }

    fun reset() {
        stableCount = 0
        lastResultMs = 0L
    }

    override fun close() = detector.close()

    private fun handle(objects: List<DetectedObject>, width: Int, height: Int, rotation: Int) {
        val uprightW = if (rotation % 180 == 0) width else height
        val uprightH = if (rotation % 180 == 0) height else width
        val candidate = objects
            .filter {
                val cx = it.boundingBox.exactCenterX() / uprightW
                val cy = it.boundingBox.exactCenterY() / uprightH
                cx in (0.5f - CENTER_BAND)..(0.5f + CENTER_BAND) && cy in (0.5f - CENTER_BAND)..(0.5f + CENTER_BAND)
            }
            .maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() }
        if (candidate == null) {
            stableCount = 0
            return
        }
        val id = candidate.trackingId
        stableCount = if (id != null && id == lastTrackingId) stableCount + 1 else 1
        lastTrackingId = id
        category = candidate.labels.filter { it.confidence >= MIN_LABEL_CONFIDENCE }.maxByOrNull { it.confidence }?.text ?: "Object"
        val b = candidate.boundingBox
        uprightToSensor(b.left.toFloat(), b.top.toFloat(), width, height, rotation, cornersSensor, 0)
        uprightToSensor(b.right.toFloat(), b.top.toFloat(), width, height, rotation, cornersSensor, 2)
        uprightToSensor(b.right.toFloat(), b.bottom.toFloat(), width, height, rotation, cornersSensor, 4)
        uprightToSensor(b.left.toFloat(), b.bottom.toFloat(), width, height, rotation, cornersSensor, 6)
        lastResultMs = SystemClock.uptimeMillis()
    }

    private companion object {
        const val STABLE_DETECTIONS = 3
        const val RESULT_TIMEOUT_MS = 1_200L
        const val MIN_LABEL_CONFIDENCE = 0.5f
        const val CENTER_BAND = 0.35f
    }
}
