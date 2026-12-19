package com.autoframer.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.camera.view.PreviewView
import com.autoframer.camera.CameraController
import com.autoframer.vision.useFrame
import com.autoframer.core.camera.LensSelector
import com.autoframer.core.camera.ZoomCropMapper
import com.autoframer.core.camera.ZoomMath
import com.autoframer.core.fsm.CameraState
import com.autoframer.core.fsm.CameraStateMachine
import com.autoframer.core.fsm.CandidateStabilizer
import com.autoframer.core.fsm.Event
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import com.autoframer.core.look.LookPreset
import com.autoframer.core.lut.Lut3D
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.core.thermal.ThermalLevel
import com.autoframer.core.thermal.ThermalPolicy
import com.autoframer.grading.FullResolutionExporter
import com.autoframer.grading.PreviewGrader
import com.autoframer.vision.AnalysisFrame
import com.autoframer.vision.BitmapPool
import com.autoframer.vision.BestPictureAnalyzer
import com.autoframer.vision.FrameConverter
import com.autoframer.vision.MediaPipeFrameAnalyzer
import com.autoframer.vision.ThrottledFrameAnalyzer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Orchestrates camera → throttled analysis → scoring → AI best-picture
 * re-ranking → lock → zoomed capture → crop → grade → save. The frame
 * pipeline runs on the dedicated analyzer executor; UI state is a StateFlow.
 * All bitmap churn flows through the bounded BitmapPool.
 */
class AutoFramerViewModel : ViewModel() {

    data class UiState(
        val state: CameraState = CameraState.LIVE_PREVIEW,
        val candidate: CropRect? = null,
        val frameSize: Pair<Int, Int>? = null,
        val mirrored: Boolean = false,
        val look: LookPreset = LookPreset.CLEAN,
        val gradedPreview: Bitmap? = null,
        val message: String? = null,
        val processing: Boolean = false,
        val modelsAvailable: Boolean = true,
        // --- zoom ---
        val zoomRatio: Float = 1f,
        val zoomMin: Float = 1f,
        val zoomMax: Float = 1f,
        val manualZoom: Boolean = false,
        // --- AI best-picture ---
        val aestheticScore: Float? = null,
        val technicalScore: Float? = null,
        // --- capture quality ---
        val hdrActive: Boolean = false,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var camera: CameraController? = null
    private var converter: FrameConverter? = null
    private var throttled: ThrottledFrameAnalyzer? = null
    private var bestPicture: BestPictureAnalyzer? = null
    private val pool = BitmapPool()
    private val stabilizer = CandidateStabilizer()

    private var analysisEnabled = false
    private var analyzerExecutor: java.util.concurrent.Executor? = null
    private var zoomCollectorJob: Job? = null

    private var capturedSource: Bitmap? = null
    private var capturedGraded: Bitmap? = null
    private var captureFile: File? = null

    // Zoom actually applied for the in-flight capture (identity when manual
    // zoom is on — then the crop coordinates already live in the zoomed FOV).
    private var pendingZoom: Float = 1f
    private var pendingWinCenter: Pair<Float, Float> = 0.5f to 0.5f
    private var pendingCrop: CropRect? = null

    private var contextRef: Context? = null
    private var activityRef: androidx.activity.ComponentActivity? = null
    private var thermalListener: android.os.PowerManager.OnThermalStatusChangedListener? = null
    private var permissionGranted = false

    val isAgslPreview: Boolean get() = android.os.Build.VERSION.SDK_INT >= 33

    /** Diagnostic hook (instrumented tests): camera bound and lens probed? */
    val cameraReady: Boolean get() = camera?.lens != null

    /** Called by the UI as soon as the PreviewView exists in composition. */
    fun attach(activity: androidx.activity.ComponentActivity, previewView: PreviewView) {
        contextRef = activity.applicationContext
        activityRef = activity
        this.previewView = previewView
    }

    fun onPermissionResult(granted: Boolean) {
        permissionGranted = granted
        if (granted) onForeground()
    }

    fun onForeground() {
        if (!permissionGranted) return
        val activity = activityRef ?: return
        val ctx = activity.applicationContext
        if (camera == null) {
            contextRef = ctx
            val analyzer = MediaPipeFrameAnalyzer(ctx)
            val modelsOk = try {
                ctx.assets.open(MediaPipeFrameAnalyzer.FACE_MODEL).use { true }
            } catch (_: Throwable) {
                false
            }
            _ui.update { it.copy(modelsAvailable = modelsOk) }
            throttled = ThrottledFrameAnalyzer(analyzer)
            converter = FrameConverter(pool)
            bestPicture = BestPictureAnalyzer(ctx)
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                Thread(r, "af-analysis").apply { priority = Thread.NORM_PRIORITY - 1 }
            }
            analyzerExecutor = executor
            camera = CameraController(ctx).apply {
                frameListener = object : CameraController.FrameListener {
                    override fun onFrame(proxy: androidx.camera.core.ImageProxy, rotationDegrees: Int, mirrored: Boolean) {
                        executor.execute { handleFrame(proxy, rotationDegrees, mirrored) }
                    }
                }
                frameExecutor = executor
            }
        }
        registerThermal(ctx)
        viewModelScope.launch {
            runCatching {
                camera?.start(activity, previewView!!, frontFacing = false, hdrExtension = true)
            }.onSuccess {
                val lens = camera?.lens
                _ui.update { s ->
                    s.copy(
                        message = s.message,
                        zoomMin = lens?.zoomMin ?: 1f,
                        zoomMax = lens?.zoomMax ?: 1f,
                        hdrActive = camera?.hdrActive == true,
                    )
                }
                observeZoom()
            }.onFailure {
                Log.w(TAG, "camera start failed", it)
                _ui.update { s -> s.copy(message = "Camera unavailable: ${it.message}") }
            }
            analysisEnabled = true
        }
        applyPreviewGrading()
    }

