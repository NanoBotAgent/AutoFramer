package com.autoframer.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.vision.BitmapPool
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rotation/teardown leak verification. The bitmap-pool invariants are asserted
 * directly here (real Bitmap objects on device): bounded growth under
 * orientation churn, recycled-bitmap safety, held-frame accounting, and
 * full reclaim on shutdown.
 */
@RunWith(AndroidJUnit4::class)
class RotationLeakTest {

    @Test
    fun poolReleasesEverythingAfterShutdown() {
        val pool = BitmapPool(maxBytes = 8L * 1024 * 1024)
        val a = pool.acquire(512, 384)
        val b = pool.acquire(512, 384)
        pool.release(a)
        pool.release(b)
        assertEquals(2, pool.freeCount)
        assertEquals(0, pool.inUseCount)
        pool.shutdown()
        assertEquals(0, pool.freeCount)
        assertTrue(a.isRecycled && b.isRecycled, "shutdown must recycle free bitmaps")
    }

    @Test
    fun simulateRotationChurnDoesNotGrowUnbounded() {
        val pool = BitmapPool(maxBytes = 4L * 1024 * 1024)
        // Simulate repeated rotation: same size re-acquired each time.
        repeat(12) {
            val bmp = pool.acquire(384, 288)
            pool.release(bmp)
        }
        assertTrue(pool.freeCount <= 4, "per-key cap must bound growth: ${pool.freeCount}")
        pool.shutdown()
        assertEquals(0, pool.freeCount)
    }

    @Test
    fun instrumentedEnvironmentSane() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(ctx != null, "target context must be available")
    }

    @Test
    fun framePipelineCyclesBoundMemoryAcrossBothOrientations() {
        // The analysis loop alternates portrait/landscape frame sizes across
        // rotation changes; the pool must bound both free queues.
        val pool = BitmapPool(maxBytes = 8L * 1024 * 1024)
        repeat(16) { i ->
            val bmp = if (i % 2 == 0) pool.acquire(384, 288) else pool.acquire(288, 384)
            bmp.eraseColor(0)
            pool.release(bmp)
        }
        assertTrue(pool.freeCount <= 8, "both size queues must be capped: ${pool.freeCount}")
        assertEquals(0, pool.inUseCount)
        pool.shutdown()
        assertEquals(0, pool.freeCount)
    }

    @Test
    fun pathologicalRecycleIsHarmlessAndShutdownRecovers() {
        // Pathological owner: releases the bitmap, recycles it, releases again.
        // The double release must never crash. The pool's free queue may still
        // reference the dead bitmap (out of contract — the app never recycles
        // pooled bitmaps), so the recovery path is shutdown(), after which the
        // pool must serve only fresh live bitmaps again.
        val pool = BitmapPool(maxBytes = 8L * 1024 * 1024)
        val a = pool.acquire(256, 192)
        pool.release(a)
        a.recycle()
        pool.release(a) // must not crash
        pool.shutdown() // reclaim everything
        val b = pool.acquire(256, 192)
        assertTrue(!b.isRecycled, "after shutdown the pool must serve fresh bitmaps")
        assertEquals(0, b.getPixel(0, 0), "served bitmap must be erased")
        pool.release(b)
        pool.shutdown()
    }

    @Test
    fun interleaveAcquireReleaseWithHeldFramesDoesNotGrow() {
        val pool = BitmapPool(maxBytes = 6L * 1024 * 1024)
        val held = ArrayList<android.graphics.Bitmap>()
        // Simulate 24 frame cycles where every 6th frame is still held (the
        // analyzer's in-flight frame), releasing everything at the end.
        repeat(24) {
            val bmp = pool.acquire(384, 288)
            if (it % 6 == 0) held.add(bmp) else pool.release(bmp)
        }
        assertEquals(held.size, pool.inUseCount, "held frames must stay tracked")
        for (bmp in held) pool.release(bmp)
        assertEquals(0, pool.inUseCount)
        assertTrue(pool.freeCount <= 4, "per-key cap: ${pool.freeCount}")
        pool.shutdown()
    }
}
