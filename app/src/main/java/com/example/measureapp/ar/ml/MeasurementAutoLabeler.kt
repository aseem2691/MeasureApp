package com.example.measureapp.ar.ml

import android.media.Image
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions

/**
 * Names a finished measurement ("Table", "Door", …) from the shared camera image. Labels outside
 * the allowlist are dropped: an empty label beats a wrong one.
 */
class MeasurementAutoLabeler : AutoCloseable {
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(MIN_CONFIDENCE).build())

    fun label(image: Image, rotation: Int, onResult: (String?) -> Unit, onDone: () -> Unit) {
        try {
            labeler.process(InputImage.fromMediaImage(image, rotation))
                .addOnSuccessListener { labels -> onResult(labels.firstOrNull { it.text in RELEVANT_LABELS }?.text) }
                .addOnFailureListener { onResult(null) }
                .addOnCompleteListener {
                    image.close()
                    onDone()
                }
        } catch (e: Exception) {
            image.close()
            onResult(null)
            onDone()
        }
    }

    override fun close() = labeler.close()

    private companion object {
        const val MIN_CONFIDENCE = 0.65f
        val RELEVANT_LABELS = setOf(
            "Table", "Desk", "Chair", "Couch", "Sofa", "Bed", "Door", "Window",
            "Television", "Shelf", "Cabinet", "Refrigerator", "Curtain", "Mirror",
            "Lamp", "Rug", "Bench", "Wardrobe", "Stairs", "Picture frame",
            "Bookcase", "Countertop", "Sink", "Bathtub", "Oven", "Box",
            "Whiteboard", "Monitor", "Laptop", "Screen", "Poster", "Vehicle",
            "Car", "Bicycle", "Plant", "Houseplant", "Flooring", "Wall",
        )
    }
}