    private fun observeZoom() {
        zoomCollectorJob?.cancel()
        val cam = camera ?: return
        zoomCollectorJob = viewModelScope.launch {
            cam.zoomRatio.collect { ratio ->
                _ui.update { it.copy(zoomRatio = ratio) }
            }
        }
    }

    /** Set by the UI right before onForeground (PreviewView is created in composition). */
    var previewView: androidx.camera.view.PreviewView? = null

    fun onBackground() {
        analysisEnabled = false
        zoomCollectorJob?.cancel()
        zoomCollectorJob = null
        stabilizer.reset()
        unregisterThermal()
        camera?.stop()
        pool.shutdown()
        recycleCapture()
        bestPicture?.close()
        _ui.update {
            it.copy(
                candidate = null, state = CameraState.LIVE_PREVIEW,
                manualZoom = false, aestheticScore = null, technicalScore = null,
                hdrActive = false,
            )
        }
        // Camera restarts on next onForeground (ON_START via the screen).
    }

    private fun handleFrame(proxy: androidx.camera.core.ImageProxy, rotationDegrees: Int, mirrored: Boolean) {
        val conv = converter ?: return
        val th = throttled ?: return
        // Close guarantee: exactly one close on every path.
        proxy.useFrame {
            if (!analysisEnabled || !CameraStateMachine.analysisActive(_ui.value.state)) return@useFrame
            val buffer = it.planes[0].buffer
            val frame: AnalysisFrame = conv.toUprightPooledBitmap(
                buffer, it.width, it.height, rotationDegrees, mirrored,
                it.imageInfo.timestamp / 1_000_000L,
            )
            try {
                val result = th.analyzeIfAllowed(frame) ?: return@useFrame
                val aspect = frame.bitmap.width.toFloat() / frame.bitmap.height
                val ranked = CropScorer.rankedCrops(result.subjects, aspect)
                val stable = ranked.firstOrNull()?.let { stabilizer.onCandidate(it.rect, it.score) }

                // AI best-picture re-ranking: only on stabilization events (rare),
                // never in manual zoom (crop coords already live in zoomed FOV).
                var finalRect = stable
                var aesthetic: Float? = null
                var technical: Float? = null
                val bp = bestPicture
                if (stable != null && bp != null && !_ui.value.manualZoom) {
                    runCatching { bp.rank(frame.bitmap, ranked.take(BEST_RANKED), stable) }
                        .onSuccess { pick ->
                            if (pick != null) {
                                finalRect = pick.rect
                                aesthetic = pick.aesthetic
                                technical = pick.technical
                            }
                        }
                }

                _ui.update { s ->
                    val event = if (stable != null) {
                        Event.CandidateFound(stable = true)
                    } else if (result.subjects.isEmpty()) {
                        Event.CandidateLost
                    } else {
                        null
                    }
                    val tr = event?.let { CameraStateMachine.transition(s.state, it) }
                    val nextState = if (tr?.accepted == true) tr.to else s.state
                    s.copy(
                        state = nextState,
                        candidate = finalRect ?: if (nextState == CameraState.LIVE_PREVIEW) null else s.candidate,
                        frameSize = frame.bitmap.width to frame.bitmap.height,
                        mirrored = mirrored,
                        aestheticScore = aesthetic,
                        technicalScore = technical,
                    )
                }
            } finally {
                conv.releaseFrame(frame)
            }
        }
    }

