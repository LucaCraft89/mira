// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import android.Manifest
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.graphics.toArgb
import io.github.lucacraft89.mira.core.scanner.OverlayStyle
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import io.github.lucacraft89.mira.scan.debug.DeviceInfo
import io.github.lucacraft89.mira.scan.debug.DebugReport
import io.github.lucacraft89.mira.scan.debug.DebugQuadsLayer
import io.github.lucacraft89.mira.scan.debug.DebugOverlay
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.DebugQuads
import io.github.lucacraft89.mira.BuildConfig
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.SurfaceRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Everything the stateless screen can ask for. */
class ScanActions(
    val onOpenHistory: () -> Unit,
    val onOpenCreate: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onViewSize: (Int, Int) -> Unit,
    val onPinch: (Float) -> Unit,
    val onTapFocus: (Float, Float) -> Unit,
    val onLabelTapped: (String) -> Unit,
    val onTorch: (Boolean) -> Unit,
    val onSwitchCamera: () -> Unit,
    val onZoom: (Float) -> Unit,
    val onGallery: () -> Unit,
    val onGrantCamera: () -> Unit,
    val onOpenAppSettings: () -> Unit,
    val dock: DockCallbacks,
    val onBatchMode: (Boolean) -> Unit = {},
    val onOpenBatch: () -> Unit = {},
)

/** The scanner home screen: camera, AR overlay, dock and controls, wired to a [ScanViewModel]. */
@Composable
fun ScanScreen(
    onOpenHistory: () -> Unit,
    onOpenCreate: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenBatch: () -> Unit = {},
    viewModel: ScanViewModel = viewModel(
        factory = ScanViewModel.Factory(LocalContext.current, remember { InMemorySettings() }),
    ),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val debugStats by viewModel.debugStats.collectAsStateWithLifecycle()
    val debugQuads by viewModel.debugQuads.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val surfaceRequest by remember(controller) {
        controller?.surfaceRequest ?: MutableStateFlow<SurfaceRequest?>(null)
    }.collectAsStateWithLifecycle()

    val notify by rememberUpdatedState<(ScanMessage) -> Unit> { message ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(resources.getString(message.stringRes()))
        }
    }
    val launcher = remember(context, viewModel) { ActionLauncher(context, viewModel.settings) { notify(it) } }

    // Camera lifetime == screen lifetime.
    DisposableEffect(viewModel) {
        viewModel.acquire()
        onDispose { viewModel.release() }
    }
    // Keep the screen awake while the scanner is visible.
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Permission flow.
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    var requestedBefore by rememberSaveable { mutableStateOf(false) }
    var rationale by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        requestedBefore = true
        rationale = context.findActivity()?.let {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
        } ?: false
    }
    LifecycleResumeEffect(Unit) {
        granted = hasCameraPermission(context)
        onPauseOrDispose { }
    }
    val permission = cameraPermissionUi(granted, requestedBefore, rationale)
    LaunchedEffect(permission) {
        if (permission == CameraPermissionUi.AskFirst) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    LaunchedEffect(controller, granted) {
        if (granted) controller?.start(lifecycleOwner)
    }

    // Theme colours for the outlines that are drawn inside the camera frame.
    val dockedColor = MaterialTheme.colorScheme.primary.toArgb()
    val density = LocalDensity.current.density
    LaunchedEffect(controller, dockedColor, density) {
        controller?.setOverlayStyle(OverlayStyle(dockedColor = dockedColor, otherColor = 0xD9FFFFFF.toInt(), density = density))
    }

    // Back leaves a picked image and returns to the camera instead of leaving the screen.
    androidx.activity.compose.BackHandler(enabled = state.galleryImage != null) { viewModel.closeGallery() }

    // One-shot tracker events and view-model effects.
    LaunchedEffect(state.events) { viewModel.handleEvents(state.events) }
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ScanEffect.Haptic -> view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                is ScanEffect.Fido -> launcher.openFido(effect.text)
                is ScanEffect.Message -> notify(effect.message)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        viewModel.onImagePicked(uri)
    }

    val actions = remember(viewModel, launcher, onOpenHistory, onOpenCreate, onOpenSettings, onOpenBatch) {
        ScanActions(
            onBatchMode = viewModel::setBatchMode,
            onOpenBatch = onOpenBatch,
            onOpenHistory = onOpenHistory,
            onOpenCreate = onOpenCreate,
            onOpenSettings = onOpenSettings,
            onViewSize = { w, h -> viewModel.controller.value?.setViewSize(w, h) },
            onPinch = { viewModel.controller.value?.pinchZoom(it) },
            onTapFocus = { x, y -> viewModel.controller.value?.focusAt(x, y) },
            onLabelTapped = viewModel::onLabelTapped,
            onTorch = { viewModel.controller.value?.setTorch(it) },
            onSwitchCamera = { viewModel.controller.value?.toggleCamera() },
            onZoom = { viewModel.controller.value?.setZoomRatio(it) },
            onGallery = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onGrantCamera = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            onOpenAppSettings = { launcher.openAppSettings() },
            dock = DockCallbacks(
                onPrimary = { viewModel.uiState.value.dock?.let(launcher::perform) },
                onCopy = { viewModel.uiState.value.dock?.let { launcher.copy(it.copyText, it.sensitive) } },
                onShare = { viewModel.uiState.value.dock?.let { launcher.share(it.shareText) } },
                onCopyRaw = { viewModel.uiState.value.dock?.let { launcher.copy(it.raw, it.sensitive) } },
                onShareRaw = { viewModel.uiState.value.dock?.let { launcher.share(it.raw) } },
                onDismiss = viewModel::dismiss,
                onNextGalleryCode = viewModel::cycleGallery,
            ),
        )
    }

    ScanScreenContent(
        debugStats = debugStats,
        debugQuads = debugQuads,
        onTuning = viewModel::setTuning,
        onCopyReport = {
            val report = DebugReport.build(
                debugStats, state.tuning,
                DeviceInfo(android.os.Build.MODEL, android.os.Build.VERSION.SDK_INT, BuildConfig.VERSION_NAME),
            )
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Mira tracking report", report))
            notify(ScanMessage.COPIED)
        },
        state = state,
        permission = permission,
        surfaceRequest = surfaceRequest,
        snackbarHostState = snackbar,
        actions = actions,
        modifier = modifier,
    )
}

