package com.example.measureapp.ui.measure

import android.content.Intent
import android.media.MediaActionSound
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.measureapp.ar.ArSessionSetup
import com.example.measureapp.ar.SnapshotCapture
import com.example.measureapp.engine.overlay.OverlayFrames
import com.example.measureapp.ui.components.CoachCard
import com.example.measureapp.ui.components.GlassIconButton
import com.example.measureapp.ui.components.GlassTextButton
import com.example.measureapp.ui.components.LaserCircleButton
import com.example.measureapp.ui.components.ModeSwitcher
import com.example.measureapp.ui.components.Shutter
import com.example.measureapp.ui.components.StatusCapsule
import com.example.measureapp.ui.components.SuggestionPill
import com.example.measureapp.ui.components.ToastPill
import com.example.measureapp.ui.components.glass
import com.example.measureapp.ui.history.HistoryScreen
import com.example.measureapp.ui.level.LevelScreen
import com.example.measureapp.ui.settings.SettingsScreen
import com.example.measureapp.ui.theme.MeasureColors
import com.example.measureapp.ui.theme.MeasureType
import com.google.ar.core.Config
import io.github.sceneview.ar.ARSceneView
import kotlinx.coroutines.launch

@Composable
fun MeasureScreen(viewModel: MeasureViewModel) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val overlayLayer = rememberGraphicsLayer()
    val capture = remember { SnapshotCapture(context.applicationContext) }
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var sceneView by remember { mutableStateOf<ARSceneView?>(null) }
    val density = LocalDensity.current.density
    LaunchedEffect(density) { viewModel.setDensity(density) }

    FeedbackEffect(viewModel, view)
    LaunchedEffect(viewModel, sceneView) {
        val sv = sceneView ?: return@LaunchedEffect
        viewModel.thumbnailRequests.collect { entityId ->
            val scene = capture.captureScene(sv) ?: return@collect
            val overlay = runCatching { overlayLayer.toImageBitmap().asAndroidBitmap() }.getOrNull()
            viewModel.onThumbnailCaptured(entityId, capture.thumbnailJpeg(capture.composite(scene, overlay)))
        }
    }

    Box(Modifier.fillMaxSize().background(MeasureColors.Ink950)) {
        key(ui.arGeneration) { ArViewport(viewModel) { sceneView = it } }
        if (ui.overlay == Overlay.NONE) {
            OverlayCanvas(viewModel.controller.frames, viewModel.frameTick, overlayLayer)
            MeasureChrome(
                ui = ui,
                onSettings = { viewModel.openOverlay(Overlay.SETTINGS) },
                onUndo = viewModel::onUndo,
                onClear = viewModel::onClear,
                onReadoutClick = { text ->
                    clipboard.setText(AnnotatedString(text))
                    viewModel.onReadoutCopied(text)
                },
                onTool = viewModel::onToolSelected,
                onHistory = { viewModel.openOverlay(Overlay.HISTORY) },
                onShutter = viewModel::onShutter,
                onShutterPressed = viewModel::onShutterPressed,
                onDone = viewModel::onDone,
                onSuggestion = viewModel::onSuggestionTapped,
                onRestart = viewModel::restartAr,
                onCapture = {
                    scope.launch {
                        val sv = sceneView
                        val scene = sv?.let { capture.captureScene(it) }
                        if (scene == null) {
                            viewModel.onCaptureFailed()
                            return@launch
                        }
                        val overlay = runCatching { overlayLayer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                        val uri = capture.saveToGallery(capture.composite(scene, overlay))
                        if (uri == null) {
                            viewModel.onCaptureFailed()
                            return@launch
                        }
                        viewModel.onPhotoSaved()
                        val share = Intent(Intent.ACTION_SEND)
                            .setType("image/jpeg")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(share, "Share measurement"))
                    }
                },
            )
        }
        OverlayHost(visible = ui.overlay == Overlay.HISTORY) { HistoryScreen(onBack = viewModel::closeOverlay) }
        OverlayHost(visible = ui.overlay == Overlay.SETTINGS) { SettingsScreen(onBack = viewModel::closeOverlay) }
        OverlayHost(visible = ui.overlay == Overlay.LEVEL) {
            LevelScreen(onToolSelected = viewModel::onToolSelected, onSettings = { viewModel.openOverlay(Overlay.SETTINGS) })
        }
    }
    BackHandler(enabled = ui.overlay != Overlay.NONE) { viewModel.closeOverlay() }
}

@Composable
private fun OverlayHost(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 16 },
        exit = fadeOut() + slideOutVertically { it / 16 },
    ) { content() }
}

@Composable
private fun ArViewport(viewModel: MeasureViewModel, onCreated: (ARSceneView) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            lateinit var sceneView: ARSceneView
            sceneView = ARSceneView(
                context = ctx,
                sessionCameraConfig = ArSessionSetup::chooseCameraConfig,
                sessionConfiguration = { session, config ->
                    ArSessionSetup.configure(session, config)
                    viewModel.onSessionConfigured(config.depthMode == Config.DepthMode.AUTOMATIC)
                },
                onSessionUpdated = { session, frame -> viewModel.onFrame(session, frame, sceneView.width, sceneView.height) },
            )
            sceneView.lifecycle = lifecycle
            sceneView.planeRenderer.isEnabled = false
            sceneView.onSessionFailed = { e -> viewModel.onSessionFailed(e) }
            viewModel.onNewArSession()
            onCreated(sceneView)
            sceneView
        },
        // Restart AR swaps the view; SceneView.destroy() is idempotent and frees the camera.
        onRelease = { it.destroy() },
    )
}

