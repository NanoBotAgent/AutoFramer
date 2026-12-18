package com.autoframer.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.vision.BitmapPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rotation/teardown leak verification. The bitmap-pool invariants are asserted
 * directly here (real Bitmap objects on device); activity-rotation churn is
 * driven by the screen in manual QA plus the pool-level assertions below.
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
        assertTrue("shutdown must recycle free bitmaps", a.isRecycled && b.isRecycled)
    }

    @Test
    fun simulateRotationChurnDoesNotGrowUnbounded() {
        val pool = BitmapPool(maxBytes = 4L * 1024 * 1024)
        // Simulate repeated rotation: same size re-acquired each time.
        repeat(12) {
            val bmp = pool.acquire(384, 288)
            pool.release(bmp)
        }
        assertTrue("per-key cap must bound growth: ${pool.freeCount}", pool.freeCount <= 4)
        pool.shutdown()
        assertEquals(0, pool.freeCount)
    }

    @Test
    fun instrumentedEnvironmentSane() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(ctx != null)
    }
}
