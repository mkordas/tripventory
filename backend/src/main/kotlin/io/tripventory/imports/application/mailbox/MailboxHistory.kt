package io.tripventory.imports.application.mailbox

import java.util.UUID

/** Each choice is its own opt-in beside the ongoing 90-day scan. Consent never widens by itself. */
internal enum class HistoryRange(private val days: Long?) {
    YEAR(365), FIVE_YEARS(1826), ALL_AVAILABLE(null);

    fun from(until: Long) = days?.let { until - it * DAY } ?: 1L
}

/** Receipt time only, half-open. It says nothing about when, or whether, anyone travelled. */
internal data class ReceiptSpan(val from: Long, val until: Long)

/**
 * Position inside one slice. One listing page is a consistent answer. Several pages are not a
 * snapshot, so they count only once a second pass lists the same messages.
 */
internal data class HistoryCursor(
    val issued: Long,
    val page: String? = null,
    val pages: Int = 0,
    val pass: Int = 1,
    val chain: String? = null,
    val previousPass: String? = null,
    // A run can end inside a page. The same listing continues after its first [done] messages.
    val done: Int = 0,
    val listing: String? = null
)

/** Frozen, separately approved receipt range. Newest slices first; every part is pending, covered or a gap. */
internal data class HistoryScan(
    val id: UUID,
    val range: HistoryRange,
    val disclosure: Int,
    val approved: Long,
    val until: Long,
    val touched: Long,
    val pending: List<ReceiptSpan>,
    val covered: List<ReceiptSpan> = emptyList(),
    val gaps: List<ReceiptSpan> = emptyList(),
    val version: Int = MailboxTemplate.VERSION,
    val cursor: HistoryCursor? = null,
    val splits: Int = 0,
    val failures: Int = 0,
    val result: SyncResult = SyncResult.PARTIAL,
    val retries: Int = 0,
    val nextRun: Long = 0,
    // Consecutive runs that advanced nothing. Counted when a run starts, so a lost run counts too.
    val idle: Int = 0
) {
    fun window(): ReceiptWindow {
        val slice = slice()
        val width = maxOf(1, (slice.until - slice.from) shr splits)
        val head = pending.first()
        return ReceiptWindow(maxOf(head.from, slice.from, head.until - width), head.until, version)
    }

    /** Boundaries depend only on the frozen upper bound, never on what a page returned. */
    private fun slice(): ReceiptSpan {
        val upper = pending.first().until
        if (upper <= ARCHIVE) return ReceiptSpan(1, minOf(until, ARCHIVE))
        val end = until - (until - upper) / SLICE * SLICE
        return ReceiptSpan(maxOf(end - SLICE, ARCHIVE), end)
    }

    /** Closes the current window as covered, or as a visible gap, and moves to older mail. */
    fun settle(complete: Boolean, now: Long): HistoryScan {
        val window = window()
        val done = ReceiptSpan(window.from, window.until)
        val head = pending.first()
        val rest = pending.drop(1)
        val next = if (window.from > head.from) listOf(head.copy(until = window.from)) + rest else rest
        val misses = if (complete) 0 else failures + 1
        return copy(
            pending = next, cursor = null, retries = 0, touched = now, failures = misses, idle = 0, nextRun = 0,
            splits = if (window.from <= slice().from || window.from == head.from) 0 else splits,
            covered = if (complete) join(covered, done) else covered,
            gaps = if (complete) gaps else join(gaps, done),
            result = when {
                next.isEmpty() -> SyncResult.COMPLETE
                misses >= MAX_FAILURES -> SyncResult.STALLED
                else -> SyncResult.PARTIAL
            }
        )
    }

    /** A smaller window can fit one page. After bounded attempts, admit the gap and continue. */
    fun split(now: Long): HistoryScan =
        if (splits < MAX_SPLITS) copy(cursor = null, splits = splits + 1, idle = 0, nextRun = 0, result = SyncResult.PARTIAL)
        else settle(complete = false, now)

    /** Page tokens are short-lived. A running search that outlives one needs a smaller window. */
    fun expireCursor(now: Long, connectionStopped: Boolean): HistoryScan =
        if (connectionStopped || result == SyncResult.PAUSED || result == SyncResult.STALLED) copy(cursor = null)
        else split(now)

    /** Waits longer after each run without progress. Null once the search must stop and say so. */
    fun attempt(now: Long): HistoryScan? =
        if (idle >= MAX_IDLE) null
        else copy(idle = idle + 1, nextRun = if (idle == 0) 0 else now + (60L shl minOf(idle, 6)))

    fun advanced(now: Long) = copy(idle = 0, nextRun = 0, touched = now)

    /** Older mail goes first after a stall. Gaps are tried again last and stay uncovered until then. */
    fun resume(now: Long): HistoryScan? = when {
        // Reopening a finished search under changed terms would only erase its results.
        outdated() -> null
        result == SyncResult.PAUSED ->
            copy(result = SyncResult.PARTIAL, retries = 0, idle = 0, nextRun = 0, touched = now)
        result == SyncResult.STALLED || (result == SyncResult.COMPLETE && gaps.isNotEmpty()) -> copy(
            result = SyncResult.PARTIAL, pending = pending + gaps, gaps = emptyList(), cursor = null,
            splits = 0, failures = 0, retries = 0, idle = 0, nextRun = 0, touched = now
        )
        else -> null
    }

    fun unfinished() = result != SyncResult.COMPLETE

    /** Consent without progress for 30 days ends. A changed template or disclosure needs a new opt-in. */
    fun lapsed(now: Long) = unfinished() && (touched + 30 * DAY <= now || outdated())

    private fun outdated() = version != MailboxTemplate.VERSION || disclosure != DISCLOSURE

    companion object {
        /** Version of the scope-of-use text a person accepts for a historical search. */
        const val DISCLOSURE = 1
        const val SLICE = 30 * DAY
        const val SLICE_PAGES = 20
        const val MAX_PASSES = 3
        // With the growing waits, about a day.
        const val MAX_IDLE = 24
        private const val MAX_SPLITS = 3
        private const val MAX_FAILURES = 24
        // 2004-04-01. Older receipt times come only from imported mail and share one open slice.
        const val ARCHIVE = 1_080_777_600L

        fun open(range: HistoryRange, now: Long): HistoryScan {
            val until = now + 1
            return HistoryScan(
                UUID.randomUUID(), range, DISCLOSURE, now, until, now, listOf(ReceiptSpan(range.from(until), until))
            )
        }

        private fun join(spans: List<ReceiptSpan>, added: ReceiptSpan): List<ReceiptSpan> =
            (spans + added).sortedByDescending { it.until }.fold(emptyList()) { merged, span ->
                val last = merged.lastOrNull()
                if (last != null && span.until >= last.from) merged.dropLast(1) + last.copy(from = span.from)
                else merged + span
            }
    }
}

/**
 * Sanitized status. Ranges only: result-size estimates and percentages would be guesses.
 * Covered means supported notices still in the mailbox were checked, not a complete travel log.
 */
internal class HistoryProgress(scan: HistoryScan, connectionStopped: Boolean) {
    val range = scan.range
    val result = if (connectionStopped && scan.unfinished()) SyncResult.PAUSED else scan.result
    val covered = scan.covered
    val gaps = scan.gaps
    val unchecked = scan.pending
}