    // ---- zoom intents ----

    /** Pinch from the viewfinder: switches to manual zoom and multiplies. */
    fun onPinchZoom(scaleFactor: Float) {
        if (scaleFactor <= 0f || scaleFactor.isNaN()) return
        enterManualZoom()
        val s = _ui.value
        val target = (s.zoomRatio * scaleFactor).coerceIn(
            s.zoomMin.coerceAtMost(s.zoomMax),
            s.zoomMax,
        )
        camera?.setZoomRatio(target)
    }

    /** Jump to a specific ratio (AUTO chip off, quick 1x/2x/3x chips). */
    fun onZoomTo(ratio: Float) {
        enterManualZoom()
        camera?.setZoomRatio(ratio)
    }

    /** Back to AUTO: zoom resets to minimum, auto zoom-to-crop re-engages. */
    fun onZoomAuto() {
        _ui.update { it.copy(manualZoom = false) }
        val lens = camera?.lens
        if (lens != null) camera?.setZoomRatio(lens.zoomMin.coerceAtLeast(1f))
    }

    private fun enterManualZoom() {
        if (!_ui.value.manualZoom) {
            _ui.update { it.copy(manualZoom = true) }
        }
    }

    // ---- user intents ----

    fun onLockToggle() {
        val s = _ui.value
        when (s.state) {
            CameraState.CANDIDATE_READY -> {
                val t = CameraStateMachine.transition(s.state, Event.UserLocked)
                if (t.accepted) _ui.update { it.copy(state = t.to) }
            }
            CameraState.LOCKED_CROP -> {
                val t = CameraStateMachine.transition(s.state, Event.UserUnlocked)
                if (t.accepted) _ui.update { it.copy(state = t.to) }
            }
            CameraState.LIVE_PREVIEW -> {
                // Manual mode: frame the whole view then lock immediately.
                val t = CameraStateMachine.transition(s.state, Event.UserLocked)
                if (t.accepted) {
                    stabilizer.reset()
                    _ui.update { it.copy(state = t.to, candidate = CropRect.FULL) }
                }
            }
            else -> Unit
        }
    }

    fun onUserAdjusted(crop: CropRect) {
        val s = _ui.value
        val t = CameraStateMachine.transition(s.state, Event.UserAdjusted)
        if (t.accepted) _ui.update { it.copy(state = t.to, candidate = crop) }
    }

    fun onLookChange(preset: LookPreset) {
        _ui.update { it.copy(look = preset, message = null) }
        applyPreviewGrading()
        // Re-grade the captured source instantly if we are reviewing.
        val src = capturedSource ?: return
        viewModelScope.launch {
            runCatching { gradeCaptured(src, preset) }
        }
    }

    fun onShutter() {
        val s = _ui.value
        val t = CameraStateMachine.transition(s.state, Event.CaptureRequested)
        if (!t.accepted) {
            _ui.update { it.copy(message = if (s.state == CameraState.GRADING) "Save or retake first" else null) }
            return
        }
        _ui.update { it.copy(state = t.to, processing = true) }
        val crop = s.candidate ?: CropRect.FULL
        val cam = camera
        if (cam == null) {
            failCapture("camera not started")
            return
        }
        val ctx = contextRef ?: return failCapture("no context")
        val file = MediaStoreSaver.tempCaptureFile(ctx)
        captureFile = file

        // Zoom-to-fill BEFORE the capture, and wait for the HAL to actually
        // apply it — a capture fired early would photograph the old framing.
        // In manual zoom the crop coordinates already live in the zoomed FOV,
        // so the capture mapping is the identity.
        if (!s.manualZoom && s.zoomMax > 1f && crop != CropRect.FULL) {
            val lens = cam.lens
            if (lens != null) {
                // The zoom window is a square of span 1/z: to cover the crop in
                // BOTH dimensions it must be sized by the crop's LONGEST span.
                // Using the min span would clip the crop's long side (a real
                // bug the emulator's portrait capture caught in run 7).
                val span = maxOf(crop.width, crop.height)
                val target = ZoomMath.zoomForCrop(span, lens.zoomMin, lens.zoomMax)
                val winC = ZoomMath.windowCenter(crop.centerX, crop.centerY, target)
                cam.setZoomRatio(target)
                pendingZoom = LensSelector.clampRatio(target, lens)
                pendingWinCenter = winC
                pendingCrop = crop
                viewModelScope.launch {
                    cam.awaitZoomSettle(pendingZoom)
                    cam.capture(file) { saved ->
                        if (saved == null) {
                            failCapture("capture failed")
                        } else {
                            viewModelScope.launch { processCapture(saved, s.look) }
                        }
                    }
                }
                return
            }
        }
        pendingZoom = 1f
        pendingWinCenter = 0.5f to 0.5f
        pendingCrop = crop
        cam.capture(file) { saved ->
            if (saved == null) {
                failCapture("capture failed")
            } else {
                viewModelScope.launch { processCapture(saved, s.look) }
            }
        }
    }

