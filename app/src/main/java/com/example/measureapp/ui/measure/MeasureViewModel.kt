package com.example.measureapp.ui.measure

import android.os.SystemClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.ar.FrameController
import com.example.measureapp.data.local.entities.MeasurementEntity
import com.example.measureapp.data.models.MeasurementPoint
import com.example.measureapp.data.models.MeasurementType
import com.example.measureapp.data.models.Vector3
import com.example.measureapp.data.repository.MeasurementRepository
import com.example.measureapp.data.repository.PreferencesRepository
import com.example.measureapp.data.storage.ThumbnailStore
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import com.example.measureapp.engine.session.AreaMeasurement
import com.example.measureapp.engine.session.HeightMeasurement
import com.example.measureapp.engine.session.LineMeasurement
import com.example.measureapp.engine.session.MeasureMode
import com.example.measureapp.engine.session.Measurement
import com.example.measureapp.engine.session.MeasurementSession
import com.example.measureapp.engine.session.SessionEvent
import com.example.measureapp.ui.settings.ArDeviceStatus
import com.example.measureapp.ui.settings.DepthStatus
import com.example.measureapp.ui.toEngineUnits
import com.example.measureapp.ui.toUnitType
import com.google.ar.core.Frame
import com.google.ar.core.Session
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

enum class Feedback { LOCK, PLACE, COMPLETE, ERROR, CLEAR, COPY }

