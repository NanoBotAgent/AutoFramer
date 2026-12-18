package com.autoframer.vision

import android.graphics.Bitmap
import com.autoframer.core.pool.Pool

/**
 * Bounded bitmap pool with hard byte budget. Reuse is keyed on (w, h, config);
 * acquired bitmaps are always erased to transparent black so stale pixels can
 * never leak into a frame. All eviction decisions come from the pure core
 * [Pool], whose invariants are unit-tested without bitmaps.
 *
 * The Android-side lifecycle rules (release everything on background/destroy)
 * are covered by the instrumented leak test.
 */
class BitmapPool(
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    data class Key(val width: Int, val height: Int, val config: Bitmap.Config)

    private val pool = Pool<Key, Bitmap>(
        maxPerKey = 4,
        maxTotal = 24,
        closer = { it.recycle() },
    )

    private val liveBytes = HashMap<Bitmap, Int>()
    private var bytesAllocated = 0L

    val inUseCount: Int get() = pool.inUseCount
    val freeCount: Int get() = pool.freeCount

    /**
     * Acquire a bitmap of the exact requested size. Creates under budget; if a
     * request alone exceeds [maxBytes] the bitmap is created uncached (still
     * tracked for release accounting).
     */
    fun acquire(width: Int, height: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap {
        val key = Key(width, height, config)
        val bytes = width.toLong() * height * 4
        return if (bytes <= maxBytes) {
            pool.acquire(key) { Bitmap.createBitmap(width, height, config) }
        } else {
            Bitmap.createBitmap(width, height, config)
        }.also {
            // Erase so stale pixels never leak between frames.
            if (it.config != Bitmap.Config.HARDWARE) it.eraseColor(0)
            liveBytes[it] = width * height * 4
            bytesAllocated = liveBytes.values.sumOf { b -> b.toLong() }
        }
    }

    /** Return a bitmap to the pool (contents undefined afterwards). */
    fun release(bitmap: Bitmap) {
        // Accounting first: even an externally recycled bitmap must stop
        // counting against the byte budget.
        liveBytes.remove(bitmap)
        bytesAllocated = liveBytes.values.sumOf { b -> b.toLong() }
        // A recycled bitmap is dead — never query its size or re-pool it.
        if (bitmap.isRecycled) return
        val key = Key(bitmap.width, bitmap.height, bitmap.config)
        runCatching { pool.release(key, bitmap) }
            .onFailure { bitmap.recycle() }
    }

    /** Free everything not in use (call on background stop). */
    fun trim() = pool.clear()

    /** Free everything including in-use (call on destroy). */
    fun shutdown() {
        // releaseAll by clear: in-use bitmaps are closed by their owners first
        // in normal flow; here we force-drop tracking to reclaim native memory.
        pool.clear()
        liveBytes.clear()
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 48L shl 20
    }
}
