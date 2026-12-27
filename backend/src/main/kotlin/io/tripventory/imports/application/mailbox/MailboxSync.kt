package io.tripventory.imports.application.mailbox

import java.time.Clock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Explicit construction only. No live adapter, Spring bean, callback, timer or API.
 * [historyApproved] stays false outside the fake harness until TV-723 clears expanded history.
 * It is independent of any approval for the ongoing 90-day scan.
 */
internal class MailboxSync(
    private val store: MailboxStore,
    private val template: MailboxTemplate,
    private val clock: Clock,
    private val quota: MailboxQuota,
    private val intervalPageLimit: Int = 1000,
    /** Null in the initial release. Attachments also need the port capability and the owner's opt-in. */
    private val documents: BookingDocuments? = null,
    private val historyApproved: Boolean = false,
    private val jitter: (Long) -> Long = { Random.nextLong(it) }
) {
    init { require(intervalPageLimit in 5..1000) }

    private class Running(val port: MailboxPort, val lane: MailLane)

    private val running = ConcurrentHashMap<UUID, Running>()

    fun start(owner: MailboxOwner) = store.locked(owner) {
        if (state.result !in setOf(SyncResult.PAUSED, SyncResult.STALLED)) return@locked false
        val stale = state.lastComplete?.let { now - it >= 7 * DAY } == true
        state = state.copy(
            result = SyncResult.PARTIAL, generation = state.generation + 1, retries = 0,
            gap = stale || state.gap, checkpoint = if (stale) null else state.checkpoint,
            scan = if (stale) null else state.scan
        )
        true
    } ?: false

    fun pause(owner: MailboxOwner) = stop(owner, erase = false)
    fun disconnect(owner: MailboxOwner) = stop(owner, erase = true)

    /** Separate from the mailbox grant. Applies to messages checked from now on, with no wider scan. */
    fun allowAttachments(owner: MailboxOwner) = documents != null && store.locked(owner) {
        if (state.result == SyncResult.RECONNECT_REQUIRED || state.attachments == BookingDocuments.CONSENT) return@locked false
        state = state.copy(attachments = BookingDocuments.CONSENT)
        true
    } == true

    /** Ends in-flight work and erases unreviewed attachment results. Ordinary sync stays on. */
    fun withdrawAttachments(owner: MailboxOwner) {
        store.locked(owner) {
            if (state.attachments == null) return@locked null
            state = state.copy(attachments = null, generation = state.generation + 1, lease = null)
            eraseDocuments()
        } ?: return
        running[owner.connection]?.let { runCatching { it.port.cancelOutstanding() } }
    }

    private fun stop(owner: MailboxOwner, erase: Boolean) {
        store.locked(owner) {
            if (erase) purge()
            else if (state.result != SyncResult.RECONNECT_REQUIRED) {
                state = state.copy(result = SyncResult.PAUSED, generation = state.generation + 1, lease = null)
            }
            true
        } ?: return
        running[owner.connection]?.let { runCatching { it.port.cancelOutstanding() } }
        quota.remove(owner.connection, forgetBudget = erase)
    }

    /**
     * One explicit choice of range under the current scope-of-use text. It needs a started connection
     * and adds no provider scope. The previous search and its results must be removed first, so every
     * undecided historical result always belongs to a search that can still be withdrawn.
     */
    fun searchHistory(owner: MailboxOwner, range: HistoryRange, disclosure: Int): Boolean {
        if (!historyApproved || disclosure != HistoryScan.DISCLOSURE) return false
        return store.locked(owner) {
            if (state.result in stopped || state.history != null) return@locked false
            state = state.copy(history = HistoryScan.open(range, now))
            true
        } ?: false
    }

    fun history(owner: MailboxOwner): HistoryProgress? = store.locked(owner) {
        state.history?.let { HistoryProgress(it, state.result in stopped) }
    }

    fun pauseHistory(owner: MailboxOwner) = stopHistory(owner) { history ->
        if (history.result !in searching) return@stopHistory false
        state = state.copy(history = history.copy(result = SyncResult.PAUSED, touched = now))
        true
    }

    /** Continues a paused search, or tries again after a stall or a completed search with gaps. */
    fun resumeHistory(owner: MailboxOwner): Boolean = historyApproved && store.locked(owner) {
        if (state.result in stopped) return@locked false
        val history = state.history?.resume(now) ?: return@locked false
        state = state.copy(history = history)
        true
    } ?: false

    /** Also removes the results of a finished search. Daily results and dismissals stay. */
    fun cancelHistory(owner: MailboxOwner) = stopHistory(owner) {
        cancelHistory()
        true
    }

    private fun stopHistory(owner: MailboxOwner, change: MailboxTransaction.(HistoryScan) -> Boolean): Boolean {
        val stopped = store.locked(owner) {
            val history = state.history ?: return@locked false
            if (!change(history)) return@locked false
            if (state.leaseLane == MailLane.HISTORICAL) state = state.copy(lease = null)
            true
        } ?: false
        if (!stopped) return false
        running[owner.connection]?.takeIf { it.lane == MailLane.HISTORICAL }
            ?.let { runCatching { it.port.cancelOutstanding() } }
        quota.cancel(owner.connection, MailLane.HISTORICAL)
        return true
    }

    /** Dispatch one eligible queue entry. The resolver is local and must never perform provider I/O. */
    fun runNext(resolve: (UUID) -> Pair<MailboxOwner, MailboxPort>?): SyncResult {
        val work = quota.acquire() ?: return SyncResult.UNAVAILABLE
        var result = SyncResult.UNAVAILABLE
        try {
            val (owner, port) = resolve(work.connection) ?: return result
            if (owner.connection == work.connection) result = run(owner, port, work.lane)
            return result
        } finally {
            quota.release(work, result)
        }
    }

    fun run(owner: MailboxOwner, port: MailboxPort, lane: MailLane = MailLane.DAILY): SyncResult {
        if (owner.connection != port.connection) return SyncResult.UNAVAILABLE
        val permit = store.locked(owner) { checkAvailable(owner, lane) } ?: return SyncResult.UNAVAILABLE
        val active = Running(port, lane)
        running[owner.connection] = active
        val run = Run(permit, port)
        return try {
            if (lane == MailLane.DAILY) run.execute() else run.search()
        } catch (_: LostLease) {
            SyncResult.UNAVAILABLE
        } catch (failure: MailFailure) {
            run.failed(failure)
        } catch (_: java.io.IOException) {
            run.failed(MailFailure.Temporary())
        } finally {
            running.remove(owner.connection, active)
            store.locked(owner) {
                if (state.lease == permit.lease) state = state.copy(lease = null)
            }
        }
    }

    private fun MailboxTransaction.checkAvailable(owner: MailboxOwner, lane: MailLane): MailPermit? {
        if (state.lease != null || state.quietUntil > now || !runnable(lane, state.history?.id)) return null
        val nextRun = if (lane == MailLane.DAILY) state.nextRun else checkNotNull(state.history).nextRun
        if (nextRun > now) return null
        if (lane == MailLane.HISTORICAL) {
            val history = checkNotNull(state.history)
            val attempt = history.attempt(now)
            state = state.copy(history = attempt ?: history.copy(result = SyncResult.STALLED))
            if (attempt == null) return null
        }
        val lease = UUID.randomUUID()
        state = state.copy(lease = lease, leaseLane = lane, deadline = now + 120)
        return MailPermit(
            owner, state.generation, state.credentialVersion, lease, state.deadline, lane, state.history?.id
        )
    }

    /** A stalled or waiting daily scan does not stop a historical search, and the reverse. */
    private fun MailboxTransaction.runnable(lane: MailLane, search: UUID?): Boolean = when (lane) {
        MailLane.DAILY -> state.result in active
        MailLane.HISTORICAL -> historyApproved && state.result !in stopped &&
            state.history?.let { it.id == search && it.result in searching } == true
    }

    private inner class Run(val permit: MailPermit, val port: MailboxPort) {
        private var pages = 5
        private var bodies = 50
        private var requests = 500
        private var attachments = 10
        private var progress = false
        private var spent = false
        private val deadline = permit.deadline
        private val owner = permit.owner

        private fun <T : Any> guarded(action: MailboxTransaction.() -> T): T = store.locked(owner) {
            if (state.lease != permit.lease || state.generation != permit.generation ||
                state.credentialVersion != permit.credentialVersion || !runnable(permit.lane, permit.history) ||
                now >= deadline || state.expires <= now
            ) throw LostLease()
            action()
        } ?: throw LostLease()

        private fun <T> request(method: MailMethod, call: () -> T): T {
            if (requests-- <= 0) throw Budget()
            if (!quota.allow(owner.connection, method, permit.lane)) {
                if (permit.lane == MailLane.HISTORICAL) throw Yield()
                throw MailFailure.Temporary()
            }
            spent = true
            guarded {
                if (method == MailMethod.ATTACHMENT &&
                    (permit.lane != MailLane.DAILY || state.attachments != BookingDocuments.CONSENT)) throw LostLease()
                // A changing token or a cycle longer than the recent page history must also terminate.
                // Historical slices have their own page and pass limits.
                if (permit.lane == MailLane.DAILY && (method == MailMethod.SEARCH || method == MailMethod.HISTORY)) {
                    if (state.pagesAttempted >= intervalPageLimit) throw MailFailure.InvalidPage()
                    state = state.copy(pagesAttempted = state.pagesAttempted + 1)
                }
                Unit
            }
            return call()
        }

        fun execute(): SyncResult {
            try {
                var scan = guarded { state }.scan
                if (scan == null || (scan.phase == ScanPhase.CATCH_UP && scan.high == null)) {
                    scan = begin(scan)
                }
                while (pages > 0) {
                    if (scan == null) return SyncResult.COMPLETE
                    scan = if (scan.phase == ScanPhase.BASELINE) {
                        candidates(scan, null, null)
                    } else {
                        changes(scan)
                    }
                    if (scan?.phase == ScanPhase.CATCH_UP && scan.high == null) scan = begin(scan)
                }
                return if (scan == null) SyncResult.COMPLETE else SyncResult.PARTIAL
            } catch (_: Budget) {
                return SyncResult.PARTIAL
            }
        }

        private fun begin(baseline: MailScan?): MailScan {
            val watermark = request(MailMethod.PROFILE) { port.watermark(deadline) }.validWatermark()
            return guarded {
                val low = baseline?.low ?: state.checkpoint
                if (low != null && watermark.toBigInteger() < low.toBigInteger()) throw MailFailure.ExpiredHistory()
                val phase = when {
                    baseline != null -> ScanPhase.CATCH_UP
                    low == null -> ScanPhase.BASELINE
                    else -> ScanPhase.INCREMENTAL
                }
                val scan = MailScan(
                    now, now - 90 * DAY, now + 1, low ?: watermark, phase,
                    high = watermark.takeIf { low != null }
                )
                state = state.copy(
                    scan = scan, result = SyncResult.PARTIAL,
                    pagesAttempted = if (baseline == null) 0 else state.pagesAttempted
                )
                scan
            }
        }

        private fun changes(scan: MailScan): MailScan? {
            pages--
            val page = request(MailMethod.HISTORY) { port.history(scan.low, scan.historyPage, 100, deadline) }
            validate(page, scan.historyPage)
            val fingerprint = guarded {
                witness(page.items.flatMap { listOf(it.watermark, it.id, it.event.name) })
            }
            if ((scan.historyWitness != null && scan.historyWitness != fingerprint) ||
                (page.next != null && page.items.isNotEmpty() && fingerprint in scan.recentHistory) ||
                (page.items.isEmpty() && scan.emptyHistory >= 8)
            ) throw MailFailure.InvalidPage()
            val upper = checkNotNull(scan.high).toBigInteger()
            var last = scan.lastEvent.toBigInteger()
            val ids = mutableSetOf<String>()
            var future = false
            for (event in page.items) {
                val number = event.watermark.validWatermark().toBigInteger()
                if (number < last || number <= scan.low.toBigInteger()) throw MailFailure.InvalidPage()
                last = number
                if (number > upper) {
                    future = true
                } else if (event.event == MailEvent.DELETED) {
                    ids.remove(event.id)
                } else {
                    ids.add(event.id)
                }
            }
            val next = page.next?.takeUnless { future }?.let {
                scan.copy(
                    historyPage = it, searchPage = null, sliceStart = scan.from, lastEvent = last.toString(),
                    historyWitness = null, partialWitness = null, recentPages = emptyList(), emptySearch = 0,
                    recentHistory = (scan.recentHistory + fingerprint).takeLast(8),
                    emptyHistory = if (page.items.isEmpty()) scan.emptyHistory + 1 else 0
                )
            }
            if (ids.isEmpty()) return commit(scan, emptyList(), next)
            // Never persist history IDs. A changed page invalidates a resumed intersection.
            guarded { state = state.copy(scan = scan.copy(historyWitness = fingerprint)) }
            while (true) {
                if (pages <= 0) throw Budget()
                val result = candidates(guarded { checkNotNull(state.scan) }, ids, next)
                if (result == null || result.historyPage != scan.historyPage) return result
            }
        }

        private fun candidates(scan: MailScan, history: Set<String>?, afterHistory: MailScan?): MailScan? {
            pages--
            val window = scan.window()
            val page = request(MailMethod.SEARCH) { port.search(window, scan.searchPage, 100, deadline) }
            validate(page, scan.searchPage)
            // A repeated page with another continuation can cycle. A final page can
            // legitimately overlap its predecessor and still ends the scan after dedup.
            val fingerprint = guarded { witness(page.items) }
            if ((page.next != null && page.items.isNotEmpty() && fingerprint in scan.recentPages) ||
                (page.items.isEmpty() && scan.emptySearch >= 8) ||
                (scan.partialWitness != null && scan.partialWitness != fingerprint)
            ) throw MailFailure.InvalidPage()
            val ids = page.items.filterTo(linkedSetOf()) { history == null || it in history }
            val (seen, historical) = guarded { seen(ids).let { it to historical(it) } }
            val records = mutableListOf<MailRecord>()
            val shared = mutableSetOf<String>()
            try {
                // Mail inside this window must survive cancellation of a historical search that found it first.
                for (id in historical) {
                    val meta = request(MailMethod.METADATA) { port.metadata(id, window, deadline) } ?: continue
                    if (template.eligible(meta, window)) shared.add(id)
                }
                fetch(ids - seen, window, records)
            } catch (e: Exception) {
                // Commit only terminal items. A lost lease also rejects this transaction.
                if (e !is LostLease && e !is MailFailure.Revoked) {
                    commit(scan, records, scan.copy(partialWitness = fingerprint), shared)
                }
                throw e
            }
            val next = when {
                page.next != null -> scan.copy(
                    searchPage = page.next, partialWitness = null, recentPages = (scan.recentPages + fingerprint).takeLast(8),
                    emptySearch = if (page.items.isEmpty()) scan.emptySearch + 1 else 0
                )
                window.until < scan.until -> scan.copy(
                    sliceStart = window.until, searchPage = null, partialWitness = null, recentPages = emptyList(), emptySearch = 0
                )
                history == null -> scan.copy(phase = ScanPhase.CATCH_UP, searchPage = null)
                else -> afterHistory
            }
            return commit(scan, records, next, shared, advance = true)
        }

        private fun gone(id: String) = MailRecord(id, MailExtraction(MailOutcome.GONE))

        /**
         * The owner or lease can disappear during a fetch. Discard a late stream without
         * parsing it and never hold the row lock while reading.
         */
        private fun <T : Any> current(stream: java.io.InputStream, check: MailboxTransaction.() -> T): T = try {
            guarded(check)
        } catch (failure: Exception) {
            stream.use { throw failure }
        }

        private fun attached(id: String, meta: MailMetadata, documents: BookingDocuments, port: AttachmentPort): MailRecord {
            val parts = request(MailMethod.ATTACHMENT) { port.parts(id, meta.revision, deadline) } ?: return gone(id)
            val selection = documents.select(parts)
            if (selection.files.size > attachments) throw Budget()
            val reads = selection.files.map { file ->
                if (clock.instant().epochSecond + BookingDocuments.FILE_SECONDS > deadline) {
                    // Stop while finished messages can still be committed. If this run got nothing else done,
                    // the next one would end here too, so the remaining files count as unread instead.
                    if (progress) throw Budget()
                    return@map DocumentRead(MailOutcome.DOCUMENT_TIMEOUT)
                }
                attachments--
                val stream = request(MailMethod.ATTACHMENT) {
                    port.open(id, meta.revision, file.part, file.type.limit, deadline)
                } ?: return gone(id)
                current(stream) {
                    if (state.attachments != BookingDocuments.CONSENT) throw LostLease()
                    Unit
                }
                documents.read(file.type, stream, meta)
            }
            return documents.combine(id, selection, reads)
        }

        private fun fetch(
            ids: Set<String>, window: ReceiptWindow, records: MutableList<MailRecord>, before: (String) -> Unit = {}
        ) {
            for (id in ids) {
                before(id)
                val meta = request(MailMethod.METADATA) { port.metadata(id, window, deadline) } ?: continue
                if (!template.eligible(meta, window)) continue
                if (bodies == 0) throw Budget()
                bodies--
                // Consent is sampled before requesting the body. An opt-in during that
                // request cannot reopen the message already being checked.
                val attachmentApproved = guarded {
                    permit.lane == MailLane.DAILY && state.attachments == BookingDocuments.CONSENT
                }
                val body = request(MailMethod.BODY) { port.inline(id, meta.revision, deadline) }
                records.add(when {
                    body == null -> gone(id)
                    else -> {
                        val allowed = current(body.decoded) {
                            attachmentApproved && state.attachments == BookingDocuments.CONSENT
                        }
                        if (allowed && documents != null && port is AttachmentPort && documents.eligible(meta, body)) {
                            body.decoded.close()
                            attached(id, meta, documents, port)
                        } else MailRecord(id, template.extract(meta, body))
                    }
                })
                progress = true
            }
        }

        private fun commit(
            scan: MailScan, records: List<MailRecord>, next: MailScan?,
            shared: Set<String> = emptySet(), advance: Boolean = false
        ): MailScan? {
            guarded {
                check(state.scan == scan)
                // Cancelling the search removed a receipt this page relied on. Roll back and replay the page.
                if (!adopt(shared) && advance) throw Budget()
                records.forEach { record(it) }
                if (clock.instant().epochSecond >= deadline) throw LostLease()
                state = if (next != null) state.copy(scan = next, result = SyncResult.PARTIAL)
                else state.copy(
                    checkpoint = checkNotNull(scan.high), scan = null, retries = 0, pagesAttempted = 0,
                    lastComplete = now, expires = now + 30 * DAY, result = SyncResult.COMPLETE,
                    nextRun = now + DAY + jitter(3600)
                )
            }
            progress = true
            return next
        }

        /** Same bounded run as a daily scan, over one frozen slice at a time. Never touches daily progress. */
        fun search(): SyncResult = try {
            var scan: HistoryScan
            do scan = slice(guarded { checkNotNull(state.history) }) while (pages > 0 && scan.unfinished())
            scan.result
        } catch (_: Budget) {
            SyncResult.PARTIAL
        } catch (_: Yield) {
            // Daily scans keep the remaining quota. Waiting for a refill is not a failed attempt.
            // Paying for the same requests again without advancing is one.
            guarded {
                val scan = checkNotNull(state.history)
                state = state.copy(
                    history = scan.copy(
                        result = SyncResult.WAITING, nextRun = maxOf(scan.nextRun, now + 60),
                        idle = if (spent) scan.idle else maxOf(0, scan.idle - 1)
                    )
                )
                SyncResult.WAITING
            }
        }

        private fun slice(scan: HistoryScan): HistoryScan {
            pages--
            val window = scan.window()
            val cursor = scan.cursor ?: HistoryCursor(guarded { now })
            if (cursor.pages >= HistoryScan.SLICE_PAGES) throw MailFailure.InvalidPage()
            val page = request(MailMethod.SEARCH) { port.search(window, cursor.page, 100, deadline) }
            validate(page, cursor.page)
            val listing = guarded { witness(page.items) }
            val ids = page.items.distinct()
            val skip = if (cursor.listing == listing) cursor.done else 0
            val rest = ids.drop(skip).toCollection(linkedSetOf())
            val unseen = rest - guarded { seen(rest) }
            val records = mutableListOf<MailRecord>()
            var open: String? = null
            try {
                fetch(unseen, window, records) {
                    open = it
                    // Leave time to save this run's work before the lease ends.
                    if (clock.instant().epochSecond >= deadline - SAVE_MARGIN) throw Budget()
                }
            } catch (e: Exception) {
                if (e !is LostLease && e !is MailFailure.Revoked) {
                    val done = open?.let { ids.indexOf(it) } ?: skip
                    // A listing that keeps changing is not progress, or it could restart forever.
                    val moved = done > skip && (cursor.listing == null || cursor.listing == listing)
                    record(scan, records, moved) { copy(cursor = cursor.copy(done = done, listing = listing)) }
                }
                throw e
            }
            val chain = guarded { witness(listOfNotNull(cursor.chain) + page.items) }
            return when {
                page.next != null -> record(scan, records) {
                    copy(
                        cursor = cursor.copy(
                            page = page.next, pages = cursor.pages + 1, chain = chain, done = 0, listing = null
                        )
                    )
                }
                cursor.page == null || chain == cursor.previousPass -> record(scan, records) { settle(complete = true, it) }
                cursor.pass >= HistoryScan.MAX_PASSES -> {
                    record(scan, records) { this }
                    throw MailFailure.InvalidPage()
                }
                else -> record(scan, records) {
                    copy(cursor = HistoryCursor(cursor.issued, pass = cursor.pass + 1, previousPass = chain))
                }
            }
        }

        private fun record(
            scan: HistoryScan, records: List<MailRecord>, moved: Boolean = true,
            next: HistoryScan.(now: Long) -> HistoryScan
        ): HistoryScan = guarded {
            // Cleanup may have dropped an expired continuation since the page was requested.
            if (state.history != scan) throw LostLease()
            records.forEach { record(it, scan.id) }
            if (clock.instant().epochSecond >= deadline) throw LostLease()
            val position = scan.next(now).let { if (moved || records.isNotEmpty()) it.advanced(now) else it }
            val updated = if (position.result in searching) position.copy(result = SyncResult.PARTIAL) else position
            state = state.copy(history = updated)
            progress = true
            updated
        }

        fun failed(failure: MailFailure): SyncResult = try {
            guarded {
                if (failure is MailFailure.Temporary && failure.retryAfterSeconds > 0) {
                    state = state.copy(quietUntil = maxOf(state.quietUntil, now + failure.floor(now)))
                }
                if (permit.lane == MailLane.HISTORICAL && failure !is MailFailure.Revoked) {
                    return@guarded searchFailed(failure)
                }
                when (failure) {
                    is MailFailure.Revoked -> {
                        purge()
                        quota.remove(owner.connection, forgetBudget = true)
                        SyncResult.RECONNECT_REQUIRED
                    }
                    is MailFailure.ExpiredHistory -> {
                        state = state.copy(
                            checkpoint = null, scan = null, gap = true,
                            result = if (state.retries >= 4) SyncResult.STALLED else SyncResult.PARTIAL,
                            retries = state.retries + 1
                        )
                        state.result
                    }
                    is MailFailure.InvalidPage -> {
                        val scan = state.scan
                        state = if (scan == null || scan.restarts >= 3) {
                            state.copy(result = SyncResult.STALLED, gap = true)
                        } else state.copy(
                            result = SyncResult.PARTIAL, gap = true, pagesAttempted = 0, scan = scan.copy(
                                searchPage = null, historyPage = null, lastEvent = scan.low,
                                partialWitness = null, historyWitness = null, recentPages = emptyList(),
                                recentHistory = emptyList(), emptyHistory = 0, emptySearch = 0,
                                sliceStart = scan.from, width = maxOf(1, scan.width / 2), restarts = scan.restarts + 1
                            )
                        )
                        state.result
                    }
                    is MailFailure.Temporary -> {
                        val retries = state.retries + 1
                        state = state.copy(
                            result = if (retries >= 5) SyncResult.STALLED else SyncResult.BACKOFF,
                            nextRun = now + delay(failure, retries, now), retries = retries
                        )
                        state.result
                    }
                }
            }
        } catch (_: LostLease) {
            SyncResult.UNAVAILABLE
        }

        private fun MailboxTransaction.searchFailed(failure: MailFailure): SyncResult {
            val scan = checkNotNull(state.history)
            val next = if (failure is MailFailure.Temporary) {
                val retries = scan.retries + 1
                scan.copy(
                    result = if (retries >= 5) SyncResult.STALLED else SyncResult.BACKOFF,
                    nextRun = now + delay(failure, retries, now), retries = retries
                )
            } else scan.split(now)
            state = state.copy(history = next)
            return next.result
        }

        private fun MailFailure.Temporary.floor(now: Long) = retryAfterSeconds.coerceAtMost(Long.MAX_VALUE - now)

        private fun delay(failure: MailFailure.Temporary, retries: Int, now: Long) =
            maxOf(failure.floor(now), (30L shl retries) + jitter(30))

        private fun validate(page: MailPage<*>, current: String?) {
            if (page.items.size > 100 || page.next?.let { it.isBlank() || it.length > 4096 || it == current } == true ||
                page.items.any { item ->
                    // Keep the derived attachment-leg ID namespace unreachable by provider IDs.
                    when (item) {
                        is String -> '\u0000' in item
                        is MailChange -> '\u0000' in item.id
                        else -> false
                    }
                }
            ) {
                throw MailFailure.InvalidPage()
            }
        }
    }

    private class Budget : RuntimeException()
    private class Yield : RuntimeException()
    private class LostLease : RuntimeException()

    private fun String.validWatermark(): String {
        if (!matches(Regex("[0-9]{1,40}"))) throw MailFailure.InvalidPage()
        return this
    }

    companion object {
        // Half of the lease. One slow message started before it can still be saved.
        private const val SAVE_MARGIN = 60L
        private val active = setOf(SyncResult.COMPLETE, SyncResult.PARTIAL, SyncResult.BACKOFF)
        private val searching = setOf(SyncResult.PARTIAL, SyncResult.BACKOFF, SyncResult.WAITING)
        private val stopped = setOf(SyncResult.PAUSED, SyncResult.RECONNECT_REQUIRED)
    }
}