@HiltViewModel
class MeasureViewModel @Inject constructor(
    private val repository: MeasurementRepository,
    private val preferences: PreferencesRepository,
    private val thumbnails: ThumbnailStore,
    private val deviceStatus: ArDeviceStatus,
) : ViewModel() {

    private val session = MeasurementSession()
    val controller = FrameController(session)

    /** Bumped every AR frame; the overlay canvas reads it in its draw phase only. */
    val frameTick = mutableLongStateOf(0L)

    private val _ui = MutableStateFlow(MeasureUiState())
    val ui: StateFlow<MeasureUiState> = _ui.asStateFlow()

    private val _feedback = MutableSharedFlow<Feedback>(extraBufferCapacity = 16)
    val feedback: SharedFlow<Feedback> = _feedback.asSharedFlow()

    private val _thumbnailRequests = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val thumbnailRequests: SharedFlow<Long> = _thumbnailRequests.asSharedFlow()

    @Volatile var hapticsEnabled = true
        private set
    @Volatile var soundEnabled = false
        private set

    private val saved = SavedMeasurementIndex()
    private var autoSave = true
    private var units = Units.METRIC
    private var toastSeq = 0L

    init {
        viewModelScope.launch { preferences.unitType.collect { units = it.toEngineUnits(); controller.units = units; publish() } }
        viewModelScope.launch { preferences.edgeSnappingEnabled.collect { controller.edgesEnabled = it } }
        viewModelScope.launch { preferences.autoSaveEnabled.collect { autoSave = it } }
        viewModelScope.launch { preferences.hapticFeedbackEnabled.collect { hapticsEnabled = it } }
        viewModelScope.launch { preferences.soundEnabled.collect { soundEnabled = it } }
    }

    fun setDensity(density: Float) {
        controller.density = density
    }

    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int) {
        val lockChanged = controller.onFrame(arSession, frame, width, height, SystemClock.uptimeMillis())
        if (lockChanged && controller.lock != null && _ui.value.overlay == Overlay.NONE) emit(Feedback.LOCK)
        frameTick.longValue++
        publish()
    }

    fun onShutter() {
        if (_ui.value.overlay != Overlay.NONE) return
        handle(controller.place())
    }

    fun onUndo() = handle(controller.undo())
    fun onClear() = handle(controller.clear())
    fun onDone() = handle(controller.closeArea())

    fun onToolSelected(tool: ToolMode) {
        val mode = tool.toMeasureMode()
        if (mode == null) {
            openOverlay(Overlay.LEVEL)
            return
        }
        closeOverlay()
        handle(controller.setMode(mode))
    }

    fun openOverlay(overlay: Overlay) {
        _ui.update { it.copy(overlay = overlay) }
    }

    fun closeOverlay() {
        _ui.update { it.copy(overlay = Overlay.NONE) }
    }

    fun onReadoutCopied(text: String) {
        emit(Feedback.COPY)
        showToast("Copied", text)
    }

    fun onPhotoSaved() = showToast("Photo saved", "Pictures › Measure")

    fun onCaptureFailed() = emit(Feedback.ERROR)

    fun onThumbnailCaptured(entityId: Long, jpeg: ByteArray) {
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { thumbnails.write(entityId, jpeg) }
            repository.setImageUri(entityId, file.absolutePath)
        }
    }

    fun onNewArSession() {
        controller.resetForNewSession()
        saved.clear()
        publish()
    }

    fun onSessionConfigured(depthEnabled: Boolean) {
        deviceStatus.depth.value = if (depthEnabled) DepthStatus.AVAILABLE else DepthStatus.UNAVAILABLE
    }

    fun onSessionFailed(error: Exception) {
        Timber.e(error, "AR session failed")
        showToast("AR stopped working", "Close and reopen the app")
    }

    private fun handle(events: List<SessionEvent>) {
        for (e in events) {
            when (e) {
                is SessionEvent.PointAdded -> emit(Feedback.PLACE)
                is SessionEvent.Completed -> {
                    emit(Feedback.COMPLETE)
                    if (autoSave) persist(e.measurement)
                }
                is SessionEvent.Reopened -> saved.onReopened(e.measurement.id)?.let { id ->
                    viewModelScope.launch { repository.deleteById(id) }
                }
                SessionEvent.Cleared -> emit(Feedback.CLEAR)
                SessionEvent.Rejected -> emit(Feedback.ERROR)
                is SessionEvent.PointRemoved -> Unit
            }
        }
        publish()
    }

    private fun persist(m: Measurement) {
        val value = session.valueOf(m)
        val positions = m.pointIds.mapNotNull { session.position(it) }
        val (type, label) = when (m) {
            is LineMeasurement -> MeasurementType.POINT_TO_POINT to "Line"
            is HeightMeasurement -> MeasurementType.HEIGHT to "Height"
            is AreaMeasurement -> MeasurementType.AREA to "Area"
        }
        val formatted = if (m is AreaMeasurement) MeasureFormatter.area(value, units) else MeasureFormatter.distance(value, units)
        val entity = MeasurementEntity(
            type = type,
            value = value,
            unit = units.toUnitType(),
            rectangleArea = if (m is AreaMeasurement) value else null,
        )
        viewModelScope.launch {
            try {
                val entityId = repository.saveMeasurement(entity, positions.map { MeasurementPoint(Vector3(it.x, it.y, it.z)) })
                if (!saved.onSaved(m.id, entityId)) {
                    repository.deleteById(entityId)
                    return@launch
                }
                _thumbnailRequests.emit(entityId)
                showToast("Saved to History", "$label · ${formatted.text}")
            } catch (e: Exception) {
                Timber.e(e, "Saving measurement failed")
            }
        }
    }

    private fun publish() {
        val preview = session.livePreview()
        var perimeter: String? = null
        val readout = preview?.let { p ->
            val f = when (p.mode) {
                MeasureMode.AREA ->
                    if (session.draft.size >= 2) {
                        perimeter = p.perimeter?.let { MeasureFormatter.distance(it, units).text }
                        MeasureFormatter.area(p.value, units)
                    } else {
                        MeasureFormatter.distance(p.perimeter ?: 0f, units)
                    }
                else -> MeasureFormatter.distance(p.value, units)
            }
            Readout(f.value, f.unit)
        }
        val lock = controller.lock
        _ui.update {
            it.copy(
                mode = session.mode,
                phase = controller.phase,
                limitReason = controller.limitReason,
                lock = lock?.kind,
                draftSize = session.draft.size,
                readout = readout,
                perimeter = perimeter,
                hasContent = session.hasContent,
                shutterEnabled = controller.canPlace,
                shutterLocked = lock != null,
                showDone = session.mode == MeasureMode.AREA && session.draft.size >= 3,
            )
        }
    }

    private fun showToast(title: String, subtitle: String?) {
        val id = ++toastSeq
        _ui.update { it.copy(toast = ToastMessage(id, title, subtitle)) }
        viewModelScope.launch {
            delay(2_500)
            _ui.update { if (it.toast?.id == id) it.copy(toast = null) else it }
        }
    }

    private fun emit(f: Feedback) {
        _feedback.tryEmit(f)
    }
}
