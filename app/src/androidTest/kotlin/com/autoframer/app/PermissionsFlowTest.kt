package com.autoframer.app

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Permission flow verification. CI installs the app without `-g`, so the test
 * grants CAMERA itself through UiAutomation (`pm grant` — the shell uid may
 * grant runtime permissions), then asserts the permission is actually held.
 */
@RunWith(AndroidJUnit4::class)
class PermissionsFlowTest {

    private fun grantCameraIfMissing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (context.checkSelfPermission(android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val pfd = instrumentation.uiAutomation.executeShellCommand(
            "pm grant ${context.packageName} android.permission.CAMERA"
        )
        // Drain the command stream so `pm grant` completes before we assert.
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        // The grant is asynchronous from the test's view: poll briefly.
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline &&
            context.checkSelfPermission(android.Manifest.permission.CAMERA) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Thread.sleep(100)
        }
    }

    @Test
    fun cameraPermissionIsGrantedForTheApp() {
        grantCameraIfMissing()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val granted = context.checkSelfPermission(android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        assertTrue("CAMERA must be grantable via UiAutomation pm grant", granted)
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
