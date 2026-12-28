package io.tripventory.imports.application.mailbox

import java.time.Clock
import java.util.UUID

internal enum class MailMethod { PROFILE, SEARCH, HISTORY, METADATA, BODY, ATTACHMENT }

/** The daily scan and a separately approved historical search. They share a connection, not a fate. */
internal enum class MailLane { DAILY, HISTORICAL }

internal data class MailWork(val connection: UUID, val lane: MailLane)

/** One shared scheduler per project. Only opaque references wait in this queue.
 * The fake driver supplies method costs and refills. Live quota settings are a release gate.
 *
 * Daily work goes first. A historical turn follows at most [DAILY_TURNS] daily ones, uses at most
 * half of the workers and queue, and spends only quota above the half kept for daily scans.
 */
internal class MailboxQuota(
    private val clock: Clock,
    private val projectPerMinute: Int,
    private val userPerMinute: Int,
    private val costs: Map<MailMethod, Int>,
    private val workers: Int = 8,
    private val capacity: Int = 1024
) {
    private val pending = MailLane.entries.associateWith { linkedMapOf<UUID, Long>() }
    private val active = mutableMapOf<UUID, MailLane>()
    private val cancelled = mutableSetOf<UUID>()
    private val project = Bucket(projectPerMinute)
    private val users = mutableMapOf<UUID, Bucket>()
    private val failures = mutableMapOf<MailLane, Int>()
    private val resume = mutableMapOf<MailLane, Long>()
    private var dailyTurns = 0
    private val now get() = clock.instant().epochSecond

    init {
        require(workers in 1..8 && capacity > 0 && projectPerMinute > 0 && userPerMinute > 0)
        require(MailMethod.entries.all { costs.getValue(it) > 0 })
    }

    private fun queue(lane: MailLane) = pending.getValue(lane)

    @Synchronized
    fun enqueue(connection: UUID, lane: MailLane = MailLane.DAILY): Boolean {
        val queue = queue(lane)
        val limit = if (lane == MailLane.DAILY) capacity else maxOf(1, capacity / 2)
        if (connection in queue || active[connection] == lane || queue.size >= limit) return false
        queue[connection] = now
        return true
    }

    @Synchronized
    fun backlogAge(lane: MailLane = MailLane.DAILY) = queue(lane).values.firstOrNull()?.let { now - it } ?: 0L

    @Synchronized
    fun acquire(): MailWork? {
        if (active.size >= workers) return null
        val daily = next(MailLane.DAILY)
        val historical = next(MailLane.HISTORICAL)
        val work = if (historical != null && (daily == null || dailyTurns >= DAILY_TURNS)) historical else daily
        if (work == null) return null
        dailyTurns = if (work.lane == MailLane.DAILY) dailyTurns + 1 else 0
        queue(work.lane).remove(work.connection)
        active[work.connection] = work.lane
        return work
    }

    private fun next(lane: MailLane): MailWork? {
        if (paused(lane)) return null
        if (lane == MailLane.HISTORICAL && active.values.count { it == lane } >= maxOf(1, workers / 2)) return null
        // One lease per connection. Its own daily scan always precedes its historical search.
        val id = queue(lane).keys.firstOrNull {
            it !in active && (lane == MailLane.DAILY || it !in queue(MailLane.DAILY))
        } ?: return null
        return MailWork(id, lane)
    }

    // Historical failures never delay daily scans. A daily provider pause stops both.
    private fun paused(lane: MailLane) = (resume[MailLane.DAILY] ?: 0L) > now || (resume[lane] ?: 0L) > now

    @Synchronized
    fun release(work: MailWork, result: SyncResult) {
        active.remove(work.connection)
        if (cancelled.remove(work.connection)) return
        if (result == SyncResult.PARTIAL) enqueue(work.connection, work.lane)
        if (result == SyncResult.BACKOFF) {
            val count = (failures[work.lane] ?: 0) + 1
            failures[work.lane] = count % 5
            if (count >= 5) resume[work.lane] = now + 60
        } else if (result == SyncResult.COMPLETE) failures[work.lane] = 0
    }

    @Synchronized
    fun remove(id: UUID, forgetBudget: Boolean) {
        MailLane.entries.forEach { cancel(id, it) }
        if (forgetBudget) users.remove(id)
    }

    /** Stops one lane. The other lane keeps its place and its running work. */
    @Synchronized
    fun cancel(id: UUID, lane: MailLane) {
        queue(lane).remove(id)
        if (active[id] == lane) cancelled.add(id)
    }

    @Synchronized
    fun allow(id: UUID, method: MailMethod, lane: MailLane = MailLane.DAILY): Boolean {
        if (paused(lane)) return false
        val cost = costs.getValue(method)
        val user = users.getOrPut(id) { Bucket(userPerMinute) }
        if (!project.available(cost, lane) || !user.available(cost, lane)) return false
        project.remaining -= cost
        user.remaining -= cost
        return true
    }

    private inner class Bucket(private val limit: Int) {
        var remaining = limit.toDouble()
        private var updated = now
        fun available(cost: Int, lane: MailLane): Boolean {
            val current = now
            remaining = minOf(limit.toDouble(), remaining + maxOf(0L, current - updated) * (limit / 60.0))
            updated = current
            // A full bucket admits any single call. A search that still cannot advance stalls by itself.
            val reserve = if (lane == MailLane.DAILY) 0.0 else minOf(limit / 2.0, maxOf(0.0, limit.toDouble() - cost))
            return remaining >= cost + reserve
        }
    }

    private companion object {
        const val DAILY_TURNS = 3
    }
}
