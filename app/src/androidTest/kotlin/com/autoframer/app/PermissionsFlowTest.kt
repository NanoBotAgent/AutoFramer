package com.autoframer.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Permission flow verification. The runner grants CAMERA via
 * `adb install -g`/GrantPermissionRule-compatible tooling; here we assert the
 * app has the permission and that the ViewModel enters camera-active state.
 */
@RunWith(AndroidJUnit4::class)
class PermissionsFlowTest {

    @Test
    fun cameraPermissionIsGrantedForTheApp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val granted = context.checkSelfPermission(android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        assertTrue("CAMERA must be granted (run: adb install -g or grant via UI)", granted)
    }

    @Test
    fun foregroundStartDoesNotCrashWithoutCameraHardware() {
        val vm = AutoFramerViewModel()
        // Background immediately — must be a no-op that releases cleanly.
        vm.onBackground()
        vm.onPermissionResult(false)
        assertTrue(vm.ui.value.state == com.autoframer.core.fsm.CameraState.LIVE_PREVIEW)
    }
}
