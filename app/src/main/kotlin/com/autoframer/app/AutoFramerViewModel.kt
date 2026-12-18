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
import com.autoframer.vision.FrameConverter
import com.autoframer.vision.MediaPipeFrameAnalyzer
import com.autoframer.vision.ThrottledFrameAnalyzer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Orchestrates camera → throttled analysis → scoring → lock → capture → grade
 * → save. The frame pipeline runs on the dedicated analyzer executor; UI state
 * is a StateFlow. All bitmap churn flows through the bounded BitmapPool.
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
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var camera: CameraController? = null
    private var converter: FrameConverter? = null
    private var throttled: ThrottledFrameAnalyzer? = null
    private val pool = BitmapPool()
    private val stabilizer = CandidateStabilizer()

    private var analysisEnabled = false
    private var analyzerExecutor: java.util.concurrent.Executor? = null

    private var capturedSource: Bitmap? = null
    private var capturedGraded: Bitmap? = null
    private var captureFile: File? = null

    private var contextRef: Context? = null
    private var activityRef: androidx.activity.ComponentActivity? = null
    private var thermalListener: android.os.PowerManager.OnThermalStatusChangedListener? = null
    private var permissionGranted = false

    val isAgslPreview: Boolean get() = android.os.Build.VERSION.SDK_INT >= 33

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
                camera?.start(activity, previewView!!, frontFacing = false)
            }.onFailure {
                Log.w(TAG, "camera start failed", it)
                _ui.update { s -> s.copy(message = "Camera unavailable: ${it.message}") }
            }
            analysisEnabled = true
        }
        applyPreviewGrading()
    }

    /** Set by the UI right before onForeground (PreviewView is created in composition). */
    var previewView: androidx.camera.view.PreviewView? = null

    fun onBackground() {
        analysisEnabled = false
        stabilizer.reset()
        unregisterThermal()
        camera?.stop()
        pool.shutdown()
        recycleCapture()
        _ui.update { it.copy(candidate = null, state = CameraState.LIVE_PREVIEW) }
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
                val scored = CropScorer.bestCrop(result.subjects, aspect)
                val stable = scored?.let { stabilizer.onCandidate(it.rect, it.score) }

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
                        candidate = stable ?: if (nextState == CameraState.LIVE_PREVIEW) null else s.candidate,
                        frameSize = frame.bitmap.width to frame.bitmap.height,
                        mirrored = mirrored,
                    )
                }
            } finally {
                conv.releaseFrame(frame)
            }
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
        // Zoom so the locked crop fills the frame (probed range, no hardcoding).
        cam.setZoomWindow(crop.centerX, crop.centerY, crop.minSpan)
        val ctx = contextRef ?: return failCapture("no context")
        val file = MediaStoreSaver.tempCaptureFile(ctx)
        captureFile = file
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
            val bmp = decodeUpright(file)
            capturedSource = bmp
            val t = CameraStateMachine.transition(_ui.value.state, Event.Captured)
            if (!t.accepted) return@withContext failCapture("state rejected capture")
            _ui.update { it.copy(state = t.to) }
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
        camera?.setZoomRatio(1f)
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

    private fun computeInSample(w: Int, h: Int): Int {
        var sample = 1
        var longest = maxOf(w, h)
        while (longest / 2 >= 2600 && sample < 8) { // cap ~13MP for memory safety
            sample *= 2
            longest /= 2
        }
        return sample
    }

    private fun failCapture(reason: String) {
        val t = CameraStateMachine.transition(_ui.value.state, Event.CaptureFailed)
        _ui.update { it.copy(state = if (t.accepted) t.to else it.state, processing = false, message = reason) }
        captureFile?.delete()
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
        unregisterThermal()
        camera?.stop()
        throttled?.release()
        pool.shutdown()
        recycleCapture()
        super.onCleared()
    }

    companion object {
        private const val TAG = "AFViewModel"
    }
}
