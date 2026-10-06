package com.example.measureapp.ui.level

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class LevelViewModel @Inject constructor(sensor: LevelSensor) : ViewModel() {
    private val zero = MutableStateFlow<LevelZero?>(null)
    private val latest = FloatArray(3)

    val reading: StateFlow<LevelReading> =
        combine(sensor.gravity().onEach { it.copyInto(latest) }, zero) { g, z -> LevelMath.read(g[0], g[1], g[2], z) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), LevelReading.NONE)

    val isZeroed: StateFlow<Boolean> = zero.map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), false)

    fun toggleZero() {
        zero.value = if (zero.value == null) LevelMath.zeroFor(latest[0], latest[1], latest[2]) else null
    }
}
