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

    inner class Reservation internal constructor(val bytes: Long) {
        internal var pinned: () -> Boolean = { false }
        internal var evict: () -> Unit = {}
        private var released = false

        internal fun touch() {
            check(!released)
            tiles.remove(this)
            tiles.add(this)
        }

        fun release() {
            if (released) return
            released = true
            tiles.remove(this)
            used -= bytes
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
        val now = clockMs()
        pruneInvalid()
        if (!valid()) return ImageAdmission.INVALID
        val held = budget.reserve(bytes) ?: return ImageAdmission.NO_BUDGET
        try {
            val value = load() ?: return ImageAdmission.INVALID
            // A lease can expire while a synchronous native decoder is working.
            if (!valid()) return ImageAdmission.INVALID
            held.pinned = { pinned(key) }
            held.evict = { entries.remove(key); changed() }
            held.touch()
            entries[key] = Entry(value, held, now, valid)
            changed()
            return ImageAdmission.STORED
        } finally {
            if (key !in entries) held.release()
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
