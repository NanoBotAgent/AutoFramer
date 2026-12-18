package com.autoframer.core.testing

import com.autoframer.core.pool.Pool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pool lifecycle edge coverage beyond PoolTest: distinct in-use instances,
 * close-exactly-once accounting, reuse-does-not-recreate, cap-0 behavior, and
 * count consistency under churn.
 */
class PoolEdgeTest {

    private class Resource { var closedTimes = 0 }

    private fun newPool(maxPerKey: Int = 4, maxTotal: Int = 24) =
        Pool<String, Resource>(maxPerKey = maxPerKey, maxTotal = maxTotal, closer = { it.closedTimes++ })

    @Test
    fun twoInUseInstancesForTheSameKeyAreDistinct() {
        val pool = newPool()
        val a = pool.acquire("k") { Resource() }
        val b = pool.acquire("k") { Resource() }
        assertTrue(a !== b)
        assertEquals(2, pool.inUseCount)
        assertEquals(0, pool.freeCount)
    }

    @Test
    fun releaseAfterClearThrows() {
        val pool = newPool()
        val a = pool.acquire("k") { Resource() }
        pool.release("k", a)
        pool.clear()
        assertFailsWith<IllegalStateException> { pool.release("k", a) }
        assertEquals(1, a.closedTimes, "cleared object must have been closed exactly once")
    }

    @Test
    fun evictedObjectIsNeverReserved() {
        val pool = newPool(maxPerKey = 1)
        val a = pool.acquire("k") { Resource() }
        val b = pool.acquire("k") { Resource() }
        pool.release("k", a) // pooled
        pool.release("k", b) // evicted + closed
        val c = pool.acquire("k") { Resource() }
        assertSame(a, c, "the pooled object must be re-served")
        assertTrue(b !== c, "the evicted object must never come back")
        assertEquals(1, b.closedTimes, "evicted object was closed exactly once")
        assertEquals(0, c.closedTimes, "re-served object must be unclosed")
    }

    @Test
    fun closerRunsExactlyOncePerObject() {
        val pool = newPool(maxPerKey = 2)
        val objs = (1..6).map { pool.acquire("k") { Resource() } }
        objs.forEach { pool.release("k", it) } // 2 pooled, 4 closed
        pool.clear() // close the remaining 2
        val totalClosures = objs.sumOf { it.closedTimes }
        assertEquals(objs.size, totalClosures, "each object must be closed exactly once")
        for (o in objs) {
            assertTrue(o.closedTimes == 1, "exactly one closure per object")
        }
    }

    @Test
    fun acquireReusesWithoutCallingFactory() {
        val pool = newPool()
        var factoryCalls = 0
        val a = pool.acquire("k") { factoryCalls++; Resource() }
        pool.release("k", a)
        val b = pool.acquire("k") { factoryCalls++; Resource() }
        assertSame(a, b)
        assertEquals(1, factoryCalls, "reuse must not invoke the factory")
    }

    @Test
    fun zeroPerKeyCapClosesEveryRelease() {
        val pool = newPool(maxPerKey = 0)
        val a = pool.acquire("k") { Resource() }
        pool.release("k", a)
        assertEquals(0, pool.freeCount)
        assertEquals(1, pool.closedCount)
        assertTrue(a.closedTimes == 1)
    }

    @Test
    fun countsStayConsistentUnderChurn() {
        val pool = newPool(maxPerKey = 2, maxTotal = 5)
        val keys = listOf("a", "b", "c")
        // Deterministic mixed op sequence: acquire / release / occasional clear.
        var i = 0
        val held = ArrayList<Pair<String, Resource>>()
        repeat(40) {
            when (i % 3) {
                0 -> {
                    val k = keys[i % keys.size]
                    held += k to pool.acquire(k) { Resource() }
                }
                1 -> if (held.isNotEmpty()) {
                    val (k, obj) = held.removeAt(0)
                    pool.release(k, obj)
                }
                else -> if (held.size > 2) pool.clear()
            }
            assertEquals(pool.freeCount + pool.inUseCount, pool.totalCount, "counts diverged at op $i")
            i++
        }
    }

    @Test
    fun clearIsIdempotent() {
        val pool = newPool()
        val a = pool.acquire("k") { Resource() }
        pool.release("k", a)
        pool.clear()
        pool.clear()
        assertEquals(1, a.closedTimes, "second clear must not close anything new")
        assertEquals(0, pool.freeCount)
        assertFalse(pool.inUseCount > 0)
    }

    @Test
    fun differentKeysNeverShareQueues() {
        val pool = newPool()
        val a = pool.acquire("a") { Resource() }
        val b = pool.acquire("b") { Resource() }
        pool.release("a", a)
        pool.release("b", b)
        assertEquals(2, pool.freeCount)
        assertSame(a, pool.acquire("a") { Resource() })
        assertSame(b, pool.acquire("b") { Resource() })
    }
}
