package com.example.measureapp.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.data.models.UnitType
import com.example.measureapp.data.repository.MeasurementRepository
import com.example.measureapp.data.repository.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val units: UnitType = UnitType.METRIC,
    val edgeSnapping: Boolean = true,
    val rectangles: Boolean = false,
    val objectSuggestions: Boolean = true,
    val personHeight: Boolean = false,
    val haptics: Boolean = true,
    val sounds: Boolean = false,
    val autoSave: Boolean = true,
    val depth: DepthStatus = DepthStatus.UNKNOWN,
    val arcoreVersion: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: PreferencesRepository,
    private val repository: MeasurementRepository,
    deviceStatus: ArDeviceStatus,
    @ApplicationContext context: Context,
) : ViewModel() {

    private val arcoreVersion: String? = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo("com.google.ar.core", 0).versionName
    }.getOrNull()?.split('.')?.take(2)?.joinToString(".")

    private val assist = combine(
        prefs.unitType,
        prefs.edgeSnappingEnabled,
        prefs.rectangleDetectionEnabled,
        prefs.smartMeasureEnabled,
        prefs.personDetectionEnabled,
    ) { units, edges, rectangles, objects, person ->
        SettingsUiState(units = units, edgeSnapping = edges, rectangles = rectangles, objectSuggestions = objects, personHeight = person)
    }

    val state: StateFlow<SettingsUiState> = combine(
        assist,
        prefs.hapticFeedbackEnabled,
        prefs.soundEnabled,
        prefs.autoSaveEnabled,
        deviceStatus.depth,
    ) { s, haptics, sounds, autoSave, depth ->
        s.copy(haptics = haptics, sounds = sounds, autoSave = autoSave, depth = depth, arcoreVersion = arcoreVersion)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(arcoreVersion = arcoreVersion))

    fun setUnits(value: UnitType) = launch { prefs.setUnitType(value) }
    fun setEdgeSnapping(value: Boolean) = launch { prefs.setEdgeSnapping(value) }
    fun setRectangles(value: Boolean) = launch { prefs.setRectangleDetection(value) }
    fun setObjectSuggestions(value: Boolean) = launch { prefs.setSmartMeasure(value) }
    fun setPersonHeight(value: Boolean) = launch { prefs.setPersonDetection(value) }
    fun setHaptics(value: Boolean) = launch { prefs.setHapticFeedback(value) }
    fun setSounds(value: Boolean) = launch { prefs.setSoundEnabled(value) }
    fun setAutoSave(value: Boolean) = launch { prefs.setAutoSave(value) }
    fun clearHistory() = launch { repository.deleteAllMeasurements() }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