    private suspend fun processCapture(file: File, look: LookPreset) = withContext(Dispatchers.Default) {
        try {
            var bmp = decodeUpright(file)
            // Deliver exactly the locked crop: project it through the zoom
            // window that was active during the capture. When the camera could
            // not zoom far enough (clamped zoom), this trims the overshoot.
            val crop = pendingCrop
            if (crop != null && crop != CropRect.FULL) {
                val mapped = ZoomCropMapper.cropInWindow(
                    crop, pendingZoom,
                    pendingWinCenter.first, pendingWinCenter.second,
                    mirrored = _ui.value.mirrored,
                )?.let { ZoomCropMapper.toPixels(it, bmp.width, bmp.height) }
                if (mapped != null && (mapped.width < bmp.width || mapped.height < bmp.height)) {
                    val cropped = Bitmap.createBitmap(bmp, mapped.left, mapped.top, mapped.width, mapped.height)
                    if (cropped !== bmp) bmp.recycle()
                    bmp = cropped
                }
            }
            pendingCrop = null
            capturedSource = bmp
            val t = CameraStateMachine.transition(_ui.value.state, Event.Captured)
            if (!t.accepted) return@withContext failCapture("state rejected capture")
            // Validate the CAPTURING→GRADING transition, but publish GRADING
            // only together with the graded bitmap (gradeCaptured does both
            // atomically). Publishing earlier would let the UI enter GRADING
            // while gradedPreview is still null — a real bug the emulator
            // tests caught.
            gradeCaptured(bmp, look)
        } catch (t: Throwable) {
            Log.w(TAG, "capture processing failed", t)
            failCapture("processing failed: ${t.message}")
        } finally {
            file.delete()
        }
    }

    private suspend fun gradeCaptured(source: Bitmap, look: LookPreset) {
        val lut: Lut3D = PresetLutFactory.buildLut(look.params)
        val graded = FullResolutionExporter.grade(
            source, lut, look.params.grainStrength, look.params.sharpening,
        )
        capturedGraded?.recycle()
        capturedGraded = graded
        _ui.update {
            it.copy(state = CameraState.GRADING, gradedPreview = graded, processing = false)
        }
    }

    fun onSave(context: Context) {
        val graded = capturedGraded ?: return
        viewModelScope.launch {
            _ui.update { it.copy(processing = true) }
            runCatching { MediaStoreSaver.save(context, graded, _ui.value.look.id) }
                .onSuccess { uri ->
                    val t = CameraStateMachine.transition(_ui.value.state, Event.Saved)
                    _ui.update {
                        it.copy(
                            state = if (t.accepted) t.to else it.state,
                            message = "Saved to Pictures/AutoFramer",
                            processing = false,
                        )
                    }
                    autoReset()
                }
                .onFailure {
                    Log.w(TAG, "save failed", it)
                    CameraStateMachine.transition(_ui.value.state, Event.SaveFailed)
                    _ui.update { s -> s.copy(message = "Save failed: ${it.message}", processing = false) }
                }
        }
    }

    fun onRetake() {
        recycleCapture()
        val t = CameraStateMachine.transition(_ui.value.state, Event.Reset)
        _ui.update { it.copy(state = if (t.accepted) t.to else it.state, gradedPreview = null, candidate = null) }
        stabilizer.reset()
        if (!_ui.value.manualZoom) camera?.setZoomRatio(1f)
        analysisEnabled = CameraStateMachine.analysisActive(_ui.value.state)
    }

