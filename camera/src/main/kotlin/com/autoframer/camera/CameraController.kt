package com.autoframer.camera

import android.content.Context
import android.util.Log
import android.util.Range
import androidx.camera.camera2.interop.Camera2CameraInfo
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
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.autoframer.core.camera.LensInfo
import com.autoframer.core.camera.LensSelector
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * CameraX binding with real, probed zoom capabilities.
 *
 * Zoom ranges come from Camera2 `CONTROL_ZOOM_RATIO_RANGE` (API 30+) with a
 * focal-length-range fallback on older devices — never from hardcoded numbers.
 * The analysis use case is RGBA_8888 + KEEP_ONLY_LATEST; every delivered frame
 * passes through [ImageProxy.useFrame] which closes it exactly once.
 */
@androidx.annotation.OptIn(
    androidx.camera.camera2.interop.ExperimentalCamera2Interop::class,
)
class CameraController(private val context: Context) {

    interface FrameListener {
        fun onFrame(proxy: ImageProxy, rotationDegrees: Int, mirrored: Boolean)
    }

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var analysis: ImageAnalysis? = null

    var lens: LensInfo? = null
        private set

    var frameListener: FrameListener? = null
    var frameExecutor: Executor? = null

    suspend fun start(lifecycleOwner: LifecycleOwner, previewView: PreviewView, frontFacing: Boolean = false) {
        val p = awaitProvider()
        provider = p
        p.unbindAll()

        val selector = CameraSelector.Builder()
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
            .build()

        camera = p.bindToLifecycle(lifecycleOwner, selector, preview, analysis, capture)
        this.analysis = analysis
        imageCapture = capture
        lens = probeZoom(p)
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
                    lenses.add(LensInfo(id, range.lower, range.upper, isLogical = isLogical(info)))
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

    fun zoomRatio(): Float =
        camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f

    fun setZoomRatio(ratio: Float): Boolean {
        val l = lens ?: return false
        val clamped = com.autoframer.core.camera.LensSelector.clampRatio(ratio, l)
        return camera?.cameraControl?.setZoomRatio(clamped) != null
    }

    /** Live zoom window follow (pure math in core, applied to CameraX here). */
    fun setZoomWindow(centerX: Float, centerY: Float, zoomRatio: Float): Boolean {
        val l = lens ?: return false
        val z = com.autoframer.core.camera.ZoomMath.zoomForCrop(zoomRatio, l.zoomMin, l.zoomMax)
        val (cx, cy) = com.autoframer.core.camera.ZoomMath.windowCenter(centerX, centerY, z)
        val ok = setZoomRatio(z)
        // CameraX centers zoom windows; the clamp math documents/limits drift and
        // the overlay compensates via FillCenterMapper. A per-vendor window offset
        // API is not available through the stable CameraX surface.
        return ok && cx in 0f..1f && cy in 0f..1f
    }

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
    }

    private fun mainExecutor(): Executor = androidx.core.content.ContextCompat.getMainExecutor(context)

    companion object {
        private const val TAG = "AFCamera"
    }
}
