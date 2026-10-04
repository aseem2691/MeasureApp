package com.example.measureapp.ar.ml

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions

/**
 * Smart object measuring: ML Kit Object Detection (STREAM_MODE, TFLite) finds the
 * prominent object in view; the activity then measures its footprint where it
 * touches the detected surface — the one place plane geometry is exact — and
 * offers the width as a one-tap suggestion.
 *
 * The detector runs on the ARCore CPU image every Nth frame (callers should offset
 * from the pose detector's schedule so the two never acquire images on the same
 * frame). Between inferences, the last box — stored in sensor pixels — is
 * re-projected through the CURRENT frame's transformCoordinates2d, so the
 * brackets track the camera at full frame rate.
 */
class ObjectMeasureSuggester(private val context: Context) {

    data class TrackedObject(
        val boxView: RectF,
        val category: String,
        val emoji: String
    )

    companion object {
        private const val TAG = "ObjectMeasureSuggester"
        private const val STABLE_DETECTIONS = 3
        private const val RESULT_TIMEOUT_MS = 1200L
        private const val MIN_LABEL_CONFIDENCE = 0.5f
        // The object's box center must be within the middle band of the screen
        private const val CENTER_BAND = 0.35f
    }

    private val detector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableClassification()
            .build()
    )

    private var isProcessing = false
    private var imageRotation = -1
    private var pendingCornersSensor: FloatArray? = null // 4 corners, sensor pixels
    private var pendingCategory: String = "Object"
    private var pendingEmoji: String = "📦"
    private var lastTrackingId: Int? = null
    private var stableCount = 0
    private var lastResultTimeMs = 0L

    private val transformSrc = FloatArray(8)
    private val transformDst = FloatArray(8)

    /**
     * Call once per ARCore frame. [runDetection] should be true on this instance's
     * scheduled frames. Returns the stable tracked object, or null.
     */
    fun onFrame(session: Session, frame: Frame, runDetection: Boolean): TrackedObject? {
        if (runDetection && !isProcessing) {
            detect(session, frame)
        }

        if (System.currentTimeMillis() - lastResultTimeMs > RESULT_TIMEOUT_MS) {
            pendingCornersSensor = null
            stableCount = 0
            return null
        }
        if (stableCount < STABLE_DETECTIONS) return null
        val corners = pendingCornersSensor ?: return null

        // Sensor pixels → current-frame view coordinates
        corners.copyInto(transformSrc)
        try {
            frame.transformCoordinates2d(
                Coordinates2d.IMAGE_PIXELS, transformSrc,
                Coordinates2d.VIEW, transformDst
            )
        } catch (e: Exception) {
            return null
        }
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val x = transformDst[i * 2]
            val y = transformDst[i * 2 + 1]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        }
        if (maxX <= minX || maxY <= minY) return null

        return TrackedObject(RectF(minX, minY, maxX, maxY), pendingCategory, pendingEmoji)
    }

    fun close() {
        detector.close()
    }

    private fun detect(session: Session, frame: Frame) {
        val image = try {
            frame.acquireCameraImage()
        } catch (e: NotYetAvailableException) {
            return
        } catch (e: Exception) {
            return
        }

        if (imageRotation < 0) {
            imageRotation = computeCameraImageRotation(context, session)
        }

        isProcessing = true
        val width = image.width
        val height = image.height
        val input = InputImage.fromMediaImage(image, imageRotation)
        detector.process(input)
            .addOnSuccessListener { objects ->
                handleResult(objects, width, height)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Object detection failed", e)
            }
            .addOnCompleteListener {
                image.close()
                isProcessing = false
            }
    }

    private fun handleResult(objects: List<DetectedObject>, sensorWidth: Int, sensorHeight: Int) {
        // Upright-image dimensions depend on rotation
        val uprightWidth = if (imageRotation % 180 == 0) sensorWidth else sensorHeight
        val uprightHeight = if (imageRotation % 180 == 0) sensorHeight else sensorWidth

        // Most prominent object near the screen center
        val band = CENTER_BAND
        val candidate = objects
            .filter { obj ->
                val cx = obj.boundingBox.exactCenterX() / uprightWidth
                val cy = obj.boundingBox.exactCenterY() / uprightHeight
                cx in (0.5f - band)..(0.5f + band) && cy in (0.5f - band)..(0.5f + band)
            }
            .maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() }

        if (candidate == null) {
            stableCount = 0
            pendingCornersSensor = null
            return
        }

        // Stability via STREAM_MODE tracking IDs
        val id = candidate.trackingId
        stableCount = if (id != null && id == lastTrackingId) stableCount + 1 else 1
        lastTrackingId = id

        val label = candidate.labels
            .filter { it.confidence >= MIN_LABEL_CONFIDENCE }
            .maxByOrNull { it.confidence }
        pendingCategory = label?.text ?: "Object"
        pendingEmoji = when (pendingCategory) {
            "Home good" -> "🪑"
            "Fashion good" -> "👕"
            "Food" -> "🍎"
            "Plant" -> "🪴"
            "Place" -> "🏠"
            else -> "📦"
        }

        // Upright box corners → sensor pixels (inverse of the applied rotation)
        val b = candidate.boundingBox
        val corners = arrayOf(
            PointF(b.left.toFloat(), b.top.toFloat()),
            PointF(b.right.toFloat(), b.top.toFloat()),
            PointF(b.right.toFloat(), b.bottom.toFloat()),
            PointF(b.left.toFloat(), b.bottom.toFloat())
        )
        val sensor = FloatArray(8)
        for (i in corners.indices) {
            val p = uprightToSensor(corners[i], sensorWidth, sensorHeight)
            sensor[i * 2] = p.x
            sensor[i * 2 + 1] = p.y
        }
        pendingCornersSensor = sensor
        lastResultTimeMs = System.currentTimeMillis()
    }

    private fun uprightToSensor(p: PointF, sensorWidth: Int, sensorHeight: Int): PointF {
        return when (imageRotation) {
            90 -> PointF(p.y, sensorHeight - p.x)
            180 -> PointF(sensorWidth - p.x, sensorHeight - p.y)
            270 -> PointF(sensorWidth - p.y, p.x)
            else -> PointF(p.x, p.y)
        }
    }
}
