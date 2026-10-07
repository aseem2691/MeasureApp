package com.example.measureapp.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.data.repository.MeasurementRepository
import com.example.measureapp.data.repository.PreferencesRepository
import com.example.measureapp.ui.toEngineUnits
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: MeasurementRepository,
    preferences: PreferencesRepository,
) : ViewModel() {

    private val filter = MutableStateFlow(HistoryFilter.ALL)
    val selectedFilter: StateFlow<HistoryFilter> = filter.asStateFlow()

    val sections: StateFlow<List<HistorySection>> =
        combine(repository.getAllMeasurements(), filter, preferences.unitType) { rows, f, unit ->
            HistoryGrouping.build(rows, f, unit.toEngineUnits(), ZoneId.systemDefault(), Instant.now(), Locale.getDefault())
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val count: StateFlow<Int> = repository.getMeasurementCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setFilter(value: HistoryFilter) {
        filter.value = value
    }

    fun delete(id: Long) {
        viewModelScope.launch { repository.deleteById(id) }
    }

    private val _selection = MutableStateFlow(HistorySelection())
    val selection: StateFlow<HistorySelection> = _selection.asStateFlow()

    fun startSelecting() = _selection.update { it.start() }
    fun cancelSelecting() = _selection.update { it.cancel() }
    fun toggleSelected(id: Long) = _selection.update { it.toggle(id) }

    /** Deletes the selected rows that are still on screen, then leaves selection mode. */
    fun deleteSelected() {
        val ids = _selection.value.visible(sections.value)
        _selection.value = HistorySelection()
        viewModelScope.launch { for (id in ids) repository.deleteById(id) }
    }
}
