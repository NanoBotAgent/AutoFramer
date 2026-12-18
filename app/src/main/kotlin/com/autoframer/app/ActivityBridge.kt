package com.autoframer.app

import androidx.activity.ComponentActivity
import android.content.Context
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Activity-level wiring helper: keeps the VM free of Activity references beyond
 * what it needs for CameraX binding. The screen calls [startWhenReady] from a
 * LaunchedEffect and registers the background hook through [lifecycleHook].
 */
object ActivityBridge {

    fun startWhenReady(vm: AutoFramerViewModel, activity: ComponentActivity, previewView: PreviewView) {
        vm.attach(activity, previewView)
        vm.onForeground()
    }

    fun lifecycleHook(context: Context, vm: AutoFramerViewModel): androidx.lifecycle.LifecycleEventObserver =
        LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                vm.onBackground()
            }
        }
}
