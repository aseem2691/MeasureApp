package com.example.measureapp.ui.settings

import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class DepthStatus { UNKNOWN, AVAILABLE, UNAVAILABLE }

/** What the running AR session learned about this phone; shown in Settings › This phone. */
@Singleton
class ArDeviceStatus @Inject constructor() {
    val depth = MutableStateFlow(DepthStatus.UNKNOWN)
}
