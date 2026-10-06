package com.example.measureapp.ui.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedMeasurementIndexTest {

    @Test fun reopeningASavedMeasurementReturnsItsEntity() {
        val index = SavedMeasurementIndex()
        assertTrue(index.onSaved(measurementId = 1, entityId = 42))
        assertEquals(42L, index.onReopened(1))
        assertNull(index.onReopened(1))
    }

    @Test fun reopenedBeforeSaveFinishesMeansDiscardTheSave() {
        val index = SavedMeasurementIndex()
        assertNull(index.onReopened(7))
        assertFalse(index.onSaved(measurementId = 7, entityId = 99))
        assertNull(index.onReopened(7))
    }

    @Test fun clearForgetsEverything() {
        val index = SavedMeasurementIndex()
        index.onSaved(1, 2)
        index.clear()
        assertNull(index.onReopened(1))
    }
}
