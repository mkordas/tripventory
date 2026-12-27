package io.tripventory.imports.application.mailbox

import java.time.Clock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** Explicit construction only. No live adapter, Spring bean, callback, timer or API. */
internal class MailboxSync(
    private val store: MailboxStore,
    private val template: MailboxTemplate,
    private val clock: Clock,
    private val quota: MailboxQuota,
    private val intervalPageLimit: Int = 1000,
    /** Null in the initial release. Attachments also need the port capability and the owner's opt-in. */
    private val documents: BookingDocuments? = null,
    private val jitter: (Long) -> Long = { Random.nextLong(it) }
) {
    init { require(intervalPageLimit in 5..1000) }

    private val running = ConcurrentHashMap<UUID, MailboxPort>()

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
        running[owner.connection]?.let { runCatching { it.cancelOutstanding() } }
    }

    private fun stop(owner: MailboxOwner, erase: Boolean) {
        store.locked(owner) {
            if (erase) purge()
            else if (state.result != SyncResult.RECONNECT_REQUIRED) {
                state = state.copy(result = SyncResult.PAUSED, generation = state.generation + 1, lease = null)
            }
            true
        } ?: return
        running[owner.connection]?.let { runCatching { it.cancelOutstanding() } }
        quota.remove(owner.connection, forgetBudget = erase)
    }

    /** Dispatch one eligible queue entry. The resolver is local and must never perform provider I/O. */
    fun runNext(resolve: (UUID) -> Pair<MailboxOwner, MailboxPort>?): SyncResult {
        val id = quota.acquire() ?: return SyncResult.UNAVAILABLE
        var result = SyncResult.UNAVAILABLE
        try {
            val (owner, port) = resolve(id) ?: return result
            if (owner.connection == id) result = run(owner, port)
            return result
        } finally {
            quota.release(id, result)
        }
    }

    fun run(owner: MailboxOwner, port: MailboxPort): SyncResult {
        if (owner.connection != port.connection) return SyncResult.UNAVAILABLE
        val permit = store.locked(owner) { checkAvailable(owner) } ?: return SyncResult.UNAVAILABLE
        running[owner.connection] = port
        val run = Run(permit, port)
        return try {
            run.execute()
        } catch (_: LostLease) {
            SyncResult.UNAVAILABLE
        } catch (failure: MailFailure) {
            run.failed(failure)
        } catch (_: java.io.IOException) {
            run.failed(MailFailure.Temporary())
        } finally {
            running.remove(owner.connection, port)
            store.locked(owner) {
                if (state.lease == permit.lease) state = state.copy(lease = null)
            }
        }
    }

    private fun MailboxTransaction.checkAvailable(owner: MailboxOwner): MailPermit? {
        if (state.result !in active || state.lease != null || state.nextRun > now) return null
        val lease = UUID.randomUUID()
        state = state.copy(lease = lease, deadline = now + 120)
        return MailPermit(
            owner, state.generation, state.credentialVersion, lease, state.deadline
        )
    }

    private inner class Run(val permit: MailPermit, val port: MailboxPort) {
        private var pages = 5
        private var bodies = 50
        private var requests = 500
        private var attachments = 10
        private var progress = false
        private val deadline = permit.deadline
        private val owner = permit.owner

        private fun <T : Any> guarded(action: MailboxTransaction.() -> T): T = store.locked(owner) {
            if (state.lease != permit.lease || state.generation != permit.generation ||
                state.credentialVersion != permit.credentialVersion || state.result !in active ||
                now >= deadline || state.expires <= now
            ) throw LostLease()
            action()
        } ?: throw LostLease()

        private fun <T> request(method: MailMethod, call: () -> T): T {
            if (requests-- <= 0) throw Budget()
            if (!quota.allow(owner.connection, method)) throw MailFailure.Temporary()
            guarded {
                if (method == MailMethod.ATTACHMENT && state.attachments != BookingDocuments.CONSENT) throw LostLease()
                // A changing token or a cycle longer than the recent page history must also terminate.
                if (method == MailMethod.SEARCH || method == MailMethod.HISTORY) {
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
            val seen = guarded { seen(ids) }
            val records = mutableListOf<MailRecord>()
            try {
                for (id in ids - seen) {
                    val meta = request(MailMethod.METADATA) { port.metadata(id, window, deadline) } ?: continue
                    if (!template.eligible(meta, window)) continue
                    if (bodies == 0) throw Budget()
                    bodies--
                    val body = request(MailMethod.BODY) { port.inline(id, meta.revision, deadline) }
                    records.add(when {
                        body == null -> gone(id)
                        else -> {
                            val allowed = current(body.decoded) { state.attachments == BookingDocuments.CONSENT }
                            if (allowed && documents != null && port is AttachmentPort &&
                                documents.eligible(meta, body)
                            ) {
                                body.decoded.close()
                                attached(id, meta, documents, port)
                            } else MailRecord(id, template.extract(meta, body))
                        }
                    })
                    progress = true
                }
            } catch (e: Exception) {
                // Commit only terminal items. A lost lease also rejects this transaction.
                if (e !is LostLease && e !is MailFailure.Revoked) {
                    commit(scan, records, scan.copy(partialWitness = fingerprint))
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
            return commit(scan, records, next)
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
                current(stream) { Unit }
                documents.read(file.type, stream, meta)
            }
            return documents.combine(id, selection, reads)
        }

        private fun commit(scan: MailScan, records: List<MailRecord>, next: MailScan?): MailScan? {
            guarded {
                check(state.scan == scan)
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

        fun failed(failure: MailFailure): SyncResult = try {
            guarded {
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
                        val delay = maxOf(failure.retryAfterSeconds.coerceAtMost(Long.MAX_VALUE - now), (30L shl retries) + jitter(30))
                        state = state.copy(
                            result = if (retries >= 5) SyncResult.STALLED else SyncResult.BACKOFF,
                            nextRun = now + delay, retries = retries
                        )
                        state.result
                    }
                }
            }
        } catch (_: LostLease) {
            SyncResult.UNAVAILABLE
        }

        private fun validate(page: MailPage<*>, current: String?) {
            if (page.items.size > 100 || page.next?.let { it.isBlank() || it.length > 4096 || it == current } == true) {
                throw MailFailure.InvalidPage()
            }
        }
    }

    private class Budget : RuntimeException()
    private class LostLease : RuntimeException()

    private fun String.validWatermark(): String {
        if (!matches(Regex("[0-9]{1,40}"))) throw MailFailure.InvalidPage()
        return this
    }

    companion object {
        private val active = setOf(SyncResult.COMPLETE, SyncResult.PARTIAL, SyncResult.BACKOFF)
    }
}
