package com.autoframer.camera

import android.content.Context
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.autoframer.core.camera.LensInfo
import com.autoframer.core.camera.LensSelector
import com.autoframer.core.camera.ZoomSettle
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * CameraX binding with real, probed zoom capabilities and a max-quality
 * capture configuration:
 *
 *  - CAPTURE_MODE_MAXIMIZE_QUALITY + explicit JPEG quality 97
 *  - highest-available ResolutionSelector (bound 10000x10000,
 *    CLOSEST_HIGHER_THEN_LOWER — resolves to the largest supported JPEG size)
 *  - camera2 interop high-quality EDGE / noise-reduction / aberration modes
 *    when no vendor extension is active
 *  - optional vendor HDR extension ([ExtensionMode.HDR]) with graceful
 *    fallback to the plain binding when the device does not support it
 *
 * Zoom ranges come from Camera2 `CONTROL_ZOOM_RATIO_RANGE` (API 30+) with a
 * focal-length-range fallback on older devices — never from hardcoded numbers.
 * The analysis use case is RGBA_8888 + KEEP_ONLY_LATEST; every delivered frame
 * passes through [ImageProxy.useFrame] which closes it exactly once.
 */
@androidx.annotation.OptIn(
    ExperimentalCamera2Interop::class,
)
class CameraController(private val context: Context) {

    interface FrameListener {
        fun onFrame(proxy: ImageProxy, rotationDegrees: Int, mirrored: Boolean)
    }

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var analysis: ImageAnalysis? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var zoomJob: Job? = null
    private val zoomInternal = MutableStateFlow(1f)

    /** Live zoom ratio as reported by the camera's own ZoomState. */
    val zoomRatio: StateFlow<Float> = zoomInternal.asStateFlow()

    var lens: LensInfo? = null
        private set

    /** True when the vendor HDR extension is actually active on the bound camera. */
    var hdrActive: Boolean = false
        private set

    var frameListener: FrameListener? = null
    var frameExecutor: Executor? = null

    suspend fun start(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        frontFacing: Boolean = false,
        hdrExtension: Boolean = true,
    ) {
        val p = awaitProvider()
        provider = p
        p.unbindAll()

        val baseSelector = CameraSelector.Builder()
            .requireLensFacing(if (frontFacing) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
            .build()

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }

        val analysis = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { a ->
                val listener = frameListener
                val executor = frameExecutor
                if (listener != null && executor != null) {
                    a.setAnalyzer(executor) { proxy ->
                        val mirrored = frontFacing
                        listener.onFrame(proxy, proxy.imageInfo.rotationDegrees, mirrored)
                    }
                }
            }

        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setJpegQuality(CaptureQuality.JPEG_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(CaptureQuality.RESOLUTION_BOUND_W, CaptureQuality.RESOLUTION_BOUND_H),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
            .build()

        // Vendor HDR (the stock-camera look): opt-in by the device, never
        // mandatory — if unsupported or the bind fails, fall back cleanly.
        var selector = baseSelector
        hdrActive = false
        if (hdrExtension) {
            runCatching {
                val em = awaitExtensions(p)
                if (em.isExtensionAvailable(baseSelector, ExtensionMode.HDR)) {
                    selector = em.getExtensionEnabledCameraSelector(baseSelector, ExtensionMode.HDR)
                }
            }.onFailure { Log.w(TAG, "HDR extension probe failed; using plain capture", it) }
        }

        val bound: Camera = try {
            p.bindToLifecycle(lifecycleOwner, selector, preview, analysis, capture)
        } catch (t: Throwable) {
            if (selector !== baseSelector) {
                Log.w(TAG, "extended bind failed; retrying without extensions", t)
                selector = baseSelector
                p.unbindAll()
                p.bindToLifecycle(lifecycleOwner, baseSelector, preview, analysis, capture)
            } else {
                throw t
            }
        }

        camera = bound
        hdrActive = selector !== baseSelector
        this.analysis = analysis
        imageCapture = capture
        if (CaptureQuality.shouldApplyHighQualityInterop(hdrActive)) {
            applyHighQualityInterop(bound)
        }
        lens = probeZoom(p)
        startZoomObservation(bound)
    }

    /**
     * High-quality camera2 interop requests — the biggest single lever that
     * separates third-party apps from the stock camera on many devices.
     * Device-specific rejection is logged and ignored (the HAL simply keeps
     * its defaults).
     */
    private fun applyHighQualityInterop(camera: Camera) {
        runCatching {
            val opts = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(
                    android.hardware.camera2.CaptureRequest.EDGE_MODE,
                    android.hardware.camera2.CaptureRequest.EDGE_MODE_HIGH_QUALITY,
                )
                .setCaptureRequestOption(
                    android.hardware.camera2.CaptureRequest.NOISE_REDUCTION_MODE,
                    android.hardware.camera2.CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY,
                )
                .setCaptureRequestOption(
                    android.hardware.camera2.CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                    android.hardware.camera2.CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY,
                )
                .build()
            Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(opts)
        }.onFailure { Log.w(TAG, "high-quality interop requests rejected by device", it) }
    }

    private suspend fun awaitExtensions(p: ProcessCameraProvider): ExtensionsManager =
        suspendCancellableCoroutine { cont ->
            val future = ExtensionsManager.getInstanceAsync(context, p)
            future.addListener(
                {
                    try {
                        cont.resume(future.get())
                    } catch (t: Throwable) {
                        cont.resumeWithException(t)
                    }
                },
                mainExecutor(),
            )
        }

    private fun startZoomObservation(camera: Camera) {
        zoomJob?.cancel()
        zoomJob = scope.launch {
            val live = camera.cameraInfo.zoomState
            val observer = androidx.lifecycle.Observer<androidx.camera.core.ZoomState> { state ->
                zoomInternal.value = state.zoomRatio
            }
            live.observeForever(observer)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                live.removeObserver(observer)
            }
        }
    }