@Composable
internal fun OverlayCanvas(frames: OverlayFrames, tick: MutableLongState, layer: GraphicsLayer) {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val renderer = remember(measurer) { OverlayRenderer(measurer) }
    Spacer(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                tick.longValue // redraw every AR frame without recomposing
                // Record with a plain Density: the node DrawScope's own record() makes the inner
                // scope's density delegate back to itself (StackOverflowError on first read).
                layer.record(Density(density, fontScale), layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) {
                    renderer.draw(this, frames.front)
                }
                drawLayer(layer)
            },
    )
}

@Composable
private fun MeasureChrome(
    ui: MeasureUiState,
    onSettings: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onReadoutClick: (String) -> Unit,
    onTool: (ToolMode) -> Unit,
    onHistory: () -> Unit,
    onShutter: () -> Unit,
    onShutterPressed: () -> Unit,
    onDone: () -> Unit,
    onCapture: () -> Unit,
    onSuggestion: () -> Unit,
    onRestart: () -> Unit,
) {
    val copy = StatusCopyBuilder.build(ui)
    var lastToast by remember { mutableStateOf(ui.toast) }
    LaunchedEffect(ui.toast) { if (ui.toast != null) lastToast = ui.toast }

    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(Icons.Rounded.Tune, "Settings", onSettings)
            if (ui.hasContent) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconButton(Icons.AutoMirrored.Rounded.Undo, "Undo last point", onUndo)
                    GlassTextButton("Clear", onClear)
                }
            }
        }

        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusCapsule(copy, onReadoutClick = { onReadoutClick(copy.title) })
            ui.suggestion?.let { SuggestionPill(it.text, it.tappable, onSuggestion) }
            AnimatedVisibility(visible = ui.toast != null, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut()) {
                (ui.toast ?: lastToast)?.let { ToastPill(it.title, it.subtitle, hint = it.hint) }
            }
        }

        if (ui.sessionFailed) {
            RestartCard(onRestart, Modifier.align(Alignment.Center))
        } else if (ui.showCoach) {
            CoachCard(
                "Sweep slowly across a table or the floor. Wood, fabric and tiles work best.",
                Icons.Rounded.PhoneAndroid,
                Modifier.align(Alignment.Center).padding(top = 160.dp),
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ModeSwitcher(selected = ui.toolMode, onSelect = onTool)
            Spacer(Modifier.height(26.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(Icons.AutoMirrored.Rounded.FormatListBulleted, "History", onHistory, size = 52.dp)
                Shutter(enabled = ui.shutterEnabled, locked = ui.shutterLocked, onClick = onShutter, onPress = onShutterPressed)
                if (ui.showDone) {
                    LaserCircleButton(contentDescription = "Finish shape", onClick = onDone)
                } else {
                    GlassIconButton(Icons.Rounded.PhotoCamera, "Save photo", onCapture, size = 52.dp)
                }
            }
        }
    }
}

/** Spec §10 "Session failure": the AR view can be rebuilt without leaving the app. */
@Composable
private fun RestartCard(onRestart: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.width(280.dp).glass(RoundedCornerShape(20.dp), strong = true).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("AR stopped working", style = MeasureType.Headline, color = MeasureColors.Paper)
        Spacer(Modifier.height(4.dp))
        Text(
            "The camera or AR session ran into a problem",
            style = MeasureType.Caption,
            color = MeasureColors.Mist,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Restart AR",
            style = MeasureType.Title,
            color = MeasureColors.LaserInk,
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(MeasureColors.Laser)
                .clickable(role = Role.Button, onClick = onRestart)
                .padding(horizontal = 22.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun FeedbackEffect(viewModel: MeasureViewModel, view: View) {
    val sound = remember { MediaActionSound().apply { load(MediaActionSound.FOCUS_COMPLETE) } }
    DisposableEffect(Unit) { onDispose { sound.release() } }
    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { f ->
            if (viewModel.hapticsEnabled) {
                view.performHapticFeedback(
                    when (f) {
                        Feedback.LOCK -> HapticFeedbackConstants.CLOCK_TICK
                        Feedback.PLACE -> HapticFeedbackConstants.VIRTUAL_KEY
                        Feedback.COMPLETE -> HapticFeedbackConstants.CONFIRM
                        Feedback.ERROR -> HapticFeedbackConstants.REJECT
                        Feedback.CLEAR -> HapticFeedbackConstants.LONG_PRESS
                        Feedback.COPY -> HapticFeedbackConstants.CONTEXT_CLICK
                    },
                )
            }
            if (viewModel.soundEnabled && f == Feedback.PLACE) sound.play(MediaActionSound.FOCUS_COMPLETE)
        }
    }
}
