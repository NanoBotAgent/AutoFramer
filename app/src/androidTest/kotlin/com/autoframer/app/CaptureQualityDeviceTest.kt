package com.autoframer.app

import android.os.ParcelFileDescriptor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.core.fsm.CameraState
import com.autoframer.core.geometry.CropRect
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The max-quality capture pipeline against the REAL emulated camera:
 * highest-available resolution request, vendor-HDR graceful fallback, and a
 * full shutter → capture → crop → grade round trip that ends in GRADING with
 * a real bitmap. This is the "quality like the stock camera" spine.
 */
@RunWith(AndroidJUnit4::class)
class CaptureQualityDeviceTest {

    private fun grantCameraIfMissing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (context.checkSelfPermission(android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val pfd = instrumentation.uiAutomation.executeShellCommand(
            "pm grant ${context.packageName} android.permission.CAMERA"
        )
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline &&
            context.checkSelfPermission(android.Manifest.permission.CAMERA) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Thread.sleep(100)
        }
    }

    private fun launchAndBind(): Pair<ActivityScenario<MainActivity>, AutoFramerViewModel> {
        grantCameraIfMissing()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.moveToState(Lifecycle.State.RESUMED)
        var vm: AutoFramerViewModel? = null
        scenario.onActivity { activity ->
            vm = ViewModelProvider(activity)[AutoFramerViewModel::class.java]
        }
        val viewModel = vm ?: throw AssertionError("ViewModel must exist on the activity")
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline && !viewModel.cameraReady) {
            Thread.sleep(250)
        }
        assertTrue(viewModel.cameraReady, "camera must bind within 20s")
        return scenario to viewModel
    }

    @Test
    fun cameraBindsWithHighestQualityConfigAndHdrFallsBackCleanly() {
        val (scenario, viewModel) = launchAndBind()
        try {
            // The AOSP emulator has no vendor extension implementation: the HDR
            // request must fall back to the plain binding, not break the camera.
            assertFalse(
                viewModel.ui.value.hdrActive,
                "AOSP emulator must report the graceful HDR fallback, not a forced extension",
            )
            // The zoom lens was really probed (never hardcoded).
            val zmin = viewModel.ui.value.zoomMin
            val zmax = viewModel.ui.value.zoomMax
            assertTrue(zmin > 0f && zmax >= zmin, "probed zoom range must be sane: [$zmin, $zmax]")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun fullShutterToGradingRoundTripProducesARealBitmap() {
        val (scenario, viewModel) = launchAndBind()
        try {
            viewModel.onLockToggle() // LIVE_PREVIEW → LOCKED_CROP with the full view
            assertEquals(CameraState.LOCKED_CROP, viewModel.ui.value.state)

            viewModel.onShutter() // CAPTURING → capture → crop → grade
            val deadline = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < deadline &&
                viewModel.ui.value.state != CameraState.GRADING &&
                viewModel.ui.value.state != CameraState.LOCKED_CROP
            ) {
                Thread.sleep(300)
            }
            assertEquals(
                CameraState.GRADING, viewModel.ui.value.state,
                "capture must reach GRADING (message: ${viewModel.ui.value.message})",
            )
            val graded = viewModel.ui.value.gradedPreview
            assertNotNull(graded, "graded preview bitmap must exist")
            assertTrue(graded.width >= 320 && graded.height >= 240,
                "capture resolution must be real camera output: ${graded.width}x${graded.height}")
            assertFalse(viewModel.ui.value.processing, "processing flag must clear")
            val aes = viewModel.ui.value.aestheticScore
            assertTrue(aes == null || aes in 0f..1f,
                "AI score, when reported, must be normalized: $aes")

            // Save round trip is covered by MediaStoreSaverDeviceTest; retake here.
            viewModel.onRetake()
            assertEquals(CameraState.LIVE_PREVIEW, viewModel.ui.value.state)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun zoomedCaptureReachesGradingWithTheCropApplied() {
        val (scenario, viewModel) = launchAndBind()
        try {
            val zmax = viewModel.ui.value.zoomMax

            // The crop mapper's aspect reference comes from the analysis frame:
            // wait until the live pipeline has delivered one before locking
            // (analysis pauses in LOCKED_CROP, so it must happen now).
            val frameDeadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < frameDeadline &&
                viewModel.ui.value.frameSize == null
            ) {
                Thread.sleep(200)
            }
            assertNotNull(viewModel.ui.value.frameSize, "at least one analysis frame must have flowed")

            // Lock a CENTER crop so the auto zoom-to-fill path runs, then shoot.
            viewModel.onLockToggle()
            viewModel.onUserAdjusted(CropRect(0.3f, 0.3f, 0.7f, 0.7f))
            assertEquals(CameraState.LOCKED_CROP, viewModel.ui.value.state)
            viewModel.onShutter()

            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline &&
                viewModel.ui.value.state != CameraState.GRADING &&
                viewModel.ui.value.state != CameraState.LOCKED_CROP
            ) {
                Thread.sleep(300)
            }
            assertEquals(
                CameraState.GRADING, viewModel.ui.value.state,
                "zoomed capture must reach GRADING (message: ${viewModel.ui.value.message})",
            )
            val graded = viewModel.ui.value.gradedPreview
            assertNotNull(graded)
            // The test crop is square in NORMALIZED coordinates, so the
            // delivered photo's PIXEL aspect = 1.0 × (capture bitmap aspect).
            // The capture shares the analysis frame's aspect (same sensor
            // stream) — on the emulator that is the upright portrait aspect
            // (run 7 taught us: the ATD camera is landscape-native, rotated
            // upright, so frameSize is e.g. 480x640 → 0.75).
            val frame = viewModel.ui.value.frameSize
            assertNotNull(frame, "analysis frame size must be known after capture")
            val expectedAspect = frame.first.toFloat() / frame.second.toFloat()
            val aspect = graded.width.toFloat() / graded.height.toFloat()
            assertEquals(expectedAspect, aspect, 0.15f,
                "square normalized crop must inherit the capture aspect: got $aspect, frame $expectedAspect")
            if (zmax > 1.2f) {
                // With real zoom available the auto path stays in AUTO mode.
                assertFalse(viewModel.ui.value.manualZoom)
            }
            viewModel.onRetake()
        } finally {
            scenario.close()
        }
    }
}
