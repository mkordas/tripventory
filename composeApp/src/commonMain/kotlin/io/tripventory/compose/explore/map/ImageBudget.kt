package io.tripventory.compose.explore.map

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal expect val mapImageLimitBytes: Long
internal val mapImages by lazy { ImageBudget(mapImageLimitBytes) }

/** UI dispatcher confined. Reserve before decoding, including every retained mip level.
 * A globe reservation stays resident until released. Cached tiles yield space in global LRU order. */
internal class ImageBudget(val limit: Long) {
    init { require(limit > 0) }

    var used: Long = 0
        private set
    private val tiles = linkedSetOf<Reservation>()
    private val permits = Semaphore(4)

    suspend fun <T> fetching(block: suspend () -> T): T = permits.withPermit { block() }

    inner class Reservation internal constructor(bytes: Long) {
        var bytes = bytes
            private set

        /** The certified upper bound is reserved before decoding. A smaller
         * actual bitmap may return unused capacity without another admission. */
        fun shrinkTo(actualBytes: Long) {
            check(!released)
            require(actualBytes in 1..bytes)
            used -= bytes - actualBytes
            bytes = actualBytes
        }
        internal var pinned: () -> Boolean = { false }
        internal var evict: () -> Unit = {}
        private var released = false
        private var borrowers = 0

        /** The background atlas painter still owns the bitmap if its cache is evicted. */
        fun borrow(): () -> Unit {
            check(!released)
            borrowers++
            var returned = false
            return {
                if (!returned) {
                    returned = true
                    borrowers--
                    if (released && borrowers == 0) used -= bytes
                }
            }
        }

        internal fun touch() {
            check(!released)
            tiles.remove(this)
            tiles.add(this)
        }

        fun release() {
            if (released) return
            released = true
            tiles.remove(this)
            // Eviction drops the cache's ownership, not a painter's snapshot.
            if (borrowers == 0) used -= bytes
        }
    }

    fun reserve(bytes: Long): Reservation? {
        if (bytes !in 1..limit) return null
        while (used > limit - bytes) {
            val victim = tiles.firstOrNull { !it.pinned() } ?: tiles.firstOrNull() ?: return null
            victim.release()
            victim.evict()
        }
        used += bytes
        return Reservation(bytes)
    }
}

internal enum class ImageAdmission { STORED, INVALID, NO_BUDGET }

internal class ImageLru<K, T : Any>(
    private val budget: ImageBudget,
    private val maxAgeMs: Long,
    private val clockMs: () -> Long,
    private val pinned: (K) -> Boolean,
    private val changed: () -> Unit,
) {
    private class Entry<T>(val value: T, val held: ImageBudget.Reservation, val at: Long, val valid: () -> Boolean)
    private val entries = mutableMapOf<K, Entry<T>>()
    val totalBytes get() = entries.values.sumOf { it.held.bytes }
    val size get() = entries.size

    operator fun get(key: K): T? {
        val entry = entries[key] ?: return null
        if (!entry.valid() || clockMs() - entry.at > maxAgeMs) {
            remove(key)
            return null
        }
        entry.held.touch()
        return entry.value
    }

    /** Acquire an immutable snapshot lease before leaving the UI dispatcher. */
    fun borrow(key: K): Pair<T, () -> Unit>? {
        val value = get(key) ?: return null
        return value to entries.getValue(key).held.borrow()
    }

    fun remove(key: K) {
        entries.remove(key)?.held?.release()
    }

    fun removeWhere(predicate: (K) -> Boolean) {
        val removed = entries.keys.filter(predicate)
        removed.forEach(::remove)
        if (removed.isNotEmpty()) changed()
    }

    fun pruneInvalid() {
        val now = clockMs()
        removeWhere { key -> entries[key]?.let { !it.valid() || now - it.at > maxAgeMs } == true }
    }

    fun decode(key: K, bytes: Long, valid: () -> Boolean = { true }, load: () -> T?): Boolean =
        admit(key, bytes, valid, load) == ImageAdmission.STORED

    /** Local budget pressure is not a failed provider response. */
    fun admit(key: K, bytes: Long, valid: () -> Boolean = { true }, load: () -> T?): ImageAdmission {
        remove(key)
        pruneInvalid()
        if (!valid()) return ImageAdmission.INVALID
        val held = budget.reserve(bytes) ?: return ImageAdmission.NO_BUDGET
        return admitReserved(key, held, valid, load)
    }

    /** Takes ownership of a reservation held by an asynchronous decoder. */
    fun admitReserved(key: K, held: ImageBudget.Reservation, valid: () -> Boolean = { true }, load: () -> T?): ImageAdmission {
        remove(key)
        val now = clockMs()
        pruneInvalid()
        var installed = false
        try {
            if (!valid()) return ImageAdmission.INVALID
            val value = load() ?: return ImageAdmission.INVALID
            // A lease can expire while a synchronous native decoder is working.
            if (!valid()) return ImageAdmission.INVALID
            held.pinned = { pinned(key) }
            held.evict = { entries.remove(key); changed() }
            held.touch()
            entries[key] = Entry(value, held, now, valid)
            installed = true
            changed()
            return ImageAdmission.STORED
        } finally {
            if (!installed) held.release()
        }
    }

    fun clear() {
        entries.values.forEach { it.held.release() }
        entries.clear()
    }
}

/** Register before starting even on Main.immediate. A cancelled predecessor cannot remove its replacement. */
internal class VisibleLoads<K>(private val scope: CoroutineScope) {
    private val jobs = mutableMapOf<K, Job>()
    fun contains(key: K): Boolean = key in jobs
    fun retain(keys: Set<K>) {
        (jobs.keys - keys).forEach { jobs.remove(it)?.cancel() }
    }

    fun start(key: K, load: suspend () -> Unit) {
        if (key in jobs) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            ensureActive()
            load()
        }
        jobs[key] = job
        job.invokeOnCompletion { if (jobs[key] === job) jobs.remove(key) }
        job.start()
    }
}
