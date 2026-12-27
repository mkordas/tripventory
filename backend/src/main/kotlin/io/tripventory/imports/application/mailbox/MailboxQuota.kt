package io.tripventory.imports.application.mailbox

import java.time.Clock
import java.util.UUID

internal enum class MailMethod { PROFILE, SEARCH, HISTORY, METADATA, BODY, ATTACHMENT }

/** One shared scheduler per project. Only opaque references wait in this queue.
 * The fake driver supplies method costs and refills. Live quota settings are a release gate.
 */
internal class MailboxQuota(
    private val clock: Clock,
    private val projectPerMinute: Int,
    private val userPerMinute: Int,
    private val costs: Map<MailMethod, Int>,
    private val workers: Int = 8,
    private val capacity: Int = 1024
) {
    private val pending = linkedMapOf<UUID, Long>()
    private val active = mutableSetOf<UUID>()
    private val cancelled = mutableSetOf<UUID>()
    private val project = Bucket(projectPerMinute)
    private val users = mutableMapOf<UUID, Bucket>()
    private var failures = 0
    private var resume = 0L
    private val now get() = clock.instant().epochSecond

    init {
        require(workers in 1..8 && capacity > 0 && projectPerMinute > 0 && userPerMinute > 0)
        require(MailMethod.entries.all { costs.getValue(it) > 0 })
    }

    @Synchronized
    fun enqueue(connection: UUID): Boolean {
        if (connection in pending || connection in active || pending.size >= capacity) return false
        pending[connection] = now
        return true
    }

    @Synchronized
    fun backlogAge() = pending.values.firstOrNull()?.let { now - it } ?: 0L

    @Synchronized
    fun acquire(): UUID? {
        if (active.size >= workers || resume > now) return null
        val id = pending.keys.firstOrNull() ?: return null
        pending.remove(id)
        active.add(id)
        return id
    }

    @Synchronized
    fun release(id: UUID, result: SyncResult) {
        active.remove(id)
        if (cancelled.remove(id)) return
        if (result == SyncResult.PARTIAL) enqueue(id)
        if (result == SyncResult.BACKOFF && ++failures >= 5) {
            resume = now + 60
            failures = 0
        } else if (result == SyncResult.COMPLETE) failures = 0
    }

    @Synchronized
    fun remove(id: UUID, forgetBudget: Boolean) {
        pending.remove(id)
        if (id in active) cancelled.add(id)
        if (forgetBudget) users.remove(id)
    }

    @Synchronized
    fun allow(id: UUID, method: MailMethod): Boolean {
        if (resume > now) return false
        val cost = costs.getValue(method)
        val user = users.getOrPut(id) { Bucket(userPerMinute) }
        if (!project.available(cost) || !user.available(cost)) return false
        project.remaining -= cost
        user.remaining -= cost
        return true
    }

    private inner class Bucket(private val limit: Int) {
        var remaining = limit.toDouble()
        private var updated = now
        fun available(cost: Int): Boolean {
            val current = now
            remaining = minOf(limit.toDouble(), remaining + maxOf(0L, current - updated) * (limit / 60.0))
            updated = current
            return remaining >= cost
        }
    }
}
