package io.tripventory.imports

import io.tripventory.imports.application.mailbox.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MailboxHistoryTest {
    private val now = Instant.parse("2026-01-02T00:00:00Z").epochSecond

    private fun walk(range: HistoryRange): Pair<List<ReceiptWindow>, HistoryScan> {
        var scan = HistoryScan.open(range, now)
        val windows = mutableListOf<ReceiptWindow>()
        while (scan.unfinished()) {
            windows.add(scan.window())
            scan = scan.settle(complete = true, now)
        }
        return windows to scan
    }

    @Test
    fun `each opted-in range is walked newest first in fixed slices without overlap or holes`() {
        for (range in HistoryRange.entries) {
            val (windows, done) = walk(range)
            assertEquals(now + 1, windows.first().until)
            assertTrue(windows.zipWithNext().all { (newer, older) -> newer.from == older.until })
            assertTrue(windows.all { it.from < it.until && it.afterSeconds >= 0 })
            assertEquals(listOf(ReceiptSpan(range.from(now + 1), now + 1)), done.covered)
            assertEquals(SyncResult.COMPLETE, done.result)
            val recent = windows.filter { it.from >= HistoryScan.ARCHIVE }
            assertTrue(recent.all { it.until - it.from <= HistoryScan.SLICE })
            // Only the oldest window of a range, or of the mail-service era, may be shorter.
            assertTrue(recent.dropLast(1).all { it.until - it.from == HistoryScan.SLICE })
        }
        val (all, _) = walk(HistoryRange.ALL_AVAILABLE)
        assertEquals(1L to HistoryScan.ARCHIVE, all.last().from to all.last().until)
        assertEquals(13, walk(HistoryRange.YEAR).first.size)
        assertEquals(61, walk(HistoryRange.FIVE_YEARS).first.size)
    }

    @Test
    fun `an unreadable window shrinks then becomes a gap while older slices continue`() {
        var scan = HistoryScan.open(HistoryRange.YEAR, now)
        val widths = List(3) { scan = scan.split(now); scan.window().run { until - from } }
        assertEquals(listOf(2, 4, 8).map { HistoryScan.SLICE / it }, widths)
        scan = scan.split(now)
        assertEquals(listOf(ReceiptSpan(now + 1 - HistoryScan.SLICE / 8, now + 1)), scan.gaps)
        assertTrue(scan.covered.isEmpty())
        // The rest of this slice keeps the small window. The next slice starts at full width.
        repeat(7) {
            assertEquals(HistoryScan.SLICE / 8, scan.window().run { until - from })
            scan = scan.settle(complete = true, now)
        }
        assertEquals(HistoryScan.SLICE, scan.window().run { until - from })
        while (scan.unfinished()) scan = scan.settle(complete = true, now)
        assertEquals(1, scan.gaps.size)
        assertEquals(scan.gaps.single().from, scan.covered.single().until)

        val again = assertNotNull(scan.resume(now))
        assertEquals(scan.gaps, again.pending)
        assertTrue(again.gaps.isEmpty())
        val closed = again.settle(complete = true, now)
        assertEquals(listOf(ReceiptSpan(HistoryRange.YEAR.from(now + 1), now + 1)), closed.covered)
        assertNull(closed.resume(now))
    }

    @Test
    fun `a persistently unreadable mailbox stalls and retries gaps after older mail`() {
        var scan = HistoryScan.open(HistoryRange.ALL_AVAILABLE, now)
        var attempts = 0
        while (scan.result == SyncResult.PARTIAL) {
            scan = scan.split(now)
            attempts++
        }
        assertEquals(SyncResult.STALLED, scan.result)
        assertTrue(attempts <= 50)
        val gap = scan.gaps.single()
        val resumed = assertNotNull(scan.resume(now))
        assertEquals(gap.from, resumed.window().until)
        assertEquals(gap, resumed.pending.last())
        assertTrue(resumed.covered.isEmpty())
    }

    @Test
    fun `idle searches and outdated consent lapse but finished coverage stays`() {
        val scan = HistoryScan.open(HistoryRange.YEAR, now)
        assertFalse(scan.lapsed(now + 30 * DAY - 1))
        assertTrue(scan.lapsed(now + 30 * DAY))
        assertTrue(scan.copy(disclosure = HistoryScan.DISCLOSURE + 1).lapsed(now))
        assertTrue(scan.copy(version = MailboxTemplate.VERSION + 1).lapsed(now))
        assertFalse(scan.copy(result = SyncResult.COMPLETE).lapsed(now + 365 * DAY))
        // Reopening gaps under changed terms would make a finished search lapse with its results.
        val finished = scan.copy(result = SyncResult.COMPLETE, gaps = scan.pending, pending = emptyList())
        assertNotNull(finished.resume(now))
        assertNull(finished.copy(disclosure = HistoryScan.DISCLOSURE + 1).resume(now))
        assertNull(finished.copy(version = MailboxTemplate.VERSION + 1).resume(now))
    }

    @Test
    fun `runs without progress wait longer and then stop while an expired token shrinks the window`() {
        var scan = HistoryScan.open(HistoryRange.YEAR, now)
        var time = now
        var runs = 0
        while (true) {
            scan = scan.attempt(time) ?: break
            runs++
            time = maxOf(time, scan.nextRun)
        }
        assertEquals(HistoryScan.MAX_IDLE, runs)
        assertTrue(time - now in DAY / 2..2 * DAY)
        assertEquals(0, assertNotNull(scan.advanced(time).attempt(time)).nextRun)
        assertEquals(0, assertNotNull(scan.copy(result = SyncResult.STALLED).resume(time)).idle)

        val open = HistoryScan.open(HistoryRange.YEAR, now).copy(cursor = HistoryCursor(now, "token"))
        val restarted = open.expireCursor(now, connectionStopped = false)
        assertNull(restarted.cursor)
        assertEquals(HistoryScan.SLICE / 2, restarted.window().run { until - from })
        val paused = open.copy(result = SyncResult.PAUSED).expireCursor(now, connectionStopped = false)
        assertEquals(SyncResult.PAUSED to 0, paused.result to paused.splits)
        assertEquals(open.copy(cursor = null), open.expireCursor(now, connectionStopped = true), "Pausing is not a failure")
    }

    @Test
    fun `daily work goes first and historical searches get a bounded share`() {
        val clock = MailClock()
        val quota = MailboxQuota(clock, 100, 100, MailMethod.entries.associateWith { 1 }, workers = 2, capacity = 10)
        val daily = List(8) { UUID.randomUUID() }
        val history = List(5) { UUID.randomUUID() }
        history.forEach { assertTrue(quota.enqueue(it, MailLane.HISTORICAL)) }
        assertFalse(quota.enqueue(UUID.randomUUID(), MailLane.HISTORICAL), "Backfills cannot fill the queue")
        daily.forEach { assertTrue(quota.enqueue(it)) }
        val served = List(10) {
            val work = assertNotNull(quota.acquire())
            quota.release(work, SyncResult.COMPLETE)
            work.lane
        }
        assertEquals(listOf(3, 7), served.indices.filter { served[it] == MailLane.HISTORICAL })

        val first = assertNotNull(quota.acquire())
        assertEquals(MailLane.HISTORICAL, first.lane)
        assertNull(quota.acquire(), "One of two workers stays free for daily scans")
        assertTrue(quota.enqueue(first.connection), "A daily scan can wait behind its own running search")
        assertNull(quota.acquire(), "One lease per connection")
        quota.release(first, SyncResult.PARTIAL)
        assertEquals(MailWork(first.connection, MailLane.DAILY), quota.acquire())
    }

    @Test
    fun `historical requests leave half of the quota and their failures do not pause daily scans`() {
        val clock = MailClock()
        val costs = MailMethod.entries.associateWith { if (it == MailMethod.BODY) 5 else 1 }
        val quota = MailboxQuota(clock, 10, 10, costs)
        val id = UUID.randomUUID()
        repeat(5) { assertTrue(quota.allow(id, MailMethod.SEARCH, MailLane.HISTORICAL)) }
        assertFalse(quota.allow(id, MailMethod.SEARCH, MailLane.HISTORICAL))
        repeat(5) { assertTrue(quota.allow(id, MailMethod.SEARCH)) }
        assertFalse(quota.allow(id, MailMethod.SEARCH))
        val tight = MailboxQuota(clock, 5, 5, costs)
        assertTrue(tight.allow(id, MailMethod.BODY, MailLane.HISTORICAL), "A full small bucket still admits one call")

        clock.second += 60
        fun fail(lane: MailLane) = repeat(5) { quota.release(MailWork(id, lane), SyncResult.BACKOFF) }
        fail(MailLane.HISTORICAL)
        assertFalse(quota.allow(id, MailMethod.SEARCH, MailLane.HISTORICAL))
        assertTrue(quota.allow(id, MailMethod.SEARCH))
        clock.second += 60
        assertTrue(quota.allow(id, MailMethod.SEARCH, MailLane.HISTORICAL))
        fail(MailLane.DAILY)
        assertFalse(quota.allow(id, MailMethod.SEARCH))
        assertFalse(quota.allow(id, MailMethod.SEARCH, MailLane.HISTORICAL))
    }

    @Test
    fun `cancelling one lane keeps the other lane queued or running`() {
        val quota = MailboxQuota(MailClock(), 10, 10, MailMethod.entries.associateWith { 1 })
        val id = UUID.randomUUID()
        assertTrue(quota.enqueue(id))
        assertTrue(quota.enqueue(id, MailLane.HISTORICAL))
        val daily = assertNotNull(quota.acquire())
        quota.cancel(id, MailLane.HISTORICAL)
        quota.release(daily, SyncResult.PARTIAL)
        assertEquals(daily, quota.acquire())
        quota.release(daily, SyncResult.COMPLETE)
        assertNull(quota.acquire())
        assertTrue(quota.enqueue(id, MailLane.HISTORICAL))
        val search = assertNotNull(quota.acquire())
        quota.cancel(id, MailLane.HISTORICAL)
        quota.release(search, SyncResult.PARTIAL)
        assertNull(quota.acquire())
    }
}
