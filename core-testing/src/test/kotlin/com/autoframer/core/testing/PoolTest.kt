package com.autoframer.core.testing

import com.autoframer.core.pool.Pool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PoolTest {

    private fun newPool(maxPerKey: Int = 4, maxTotal: Int = 24) =
        Pool<String, Box>(maxPerKey = maxPerKey, maxTotal = maxTotal, closer = { it.closed = true })

    @Test
    fun reusesReleasedInstanceForSameKey() {
        val pool = newPool()
        val a = pool.acquire("384x384") { Box() }
        pool.release("384x384", a)
        val b = pool.acquire("384x384") { Box() }
        assertSame(a, b, "same key must reuse the pooled instance")
        assertEquals(1, pool.inUseCount)
        assertEquals(0, pool.closedCount)
    }

    @Test
    fun differentKeysDoNotShare() {
        val pool = newPool()
        val a = pool.acquire("384x384") { Box() }
        pool.release("384x384", a)
        val b = pool.acquire("512x512") { Box() }
        assertNotSame(a, b)
    }

    @Test
    fun doubleReleaseThrows() {
        val pool = newPool()
        val a = pool.acquire("k") { Box() }
        pool.release("k", a)
        assertFailsWith<IllegalStateException> { pool.release("k", a) }
    }

    @Test
    fun foreignReleaseThrows() {
        val pool = newPool()
        assertFailsWith<IllegalStateException> { pool.release("k", Box()) }
    }

    @Test
    fun perKeyCapEvictsNewestFreeAndCloses() {
        val pool = newPool(maxPerKey = 2)
        val a = pool.acquire("k") { Box() }
        val b = pool.acquire("k") { Box() }
        val c = pool.acquire("k") { Box() }
        pool.release("k", a)
        pool.release("k", b)
        assertEquals(2, pool.freeCount)
        pool.release("k", c) // per-key cap reached → newest free is closed
        assertEquals(2, pool.freeCount)
        assertEquals(1, pool.closedCount)
        assertTrue(c.closed, "evicted object must be closed")
        assertFalse(a.closed || b.closed)
    }

    @Test
    fun totalCapRespected() {
        val pool = newPool(maxPerKey = 10, maxTotal = 3)
        val objs = (1..4).map { pool.acquire("k$it") { Box() } }
        objs.forEachIndexed { i, o -> pool.release("k${i + 1}", o) }
        // First release arrives with the pool already full → that object is
        // closed; the remaining three fit exactly into the capacity.
        assertEquals(3, pool.freeCount)
        assertEquals(1, pool.closedCount)
        assertTrue(objs[0].closed, "release into a full pool must close the released object")
        assertFalse(objs[3].closed)
    }

    @Test
    fun releaseIntoFullPoolClosesReleasedNotInUse() {
        val pool = newPool(maxPerKey = 1, maxTotal = 1)
        val held = pool.acquire("held") { Box() }
        val a = pool.acquire("k") { Box() }
        // Releasing `a` while `held` is still in use: owned = 1 (held) = maxTotal
        // → `a` is closed, never pooled.
        pool.release("k", a)
        assertEquals(0, pool.freeCount)
        assertTrue(a.closed, "release into a full pool closes the released object")
        assertFalse(held.closed, "the in-use object was never touched")
        // Now releasing `held` finds an empty pool → pooled cleanly.
        pool.release("held", held)
        assertEquals(1, pool.freeCount)
        assertFalse(held.closed)
    }

    @Test
    fun clearClosesAllFreeAndEmptiesQueues() {
        val pool = newPool()
        val a = pool.acquire("k") { Box() }
        val b = pool.acquire("j") { Box() }
        pool.release("k", a)
        pool.release("j", b)
        pool.clear()
        assertEquals(0, pool.freeCount)
        assertEquals(2, pool.closedCount)
        assertTrue(a.closed && b.closed)
        // Acquire after clear works again.
        val c = pool.acquire("k") { Box() }
        assertEquals(1, pool.inUseCount)
        pool.release("k", c)
    }

    class Box { var closed = false }
}