    private fun autoReset() {
        viewModelScope.launch {
            kotlinx.coroutines.delay(1600)
            if (_ui.value.state == CameraState.SAVED) onRetake()
        }
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    // ---- helpers ----

    /** Public hook: re-install the preview RenderEffect after a look change. */
    fun refreshPreviewGrading() = applyPreviewGrading()

    private fun applyPreviewGrading() {
        val view = previewView ?: return
        val effect = PreviewGrader.effectFor(_ui.value.look)
        PreviewGrader.applyToView(view, effect)
    }

    private fun decodeUpright(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSample(bounds.outWidth, bounds.outHeight)
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: throw IllegalStateException("decode failed")
        val exif = ExifInterface(file.absolutePath)
        val rotation = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (rotation == 0f) return raw
        val m = Matrix().apply { postRotate(rotation) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
            if (it !== raw) raw.recycle()
        }
    }

    /**
     * Downsample only beyond the memory-safety cap: everything up to
     * [MAX_CAPTURE_PIXELS] decodes 1:1 so captures never lose real detail.
     */
    private fun computeInSample(w: Int, h: Int): Int {
        var sample = 1
        while (w.toLong() * h.toLong() / (sample.toLong() * sample) > MAX_CAPTURE_PIXELS && sample < 8) {
            sample *= 2
        }
        return sample
    }

    private fun failCapture(reason: String) {
        val t = CameraStateMachine.transition(_ui.value.state, Event.CaptureFailed)
        _ui.update { it.copy(state = if (t.accepted) t.to else it.state, processing = false, message = reason) }
        captureFile?.delete()
        pendingCrop = null
        // A failed auto-zoomed capture must not leave the viewfinder zoomed in.
        if (pendingZoom > 1.05f && !_ui.value.manualZoom) camera?.setZoomRatio(1f)
        pendingZoom = 1f
    }

    private fun recycleCapture() {
        capturedGraded?.recycle()
        capturedGraded = null
        _ui.update { it.copy(gradedPreview = null) }
        // Keep capturedSource until replaced; recycle on retake too.
        capturedSource?.recycle()
        capturedSource = null
    }

    private fun registerThermal(ctx: Context) {
        if (android.os.Build.VERSION.SDK_INT < 29 || thermalListener != null) return
        val pm = ctx.getSystemService(android.os.PowerManager::class.java) ?: return
        val listener = android.os.PowerManager.OnThermalStatusChangedListener { status ->
            val level = when {
                status >= android.os.PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalLevel.EMERGENCY
                status >= android.os.PowerManager.THERMAL_STATUS_CRITICAL -> ThermalLevel.CRITICAL
                status >= android.os.PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
                status >= android.os.PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
                status >= android.os.PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
                else -> ThermalLevel.NONE
            }
            val adaptation = ThermalPolicy.adapt(level)
            throttled?.policy?.setDynamicFactor(adaptation.throttleFactor)
            analysisEnabled = !adaptation.pauseAnalysis && CameraStateMachine.analysisActive(_ui.value.state)
            if (!adaptation.allowPreviewGrading) {
                // Thermal guardrail: drop the GPU effect entirely.
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    previewView?.setRenderEffect(null)
                }
            } else {
                applyPreviewGrading()
            }
            if (adaptation.pauseAnalysis) {
                _ui.update { it.copy(message = "Device very hot — live scanning paused") }
            }
        }
        thermalListener = listener
        pm.addThermalStatusListener(listener)
    }

    private fun unregisterThermal() {
        val listener = thermalListener ?: return
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            contextRef?.getSystemService(android.os.PowerManager::class.java)
                ?.removeThermalStatusListener(listener)
        }
        thermalListener = null
    }

    override fun onCleared() {
        analysisEnabled = false
        zoomCollectorJob?.cancel()
        unregisterThermal()
        camera?.stop()
        throttled?.release()
        bestPicture?.close()
        pool.shutdown()
        recycleCapture()
        super.onCleared()
    }

    companion object {
        private const val TAG = "AFViewModel"

        /** Candidates sent through AI re-ranking per stabilization event. */
        const val BEST_RANKED = 3

        /** Memory-safety cap on the decoded capture (pixels, ~24MP). */
        const val MAX_CAPTURE_PIXELS = 24_000_000L
    }
}
