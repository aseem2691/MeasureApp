package com.example.measureapp.ui.measure

/**
 * Maps finished measurements to their History rows so Undo can remove an auto-saved entry
 * (Review Focus 3), including when Undo lands before the save coroutine finishes.
 */
class SavedMeasurementIndex {
    private val entities = HashMap<Long, Long>()
    private val reopenedBeforeSave = HashSet<Long>()

    /** Records a finished save. Returns false when the measurement was already reopened: delete the row. */
    fun onSaved(measurementId: Long, entityId: Long): Boolean {
        if (reopenedBeforeSave.remove(measurementId)) return false
        entities[measurementId] = entityId
        return true
    }

    /** Returns the History row to delete, or null if the save has not finished yet. */
    fun onReopened(measurementId: Long): Long? {
        val entity = entities.remove(measurementId)
        if (entity == null) reopenedBeforeSave.add(measurementId)
        return entity
    }

    fun clear() {
        entities.clear()
        reopenedBeforeSave.clear()
    }
}
