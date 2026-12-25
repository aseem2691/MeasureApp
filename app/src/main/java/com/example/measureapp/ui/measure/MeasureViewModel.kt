package com.example.measureapp.ui.measure

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.measureapp.BuildConfig
import com.example.measureapp.ar.FrameController
import com.example.measureapp.ar.QaLog
import com.example.measureapp.ar.ThermalGovernor
import com.example.measureapp.ar.ml.SmartSuggestions
import com.example.measureapp.ar.perception.SnapshotDump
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
import dagger.hilt.android.qualifiers.ApplicationContext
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
    @ApplicationContext context: Context,
) : ViewModel() {

    private val session = MeasurementSession()
    val controller = FrameController(
        session,
        SmartSuggestions(context),
        if (BuildConfig.DEBUG) context.getExternalFilesDir("snaps")?.let(::SnapshotDump) else null,
    )
    private val thermal = ThermalGovernor(context)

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
    private var hotNoticeShown = false

    init {
        viewModelScope.launch { preferences.unitType.collect { units = it.toEngineUnits(); controller.units = units; publish() } }
        viewModelScope.launch { preferences.edgeSnappingEnabled.collect { controller.edgesEnabled = it } }
        viewModelScope.launch { preferences.rectangleDetectionEnabled.collect { controller.rectanglesEnabled = it } }
        viewModelScope.launch { preferences.smartMeasureEnabled.collect { controller.objectsEnabled = it } }
        viewModelScope.launch { preferences.personDetectionEnabled.collect { controller.personEnabled = it } }
        viewModelScope.launch { preferences.autoSaveEnabled.collect { autoSave = it } }
        viewModelScope.launch { preferences.hapticFeedbackEnabled.collect { hapticsEnabled = it } }
        viewModelScope.launch { preferences.soundEnabled.collect { soundEnabled = it } }
        thermal.start(viewModelScope)
        viewModelScope.launch {
            thermal.level.collect { level ->
                controller.performance = level
                if (level.smartPaused && !hotNoticeShown) {
                    hotNoticeShown = true
                    showToast("Phone is hot, so smart detection is paused", "Measuring still works")
                } else if (!level.smartPaused) {
                    hotNoticeShown = false
                }
            }
        }
    }

    fun setDensity(density: Float) {
        controller.density = density
    }

    fun onFrame(arSession: Session, frame: Frame, width: Int, height: Int) {
        val lockChanged = controller.onFrame(arSession, frame, width, height, SystemClock.uptimeMillis())
        if (lockChanged && controller.lock != null && _ui.value.overlay == Overlay.NONE) emit(Feedback.LOCK)
        if (controller.depthWorking && deviceStatus.depth.value != DepthStatus.AVAILABLE) deviceStatus.depth.value = DepthStatus.AVAILABLE
        frameTick.longValue++
        publish()
    }

    fun onShutterPressed() = controller.holdAim()

    fun onShutter() {
        if (_ui.value.overlay != Overlay.NONE) return
        if (!controller.canPlace && !controller.rectangleOffer) {
            emit(Feedback.ERROR)
            val (title, subtitle) = StatusCopyBuilder.tapHint(_ui.value)
            showToast(title, subtitle, hint = true)
            return
        }
        handle(controller.place())
    }

    fun onUndo() = handle(controller.undo())
    fun onClear() = handle(controller.clear())
    fun onDone() = handle(controller.closeArea())

    fun onSuggestionTapped() {
        when (val s = controller.suggestion) {
            is SmartSuggestions.Suggestion.PersonHeight -> if (s.stable) savePersonHeight(s.heightMeters)
            is SmartSuggestions.Suggestion.ObjectWidth -> handle(controller.applyObjectSuggestion())
            null -> Unit
        }
    }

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
        controller.smartPaused = true
        _ui.update { it.copy(overlay = overlay) }
    }

    fun closeOverlay() {
        controller.smartPaused = false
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
        deviceStatus.depth.value = if (depthEnabled) DepthStatus.UNKNOWN else DepthStatus.UNAVAILABLE
    }

    fun onSessionFailed(error: Exception) {
        Timber.e(error, "AR session failed")
        emit(Feedback.ERROR)
        _ui.update { it.copy(sessionFailed = true) }
    }

    /** Remounts the AR view: the old ARSceneView destroys itself on detach and frees the camera. */
    fun restartAr() {
        _ui.update { it.copy(sessionFailed = false, arGeneration = it.arGeneration + 1) }
    }

    override fun onCleared() {
        thermal.stop()
        controller.close()
    }

    private fun handle(events: List<SessionEvent>) {
        for (e in events) {
            when (e) {
                is SessionEvent.PointAdded -> emit(Feedback.PLACE)
                is SessionEvent.Completed -> {
                    emit(Feedback.COMPLETE)
                    QaLog.measurement(e.measurement.javaClass.simpleName, session.valueOf(e.measurement))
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
                val toastId = showToast("Saved to History", "$label · ${formatted.text}")
                controller.requestLabel { name ->
                    if (name != null) {
                        viewModelScope.launch { repository.setLabel(entityId, name) }
                        updateToast(toastId, "$name · ${formatted.text}")
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Saving measurement failed")
            }
        }
    }

    private fun savePersonHeight(heightMeters: Float) {
        val formatted = MeasureFormatter.distance(heightMeters, units)
        viewModelScope.launch {
            try {
                repository.saveMeasurement(
                    MeasurementEntity(type = MeasurementType.PERSON_HEIGHT, value = heightMeters, unit = units.toUnitType(), label = "Person"),
                    emptyList(),
                )
                emit(Feedback.COMPLETE)
                showToast("Saved to History", "Person · ${formatted.text}")
            } catch (e: Exception) {
                Timber.e(e, "Saving person height failed")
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
        val suggestion = when (val s = controller.suggestion) {
            is SmartSuggestions.Suggestion.ObjectWidth -> SuggestionUi("Measure its width · ${MeasureFormatter.distance(s.widthMeters, units).text}", true)
            is SmartSuggestions.Suggestion.PersonHeight -> {
                val h = MeasureFormatter.distance(s.heightMeters, units).text
                SuggestionUi(if (s.stable) "Person · $h · tap to save" else "Person · $h", s.stable)
            }
            null -> null
        }
        val lock = controller.lock
        val rectangleOffer = controller.rectangleOffer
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
                shutterLocked = lock != null || rectangleOffer,
                showDone = session.mode == MeasureMode.AREA && session.draft.size >= 3,
                suggestion = suggestion,
                rectangleOffer = rectangleOffer,
                detectedObject = (controller.suggestion as? SmartSuggestions.Suggestion.ObjectWidth)?.let { s -> detectedName(s.category) },
            )
        }
    }

    private fun showToast(title: String, subtitle: String?, hint: Boolean = false): Long {
        val id = ++toastSeq
        _ui.update { it.copy(toast = ToastMessage(id, title, subtitle, hint)) }
        viewModelScope.launch {
            delay(2_500)
            _ui.update { if (it.toast?.id == id) it.copy(toast = null) else it }
        }
        return id
    }

    /** Swaps in a better subtitle (the ML label) if that toast is still showing. */
    private fun updateToast(id: Long, subtitle: String) {
        _ui.update { state -> state.toast?.takeIf { it.id == id }?.let { state.copy(toast = it.copy(subtitle = subtitle)) } ?: state }
    }

    private fun emit(f: Feedback) {
        _feedback.tryEmit(f)
    }
}
