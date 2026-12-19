package com.autoframer.app.ui

import androidx.activity.ComponentActivity
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoframer.app.ActivityBridge
import com.autoframer.app.AutoFramerViewModel
import com.autoframer.app.ui.theme.CropYellow
import com.autoframer.core.fsm.CameraState
import com.autoframer.core.look.LookPreset
import kotlin.math.abs

/**
 * The whole camera UX: viewfinder + yellow crop overlay + zoom controls +
 * state machine driven actions + style sheet + grade/save flow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(viewModel: AutoFramerViewModel, requestPermission: () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val lifecycleOwner = LocalLifecycleOwner.current

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = ActivityBridge.lifecycleHook(context, viewModel)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.attach(activity, previewView)
        requestPermission()
    }

    // Live GPU grading on the viewfinder surface.
    LaunchedEffect(ui.look) { viewModel.refreshPreviewGrading() }

    var sheetOpen by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (ui.state == CameraState.GRADING || ui.state == CameraState.SAVED) {
            ReviewContent(viewModel, ui)
        } else {
            // --- viewfinder + gestures (pinch = manual zoom, double-tap = AUTO) ---
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            if (abs(zoom - 1f) > 0.01f) viewModel.onPinchZoom(zoom)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { viewModel.onZoomAuto() })
                    },
            ) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )

                // --- yellow crop overlay ---
                CropOverlay(
                    rect = ui.candidate,
                    locked = ui.state == CameraState.LOCKED_CROP,
                    frameSize = ui.frameSize,
                    mirrored = ui.mirrored,
                    onAdjusted = viewModel::onUserAdjusted,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // --- status line (incl. AI pick score and quality badges) ---
            Text(
                text = statusLine(ui),
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 32.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )

            // --- controls ---
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // --- zoom row: AUTO (auto zoom-to-crop) + live ratio + quick jumps ---
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !ui.manualZoom,
                        onClick = viewModel::onZoomAuto,
                        label = { Text("AUTO") },
                    )
                    FilterChip(
                        selected = ui.manualZoom,
                        onClick = { viewModel.onZoomTo(ui.zoomRatio) },
                        label = { Text(String.format(java.util.Locale.US, "%.1f\u00d7", ui.zoomRatio)) },
                    )
                    if (ui.zoomMax >= 1.9f) {
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.onZoomTo(2f) },
                            label = { Text("2\u00d7") },
                        )
                    }
                    if (ui.zoomMax >= 2.9f) {
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.onZoomTo(3f) },
                            label = { Text("3\u00d7") },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LookPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = ui.look == preset,
                            onClick = { viewModel.onLookChange(preset) },
                            label = { Text(preset.label) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ui.state == CameraState.CANDIDATE_READY || ui.state == CameraState.LOCKED_CROP) {
                        Button(onClick = viewModel::onLockToggle) {
                            Text(if (ui.state == CameraState.LOCKED_CROP) "Unlock" else "Lock")
                        }
                    }
                    Button(
                        onClick = viewModel::onShutter,
                        enabled = ui.state != CameraState.CAPTURING,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = CropYellow),
                    ) {
                        Text(if (ui.state == CameraState.CAPTURING) "…" else "Capture")
                    }
                }
            }
        }

        // --- processing / message overlays ---
        if (ui.processing) {
            CircularProgressIndicator(color = CropYellow, modifier = Modifier.align(Alignment.Center))
        }
        ui.message?.let { msg ->
            Text(
                text = msg,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(2200)
                viewModel.clearMessage()
            }
        }

        if (sheetOpen) {
            ModalBottomSheet(onDismissRequest = { sheetOpen = false }) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Color styles", color = Color.White)
                    LookPreset.entries.forEach { preset ->
                        Column {
                            Text(preset.label, color = CropYellow)
                            Text(preset.description, color = Color.LightGray)
                        }
                        FilterChip(
                            selected = ui.look == preset,
                            onClick = {
                                viewModel.onLookChange(preset)
                                sheetOpen = false
                            },
                            label = { Text(if (ui.look == preset) "Active" else "Use") },
                        )
                    }
                }
            }
        }
    }
}

/** Status text: FSM guidance + AI pick score + active quality flags. */
private fun statusLine(ui: AutoFramerViewModel.UiState): String {
    val base = when {
        !ui.modelsAvailable -> "ML models missing — using fallback framing"
        ui.state == CameraState.SCANNING -> "Scanning\u2026"
        ui.state == CameraState.CANDIDATE_READY -> "Candidate locked on subject — tap Lock to fix it"
        ui.state == CameraState.LOCKED_CROP -> "Crop locked — drag to adjust, shutter to capture"
        else -> "Point at a subject"
    }
    val ai = ui.aestheticScore?.let {
        " | AI pick " + String.format(java.util.Locale.US, "%.1f", 1f + 9f * it) + "/10"
    }
    val hdr = if (ui.hdrActive) " | HDR" else ""
    return base + (ai ?: "") + hdr
}

@Composable
private fun ReviewContent(viewModel: AutoFramerViewModel, ui: AutoFramerViewModel.UiState) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val graded = ui.gradedPreview
        if (graded != null) {
            Image(
                bitmap = graded.asImageBitmap(),
                contentDescription = "Graded capture",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        } else {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CropYellow, modifier = Modifier.size(48.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LookPreset.entries.forEach { preset ->
                FilterChip(
                    selected = ui.look == preset,
                    onClick = { viewModel.onLookChange(preset) },
                    label = { Text(preset.label) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = viewModel::onRetake) { Text("Retake") }
            Button(
                onClick = { viewModel.onSave(context) },
                enabled = ui.state == CameraState.GRADING && !ui.processing,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = CropYellow),
            ) { Text("Save to gallery") }
        }
    }
}
