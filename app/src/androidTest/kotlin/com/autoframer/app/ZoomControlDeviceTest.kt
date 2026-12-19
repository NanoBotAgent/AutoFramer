package com.autoframer.app

import android.os.ParcelFileDescriptor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.core.fsm.CameraState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * REAL zoom control against the emulated camera: the full app launches, the
 * camera binds, and the zoom intents (chip jump, pinch, AUTO reset) must
 * actually move the camera's ZoomState — or clamp to the device's probed
 * range. This is the "make sure I can zoom" guarantee.
 */
@RunWith(AndroidJUnit4::class)
class ZoomControlDeviceTest {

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

    /** Launch the real app and wait until the camera is bound and probed. */
    private fun launchAndWaitForCamera(): Pair<ActivityScenario<MainActivity>, AutoFramerViewModel> {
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
        assertTrue(viewModel.cameraReady, "camera must bind and probe its lens within 20s")
        return scenario to viewModel
    }

    private fun pollRatio(
        vm: AutoFramerViewModel,
        target: Float,
        eps: Float = 0.15f,
        timeoutMs: Long = 5_000,
    ): Float? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: Float? = null
        while (System.currentTimeMillis() < deadline) {
            last = vm.ui.value.zoomRatio
            if (kotlin.math.abs(last - target) <= eps) return last
            Thread.sleep(150)
        }
        return last
    }

    @Test
    fun zoomChipPinchAndAutoDriveTheRealCamera() {
        val (scenario, viewModel) = launchAndWaitForCamera()
        try {
            val zmin = viewModel.ui.value.zoomMin
            val zmax = viewModel.ui.value.zoomMax
            assertTrue(zmax >= zmin && zmin > 0f, "probed zoom range must be sane: [$zmin, $zmax]")

            // 1) AUTO is the default mode.
            assertFalse(viewModel.ui.value.manualZoom)

            // 2) Chip jump to min(2x, max) — the camera ZoomState must follow.
            val target = minOf(2f, zmax)
            val expected = maxOf(target, zmin)
            viewModel.onZoomTo(target)
            val afterChip = pollRatio(viewModel, expected)
            assertNotNull(afterChip, "zoom state must report after the chip jump")
            assertEquals(expected, afterChip!!, 0.2f)
            assertTrue(viewModel.ui.value.manualZoom, "chip jump switches to manual mode")

            // 3) Pinch-in must not zoom out (clamped at the same ratio here).
            val beforePinch = viewModel.ui.value.zoomRatio
            viewModel.onPinchZoom(2f)
            Thread.sleep(700)
            val afterPinch = viewModel.ui.value.zoomRatio
            assertTrue(
                afterPinch >= beforePinch - 0.2f,
                "pinch-in must not reduce the ratio: $beforePinch -> $afterPinch",
            )

            // 4) AUTO resets: back to the minimum and out of manual mode.
            viewModel.onZoomAuto()
            val afterAuto = pollRatio(viewModel, zmin.coerceAtLeast(1f))
            assertFalse(viewModel.ui.value.manualZoom)
            assertEquals(zmin.coerceAtLeast(1f), afterAuto!!, 0.2f)
        } finally {
            scenario.close()
        }
    }

    @Test
    fun manualZoomSurvivesAnUnlockAndRetakeCycle() {
        val (scenario, viewModel) = launchAndWaitForCamera()
        try {
            val zmax = viewModel.ui.value.zoomMax
            val target = minOf(2f, zmax)
            viewModel.onZoomTo(target)
            pollRatio(viewModel, maxOf(target, viewModel.ui.value.zoomMin))

            viewModel.onLockToggle() // manual lock (whole view)
            assertEquals(CameraState.LOCKED_CROP, viewModel.ui.value.state)
            viewModel.onRetake()
            assertEquals(CameraState.LIVE_PREVIEW, viewModel.ui.value.state)
            assertTrue(viewModel.ui.value.manualZoom, "retake must not clear the user's manual zoom")
        } finally {
            scenario.close()
        }
    }
}
