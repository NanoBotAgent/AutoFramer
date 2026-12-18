package com.autoframer.vision

import androidx.camera.core.ImageProxy

/**
 * Guarantees the ImageProxy is closed exactly once on every code path —
 * success, analyzer exception, cancellation — so `STRATEGY_KEEP_ONLY_LATEST`
 * can never stall on a leaked frame. Unit-tested with a fake proxy in
 * vision/src/test (the guarantee is a JVM-level property of this wrapper).
 */
inline fun <R> ImageProxy.useFrame(block: (ImageProxy) -> R): R {
    try {
        return block(this)
    } finally {
        close()
    }
}