    private suspend fun awaitProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                {
                    try {
                        cont.resume(future.get())
                    } catch (t: Throwable) {
                        cont.resumeWithException(t)
                    }
                },
                mainExecutor(),
            )
        }

    /** Probed lens: logical preferred; falls back to focal-length ratio pre-API-30. */
    private fun probeZoom(p: ProcessCameraProvider): LensInfo? {
        val lenses = ArrayList<LensInfo>()
        for (info in p.availableCameraInfos) {
            try {
                val cam2 = Camera2CameraInfo.from(info)
                val id = cam2.cameraId
                // CONTROL_ZOOM_RATIO_RANGE exists on API 30+; older devices fall
                // back to the focal-length ratio below.
                val range: Range<Float>? = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    cam2.getCameraCharacteristic(
                        android.hardware.camera2.CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE,
                    )
                } else {
                    null
                }
                if (range != null) {
                    lenses.add(LensInfo(id, range.lower, range.upper, isLogical(info)))
                } else {
                    @Suppress("DEPRECATION")
                    val focal = cam2.getCameraCharacteristic(
                        android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS,
                    )
                    if (focal != null && focal.isNotEmpty()) {
                        val mn = focal.min()
                        val mx = focal.max()
                        if (mx > 0f && mx / mn >= 1.5f) {
                            lenses.add(LensInfo(id, 1f, mx / mn, isLogical = false))
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "zoom probe failed for one camera", t)
            }
        }
        return LensSelector.select(lenses)
    }

    private fun isLogical(info: CameraInfo): Boolean =
        try {
            Camera2CameraInfo.from(info)
                .getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(android.hardware.camera2.CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true
        } catch (t: Throwable) {
            false
        }

    /** Probed zoom range (min, max) or null when the camera is not bound yet. */
    fun zoomRange(): Pair<Float, Float>? = lens?.let { it.zoomMin to it.zoomMax }

    fun zoomRatioValue(): Float = zoomInternal.value

    fun setZoomRatio(ratio: Float): Boolean {
        val l = lens ?: return false
        val clamped = LensSelector.clampRatio(ratio, l)
        return camera?.cameraControl?.setZoomRatio(clamped) != null
    }

    /**
     * Wait until the camera actually reports [target] (zoom is asynchronous);
     * false on timeout or when the camera is gone. Never throws.
     */
    suspend fun awaitZoomSettle(target: Float, timeoutMs: Long = ZoomSettle.DEFAULT_TIMEOUT_MS): Boolean =
        runCatching {
            ZoomSettle.await(
                provider = { camera?.cameraInfo?.zoomState?.value?.zoomRatio },
                target = target,
                timeoutMs = timeoutMs,
            )
        }.getOrDefault(false)

    /** Resolved capture resolution, for tests and diagnostics. */
    fun captureResolution(): Size? = imageCapture?.resolutionInfo?.resolution

    fun tapToFocus(x: Float, y: Float, viewW: Float, viewH: Float): Boolean {
        val c: CameraControl = camera?.cameraControl ?: return false
        if (viewW <= 0f || viewH <= 0f) return false
        val factory = SurfaceOrientedMeteringPointFactory(viewW, viewH)
        val point = factory.createPoint(x.coerceIn(0f, viewW), y.coerceIn(0f, viewH))
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        ).disableAutoCancel().build()
        c.startFocusAndMetering(action)
        return true
    }

    /** Full-resolution capture to a cache file; returns the file via callback. */
    fun capture(outputFile: File, onResult: (File?) -> Unit) {
        val capture = imageCapture ?: run {
            onResult(null)
            return
        }
        val options = ImageCapture.OutputFileOptions.Builder(outputFile).build()
        capture.takePicture(
            options,
            mainExecutor(),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    onResult(outputFile)
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.w(TAG, "capture failed", exception)
                    onResult(null)
                }
            },
        )
    }

    fun stop() {
        zoomJob?.cancel()
        zoomJob = null
        try {
            analysis?.clearAnalyzer()
        } catch (_: Throwable) {
        }
        try {
            provider?.unbindAll()
        } catch (_: Throwable) {
        }
        camera = null
        imageCapture = null
        analysis = null
        provider = null
        hdrActive = false
        lens = null
        zoomInternal.value = 1f
    }

    private fun mainExecutor(): Executor = androidx.core.content.ContextCompat.getMainExecutor(context)

    companion object {
        private const val TAG = "AFCamera"
    }
}
