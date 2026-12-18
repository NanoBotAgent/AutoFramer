package com.autoframer.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.look.LookPreset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ViewModel FSM integration without camera hardware: every user intent that is
 * reachable before the camera binds (manual lock, adjust, unlock, retake,
 * failed shutter, look switching) must behave exactly as the state machine
 * prescribes, and must never crash when no camera exists.
 */
@RunWith(AndroidJUnit4::class)
class ViewModelStateTest {

    @Test
    fun startsInLivePreviewWithNoCandidate() {
        val vm = AutoFramerViewModel()
        assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, vm.ui.value.state)
        assertNull(vm.ui.value.candidate)
        assertEquals(LookPreset.CLEAN, vm.ui.value.look)
        vm.onBackground()
    }

    @Test
    fun backgroundBeforeStartIsANoOp() {
        val vm = AutoFramerViewModel()
        vm.onBackground()
        assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, vm.ui.value.state)
        assertNull(vm.ui.value.candidate)
    }

    @Test
    fun deniedPermissionNeverStartsAnything() {
        val vm = AutoFramerViewModel()
        vm.onBackground()
        vm.onPermissionResult(false)
        assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, vm.ui.value.state)
    }

    @Test
    fun manualLockFromLivePreviewFramesTheWholeView() {
        val vm = AutoFramerViewModel()
        vm.onLockToggle()
        assertEquals(com.autoframer.core.fsm.CameraState.LOCKED_CROP, vm.ui.value.state)
        assertEquals(CropRect.FULL, vm.ui.value.candidate)
        vm.onBackground()
    }

    @Test
    fun adjustInLockedUpdatesTheCandidate() {
        val vm = AutoFramerViewModel()
        vm.onLockToggle()
        val adjusted = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        vm.onUserAdjusted(adjusted)
        assertEquals(com.autoframer.core.fsm.CameraState.LOCKED_CROP, vm.ui.value.state)
        assertEquals(adjusted, vm.ui.value.candidate)
        vm.onBackground()
    }

    @Test
    fun adjustIsIgnoredInLivePreview() {
        val vm = AutoFramerViewModel()
        vm.onUserAdjusted(CropRect(0.2f, 0.2f, 0.8f, 0.8f))
        assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, vm.ui.value.state)
        assertNull(vm.ui.value.candidate, "rejected adjust must not plant a candidate")
        vm.onBackground()
    }

    @Test
    fun unlockReturnsToCandidateReadyAndKeepsTheBox() {
        val vm = AutoFramerViewModel()
        vm.onLockToggle()
        vm.onLockToggle() // toggle back out of the lock
        assertEquals(com.autoframer.core.fsm.CameraState.CANDIDATE_READY, vm.ui.value.state)
        assertEquals(CropRect.FULL, vm.ui.value.candidate, "unlock keeps the candidate")
        vm.onBackground()
    }

    @Test
    fun shutterWithoutCameraFailsGracefullyFromLocked() {
        val vm = AutoFramerViewModel()
        vm.onLockToggle()
        vm.onShutter()
        assertEquals(com.autoframer.core.fsm.CameraState.LOCKED_CROP, vm.ui.value.state)
        assertFalse(vm.ui.value.processing)
        assertNotNull(vm.ui.value.message, "the failure must be surfaced to the user")
        vm.onBackground()
    }

    @Test
    fun directCaptureFromLivePreviewWithoutCameraEndsInLocked() {
        // LIVE_PREVIEW accepts CaptureRequested ("direct capture"); with no
        // camera the failure loop lands in LOCKED_CROP (capture-failure path).
        val vm = AutoFramerViewModel()
        vm.onShutter()
        assertEquals(com.autoframer.core.fsm.CameraState.LOCKED_CROP, vm.ui.value.state)
        assertFalse(vm.ui.value.processing)
        vm.onBackground()
    }

    @Test
    fun lookChangeUpdatesStateAndClearsMessages() {
        val vm = AutoFramerViewModel()
        vm.onShutter() // plants a failure message
        vm.onLookChange(LookPreset.DUSK)
        assertEquals(LookPreset.DUSK, vm.ui.value.look)
        assertNull(vm.ui.value.message, "look change must clear stale messages")
        vm.onBackground()
    }

    @Test
    fun clearMessageWorks() {
        val vm = AutoFramerViewModel()
        vm.onShutter()
        vm.clearMessage()
        assertNull(vm.ui.value.message)
        vm.onBackground()
    }

    @Test
    fun retakeFromLockedResetsEverything() {
        val vm = AutoFramerViewModel()
        vm.onLockToggle()
        vm.onUserAdjusted(CropRect(0.1f, 0.1f, 0.6f, 0.6f))
        vm.onRetake()
        assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, vm.ui.value.state)
        assertNull(vm.ui.value.candidate)
        assertNull(vm.ui.value.gradedPreview)
        vm.onBackground()
    }

    @Test
    fun repeatedBackgroundCyclesAreSafe() {
        val vm = AutoFramerViewModel()
        repeat(3) {
            vm.onBackground()
            vm.onPermissionResult(false)
        }
        assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, vm.ui.value.state)
    }
}
