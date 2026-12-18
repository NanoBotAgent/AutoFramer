package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.vision.BitmapPool
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BitmapPool lifecycle on real bitmaps: keyed reuse, the erase-to-transparent
 * guarantee (stale pixels must never leak between frames), recycled-bitmap
 * safety (accounting fix verified here), oversized requests, trim/shutdown.
 */
@RunWith(AndroidJUnit4::class)
class BitmapPoolDeviceTest {

    @Test
    fun sameSizeIsReusedAfterRelease() {
        val pool = BitmapPool()
        val a = pool.acquire(128, 96)
        pool.release(a)
        val b = pool.acquire(128, 96)
        assertSame(a, b, "same (w,h,config) must reuse the pooled instance")
        pool.shutdown()
    }

    @Test
    fun reuseAlwaysStartsFromTransparentBlack() {
        val pool = BitmapPool()
        val a = pool.acquire(64, 64)
        a.eraseColor(0xFFFF0000.toInt()) // paint everything red
        assertEquals(0xFFFF0000.toInt(), a.getPixel(0, 0))
        pool.release(a)
        val b = pool.acquire(64, 64)
        assertEquals(
            0, b.getPixel(0, 0),
            "pooled bitmaps must be erased on acquire: stale pixels must never leak",
        )
        assertEquals(0, b.getPixel(63, 63))
        pool.shutdown()
    }

    @Test
    fun differentSizesDoNotShare() {
        val pool = BitmapPool()
        val a = pool.acquire(64, 64)
        val b = pool.acquire(64, 32)
        assertNotSame(a, b)
        assertEquals(32, b.height, "requested size must be honored")
        pool.release(a); pool.release(b)
        pool.shutdown()
    }

    @Test
    fun configsAreKeyedSeparately() {
        val pool = BitmapPool()
        val rgb = pool.acquire(32, 32, Bitmap.Config.RGB_565)
        val argb = pool.acquire(32, 32, Bitmap.Config.ARGB_8888)
        assertNotSame(rgb, argb)
        assertEquals(Bitmap.Config.RGB_565, rgb.config)
        assertEquals(Bitmap.Config.ARGB_8888, argb.config)
        pool.release(rgb); pool.release(argb)
        pool.shutdown()
    }

    @Test
    fun releasingAnExternallyRecycledBitmapIsSafeAndNeverRepools() {
        val pool = BitmapPool()
        val a = pool.acquire(48, 48)
        a.recycle() // owner misuses the bitmap before returning it
        pool.release(a) // must not crash, must not query the dead bitmap
        assertEquals(0, pool.freeCount, "a recycled bitmap must never re-enter the pool")
        val b = pool.acquire(48, 48)
        assertFalse(b.isRecycled, "replacement must be a live bitmap")
        assertEquals(0, b.getPixel(0, 0), "replacement must be erased")
        pool.release(b)
        pool.shutdown()
    }

    @Test
    fun oversizedRequestsStillSucceed() {
        val pool = BitmapPool(maxBytes = 1024) // 512x512 ARGB needs 1 MB >> budget
        val huge = pool.acquire(512, 512)
        assertEquals(512, huge.width)
        assertEquals(0, huge.getPixel(511, 511))
        pool.release(huge) // returned to the bounded pool (per-key caps still apply)
        pool.shutdown()
        assertTrue(huge.isRecycled, "shutdown must recycle free bitmaps")
    }

    @Test
    fun trimFreesOnlyIdleBitmaps() {
        val pool = BitmapPool()
        // Acquire two DISTINCT instances first, then release one — otherwise
        // the second acquire reuses the pooled first instance.
        val first = pool.acquire(64, 64)
        val second = pool.acquire(64, 64)
        assertNotSame(first, second)
        pool.release(first) // first is now idle in the pool
        pool.trim()
        assertTrue(first.isRecycled, "trim must recycle idle bitmaps")
        assertTrue(!second.isRecycled, "trim must never touch in-use bitmaps")
        pool.release(second)
        pool.shutdown()
    }

    @Test
    fun shutdownIsIdempotentAndRecyclesEverythingFree() {
        val pool = BitmapPool()
        val a = pool.acquire(32, 32)
        val b = pool.acquire(32, 48)
        pool.release(a); pool.release(b)
        pool.shutdown()
        assertTrue(a.isRecycled && b.isRecycled)
        assertEquals(0, pool.freeCount)
        pool.shutdown() // second call must be a no-op
    }

    @Test
    fun interleavedSizesStayBounded() {
        val pool = BitmapPool(maxBytes = 4L * 1024 * 1024)
        repeat(12) { i ->
            if (i % 2 == 0) {
                val bmp = pool.acquire(384, 288)
                pool.release(bmp)
            } else {
                val bmp = pool.acquire(512, 384)
                pool.release(bmp)
            }
        }
        assertTrue(pool.freeCount <= 8, "two size keys, 4 per key: ${pool.freeCount}")
        assertEquals(0, pool.inUseCount)
        pool.shutdown()
        assertEquals(0, pool.freeCount)
    }

    @Test
    fun doubleReleaseAfterExternalRecycleDoesNotCrashTwice() {
        val pool = BitmapPool()
        val a = pool.acquire(32, 32)
        pool.release(a) // normal path: pooled
        a.recycle() // then the owner recycles the pooled bitmap directly
        pool.release(a) // second release on a dead bitmap: must be a no-op
        assertEquals(0, pool.inUseCount)
        pool.shutdown()
    }
}