/** Stateless layout: portrait = bottom dock, landscape / wide = side rail. */
@Composable
fun ScanScreenContent(
    state: ScanUiState,
    permission: CameraPermissionUi,
    surfaceRequest: SurfaceRequest?,
    snackbarHostState: SnackbarHostState,
    actions: ScanActions,
    modifier: Modifier = Modifier,
    debugStats: DebugStats = DebugStats(),
    debugQuads: DebugQuads = DebugQuads(),
    onTuning: (TrackingTuning) -> Unit = {},
    onCopyReport: () -> Unit = {},
    viewfinderBackdrop: (@Composable BoxScope.() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val holder = remember { DockHolder() }
    state.dock?.let { holder.model = it }
    // Batch mode swaps the dock for the tray (a picked image still gets the dock, so its codes can be opened).
    val batchTray = state.batch != null && !state.fromGallery
    val dockVisible = state.dock != null && !batchTray
    var confirmExitBatch by remember { mutableStateOf(false) }
    val exitBatch = {
        if (state.batch?.entries?.isNotEmpty() == true) confirmExitBatch = true else actions.onBatchMode(false)
    }
    val cameraGranted = permission == CameraPermissionUi.Granted
    val inGallery = state.galleryImage != null
    // Camera-only chrome (controls, zoom, idle hint) is hidden while a picked image is shown.
    val liveUi = cameraGranted && !inGallery
    val topInsetPx = with(density) { WindowInsets.statusBars.getTop(density) + 84.dp.toPx() }

    BoxWithConstraints(modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        val maxH = maxHeight
        val rail = useSideRail(maxWidth.value, maxHeight.value)

        if (state.galleryImage != null) {
            GalleryViewer(image = state.galleryImage, onSelect = actions.onLabelTapped, topInsetPx = topInsetPx)
        } else if (cameraGranted) {
            ScanViewfinder(
                surfaceRequest = surfaceRequest,
                onViewSize = actions.onViewSize,
                onPinch = actions.onPinch,
                onTapFocus = actions.onTapFocus,
                backdrop = viewfinderBackdrop,
            ) {
                ArOverlay(
                    overlays = state.overlays,
                    phase = state.phase,
                    onLabelTapped = actions.onLabelTapped,
                    topInsetPx = topInsetPx,
                    motion = state.motion,
                    prediction = state.tuning.prediction,
                    leadMs = state.tuning.leadMs,
                    smootherOmega = state.tuning.smootherOmega,
                    inertial = state.tuning.inertial,
                    displayLatencyMs = state.tuning.displayLatencyMs,
                    // Outlines live inside the camera frame when that is on; in debug mode both show (green = in-frame).
                    drawOutline = !state.tuning.frameOverlay || state.tuning.debugEnabled,
                )
                if (state.tuning.debugEnabled) DebugQuadsLayer(debugQuads)
            }
        } else {
            CameraPermissionPrompt(
                state = permission,
                onGrant = actions.onGrantCamera,
                onOpenSettings = actions.onOpenAppSettings,
                modifier = Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 480.dp),
            )
        }

        if (state.tuning.debugEnabled && !inGallery) {
            // Capped and scrollable so the expanded panel never runs off small screens.
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start))
                    .padding(top = 72.dp, start = 8.dp)
                    .heightIn(max = maxH * 0.55f)
                    .verticalScroll(rememberScrollState()),
            ) {
                DebugOverlay(debugStats, state.tuning, onTuning, onCopyReport)
            }
        }

        ScanToolbar(
            onOpenHistory = actions.onOpenHistory,
            onOpenCreate = actions.onOpenCreate,
            onOpenSettings = actions.onOpenSettings,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(top = 8.dp),
        )

        if (liveUi) {
            ScanModeSwitch(
                batch = state.batch != null,
                onBatch = { on -> if (on) actions.onBatchMode(true) else exitBatch() },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(top = 72.dp),
            )
        }

        if (liveUi && state.phase == OverlayPhase.Idle && !dockVisible && !batchTray) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
            ) {
                Text(
                    stringResource(R.string.scan_idle_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        if (rail) {
            // Controls on the start edge, dock as a rail on the end edge.
            if (liveUi) {
                ScanControlButtons(
                    camera = state.camera,
                    onTorch = actions.onTorch,
                    onSwitchCamera = actions.onSwitchCamera,
                    onGallery = actions.onGallery,
                    vertical = true,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                        .padding(start = 16.dp),
                )
            }
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Bottom))
                    .padding(start = 16.dp, bottom = 12.dp)
                    .widthIn(max = 360.dp),
            ) {
                SnackbarHost(snackbarHostState)
                if (liveUi) ZoomSlider(state.camera, actions.onZoom, Modifier.fillMaxWidth())
            }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(388.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                    .padding(end = 12.dp, top = 72.dp, bottom = 12.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (batchTray) {
                    state.batch?.let { BatchTray(it, onReview = actions.onOpenBatch, onExit = exitBatch, modifier = Modifier.fillMaxWidth()) }
                }
                AnimatedVisibility(
                    visible = dockVisible,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                ) {
                    holder.model?.let { m ->
                        ScanDock(
                            model = m,
                            galleryPosition = state.galleryPosition,
                            fromGallery = state.fromGallery,
                            sideRail = true,
                            callbacks = actions.dock,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SnackbarHost(snackbarHostState)
                if (liveUi) {
                    ScanControlButtons(
                        camera = state.camera,
                        onTorch = actions.onTorch,
                        onSwitchCamera = actions.onSwitchCamera,
                        onGallery = actions.onGallery,
                        vertical = false,
                        modifier = Modifier.align(Alignment.End).padding(end = 16.dp, bottom = 12.dp),
                    )
                    ZoomSlider(state.camera, actions.onZoom, Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp))
                }
                if (batchTray) {
                    state.batch?.let {
                        BatchTray(
                            it, onReview = actions.onOpenBatch, onExit = exitBatch,
                            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = dockVisible,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    holder.model?.let { m ->
                        ScanDock(
                            model = m,
                            galleryPosition = state.galleryPosition,
                            fromGallery = state.fromGallery,
                            sideRail = false,
                            callbacks = actions.dock,
                            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = maxH * 0.62f),
                            insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
                        )
                    }
                }
                if (!dockVisible) {
                    androidx.compose.foundation.layout.Spacer(
                        Modifier.padding(bottom = 12.dp).windowInsetsBottomHeight(WindowInsets.safeDrawing),
                    )
                }
            }
        }

        if (confirmExitBatch) {
            ConfirmExitBatchDialog(
                count = state.batch?.distinct ?: 0,
                onConfirm = { confirmExitBatch = false; actions.onBatchMode(false) },
                onDismiss = { confirmExitBatch = false },
            )
        }
    }
}

@Composable
private fun ConfirmExitBatchDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_exit_title)) },
        text = { Text(androidx.compose.ui.res.pluralStringResource(R.plurals.batch_exit_body, count, count)) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm) { Text(stringResource(R.string.batch_exit_confirm)) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.batch_exit_keep)) }
        },
    )
}

private class DockHolder {
    var model: DockUiModel? = null
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
