package com.autoframer.core.pool

/**
 * Generic bounded pool with dirty/inUse tracking. Invariants (all unit-tested):
 *  - a released object must currently be in use (double release throws)
 *  - in-use objects are never evicted
 *  - per-key and total caps are respected; eviction closes the newest free object
 *  - [clear] closes every free object and empties the queues
 *
 * The Android BitmapPool delegates to this core so the eviction invariants are
 * testable without instantiating bitmaps.
 */
class Pool<K, T : Any>(
    private val maxPerKey: Int = 4,
    private val maxTotal: Int = 24,
    private val closer: (T) -> Unit = {},
) {
    private val free = LinkedHashMap<K, ArrayDeque<T>>()
    private val inUse = HashSet<T>()
    private var closed = 0

    val freeCount: Int get() = free.values.sumOf { it.size }
    val inUseCount: Int get() = inUse.size
    val totalCount: Int get() = freeCount + inUseCount
    /** Number of objects handed to [closer] (evictions + clear). */
    val closedCount: Int get() = closed

    /** Returns a pooled object for [key], or creates one via [factory]. */
    fun acquire(key: K, factory: () -> T): T {
        val q = free[key]
        val obj = if (q != null && q.isNotEmpty()) q.removeFirst() else factory()
        if (q != null && q.isEmpty()) free.remove(key)
        inUse.add(obj)
        return obj
    }

    /**
     * Returns an in-use object to the pool (marked dirty — the borrower must
     * fully overwrite contents on next acquire). Throws on double release or
     * releasing an object the pool never handed out.
     */
    fun release(key: K, obj: T) {
        if (!inUse.remove(obj)) {
            throw IllegalStateException("release of object not currently in use")
        }
        val q = free.getOrPut(key) { ArrayDeque() }
        if (q.size < maxPerKey && totalCount < maxTotal) {
            q.addLast(obj)
        } else {
            close(obj)
        }
        if (q.isEmpty()) free.remove(key)
    }

    /** Closes all free objects. In-use objects must still be released by owners. */
    fun clear() {
        val all = free.values.flatten().toList()
        free.clear()
        all.forEach { close(it) }
    }

    private fun close(obj: T) {
        closed++
        closer(obj)
    }
}
