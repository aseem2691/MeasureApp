package com.example.measureapp.ar.ml

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.Image
import android.view.Surface
import com.example.measureapp.engine.perception.PerformanceLevel
import com.google.ar.core.Session

/**
 * Schedules the ML Kit consumers on the shared camera image (spec §6.8, §7.2): at most one
 * inference in flight; pose on `frame % mlEvery == 0`, objects on `== mlEvery / 2`; a pending
 * label request jumps the queue. Suspended entirely when the thermal level pauses smart features.
 */
class MlCoordinator(private val context: Context) : AutoCloseable {
    val person = PersonHeightEstimator()
    val objects = ObjectMeasureSuggester()
    private val labeler = MeasurementAutoLabeler()

    var personEnabled = false
    var objectsEnabled = true

    private var busy = false
    private var rotation = -1
    private var pendingLabel: ((String?) -> Unit)? = null
    private val onDone: () -> Unit = { busy = false }
    private val runLabel: (Image) -> Unit = { image -> run(TASK_LABEL, image) }
    private val runPerson: (Image) -> Unit = { image -> run(TASK_PERSON, image) }
    private val runObjects: (Image) -> Unit = { image -> run(TASK_OBJECTS, image) }

    /** True while a label request waits for an image (a running one no longer counts). */
    val labelPending: Boolean get() = pendingLabel != null

    fun requestLabel(onResult: (String?) -> Unit) {
        pendingLabel?.invoke(null)
        pendingLabel = onResult
    }

    /** The consumer for this frame's camera image, or null when no ML is due. */
    fun consumer(frameIndex: Long, level: PerformanceLevel, session: Session): ((Image) -> Unit)? {
        if (busy) return null
        if (level.smartPaused) {
            pendingLabel?.invoke(null)
            pendingLabel = null
            return null
        }
        val every = level.mlEvery
        val consumer = when {
            pendingLabel != null -> runLabel
            personEnabled && frameIndex % every == 0L -> runPerson
            objectsEnabled && frameIndex % every == (every / 2).toLong() -> runObjects
            else -> return null
        }
        if (rotation < 0) rotation = computeCameraImageRotation(context, session)
        return consumer
    }

    fun reset() {
        person.reset()
        objects.reset()
    }

    override fun close() {
        person.close()
        objects.close()
        labeler.close()
    }

    private fun run(task: Int, image: Image) {
        busy = true
        when (task) {
            TASK_LABEL -> {
                val callback = pendingLabel ?: {}
                pendingLabel = null
                labeler.label(image, rotation, callback, onDone)
            }
            TASK_PERSON -> person.process(image, rotation, onDone)
            else -> objects.process(image, rotation, onDone)
        }
    }

    private companion object {
        const val TASK_LABEL = 0
        const val TASK_PERSON = 1
        const val TASK_OBJECTS = 2
    }
}

/** Rotation (degrees) that makes the ARCore CPU image upright for the current display. */
internal fun computeCameraImageRotation(context: Context, session: Session): Int = try {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val sensor = manager.getCameraCharacteristics(session.cameraConfig.cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    val display = when (context.display?.rotation ?: Surface.ROTATION_0) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    (sensor - display + 360) % 360
} catch (e: Exception) {
    90
}
