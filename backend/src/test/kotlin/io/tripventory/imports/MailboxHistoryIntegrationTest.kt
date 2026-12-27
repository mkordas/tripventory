package io.tripventory.imports

import io.tripventory.backend.TripventoryApplication
import io.tripventory.imports.application.mailbox.*
import io.tripventory.imports.infrastructure.jdbc.JdbcMailboxStore
import io.tripventory.imports.infrastructure.jdbc.MailboxKey
import io.tripventory.imports.infrastructure.jdbc.MailboxKeys
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlin.test.*

/** TV-721. Synthetic mailbox only. A year of receipts is served by receipt time, newest first. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], properties = ["tripventory.local.demo-data.enabled=false"])
@ActiveProfiles("local")
class MailboxHistoryIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transaction: TransactionTemplate
    private val clock = MailClock()
    private val user = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val airports = mapOf("AAA" to UUID.randomUUID(), "BBB" to UUID.randomUUID())
    private val keys = KeyGenerator.getInstance("HmacSHA256").let {
        MailboxKeys(
            KeyGenerator.getInstance("AES").generateKey(),
            MailboxKey(1, it.generateKey(), it.generateKey(), it.generateKey())
        )
    }
    private var quota = MailboxQuota(clock, 100_000, 100_000, MailMethod.entries.associateWith { 1 })
    private lateinit var store: JdbcMailboxStore
    private lateinit var owner: MailboxOwner
    private lateinit var port: SyntheticMailbox
    private lateinit var sync: MailboxSync

    /** Message id to receipt time and body. */
    private val mail = linkedMapOf<String, Pair<Long, String>>()

    private fun worker(approved: Boolean = true, documentsApproved: Boolean = false) {
        store = JdbcMailboxStore(jdbc, transaction, keys, clock)
        val template = MailboxTemplate { code, _ -> airports[code] }
        sync = MailboxSync(
            store, template, clock, quota, historyApproved = approved,
            documents = if (documentsApproved) BookingDocuments(template) else null
        ) { 0L }
    }

    private fun arrive(id: String, daysAgo: Long, body: String = booking(id)) {
        mail[id] = (clock.second - daysAgo * DAY) to body
    }

    private fun booking(id: String) = BOOKING.replace("ABC123", "S" + id.hashCode().toUInt().toString(36).uppercase().padStart(5, '0').takeLast(5))

    private fun list(window: ReceiptWindow, token: String?, size: Int = 100): MailPage<String> {
        val ids = mail.filterValues { it.first in window.from until window.until }.entries
            .sortedByDescending { it.value.first }.map { it.key }
        val start = token?.toInt() ?: 0
        return MailPage(ids.drop(start).take(size), (start + size).takeIf { it < ids.size }?.toString())
    }

    @BeforeEach
    fun prepare() {
        for (id in listOf(user, other)) jdbc.update("INSERT INTO app_user(id) VALUES (?)", id)
        for ((code, id) in airports) jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?)", id, code
        )
        worker()
        owner = requireNotNull(store.register(user, 1))
        port = SyntheticMailbox(owner.connection, clock)
        port.listed = { window, token -> list(window, token) }
        port.headers = { id -> mail[id]?.let { metadata(it.first) } }
        port.payload = { id -> mail[id]?.let { inline(it.second) } }
    }

    @AfterEach
    fun remove() {
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?)", user, other)
        for (id in airports.values) jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
    }

    private fun daily() = sync.run(owner, port)
    private fun search() = sync.run(owner, port, MailLane.HISTORICAL)
    private fun approve(range: HistoryRange = HistoryRange.YEAR) =
        sync.searchHistory(owner, range, HistoryScan.DISCLOSURE)
    private fun state() = assertNotNull(store.locked(owner) { state })
    private fun progress() = assertNotNull(sync.history(owner))
    private fun reviews() = store.locked(owner) { review() }.orEmpty()
    private fun stored(ids: Set<String>) = store.locked(owner) { seen(ids) }.orEmpty()
    private fun finish(limit: Int = 40): SyncResult {
        repeat(limit) { search().let { if (it != SyncResult.PARTIAL) return it } }
        fail("The search made no bounded progress: ${progress().result}")
    }

    @Test
    fun `provider IDs cannot collide with the derived attachment receipt namespace`() {
        worker(documentsApproved = true)
        assertTrue(sync.start(owner))
        assertTrue(sync.allowAttachments(owner))
        assertTrue(approve())
        port.listed = { _, _ -> MailPage(listOf("message\u00001")) }
        val attachments = SyntheticAttachments(port)
        sync.run(owner, attachments, MailLane.HISTORICAL)
        assertTrue(port.checked.isEmpty() && port.fetched.isEmpty() && attachments.opened.isEmpty())
        assertTrue(reviews().isEmpty())
        sync.run(owner, attachments)
        assertTrue(port.checked.isEmpty() && port.fetched.isEmpty() && attachments.opened.isEmpty())
        assertTrue(reviews().isEmpty())
    }

    @Test
    fun `historical consent alone leaves attachments closed even after later attachment opt in`() {
        worker(documentsApproved = true)
        assertTrue(sync.start(owner))
        arrive("old", 10)
        port.payload = { id -> mail[id]?.let { inline("", attached = true) } }
        val bytes = calendar(event(), secondEvent)
        val attachments = SyntheticAttachments(port).apply { files = { mapOf(part("P", bytes.size) to bytes) } }
        assertTrue(approve())
        var result = SyncResult.PARTIAL
        repeat(40) {
            if (result == SyncResult.PARTIAL) result = sync.run(owner, attachments, MailLane.HISTORICAL)
        }
        assertEquals(SyncResult.COMPLETE, result)
        assertEquals(setOf("old"), stored(setOf("old")))
        assertTrue(attachments.listed.isEmpty() && attachments.opened.isEmpty())
        assertTrue(sync.allowAttachments(owner))
        assertEquals(SyncResult.COMPLETE, sync.run(owner, attachments))
        assertTrue(attachments.listed.isEmpty() && attachments.opened.isEmpty())
        assertTrue(reviews().isEmpty())
    }

    @Test
    fun `both opt ins still keep historical attachments closed while daily newly checked mail opens them`() {
        worker(documentsApproved = true)
        assertTrue(sync.start(owner))
        assertTrue(sync.allowAttachments(owner))
        arrive("shared", 10)
        arrive("old", 200)
        port.payload = { id -> mail[id]?.let { inline("", attached = true) } }
        val bytes = calendar(event(), secondEvent)
        val attachments = SyntheticAttachments(port).apply { files = { mapOf(part("P", bytes.size) to bytes) } }
        fun finishAttachments(): SyncResult {
            repeat(40) {
                val result = sync.run(owner, attachments, MailLane.HISTORICAL)
                if (result != SyncResult.PARTIAL) return result
            }
            fail("Historical scan did not finish")
        }
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finishAttachments())
        assertEquals(setOf("old", "shared"), stored(setOf("old", "shared")))
        assertTrue(port.fetched.containsAll(listOf("old", "shared")))
        assertTrue(attachments.listed.isEmpty() && attachments.opened.isEmpty())
        assertTrue(reviews().isEmpty())

        // This mail was not already checked by either lane. Daily may open it.
        arrive("daily-new", 1)
        assertEquals(SyncResult.COMPLETE, sync.run(owner, attachments))
        assertEquals(listOf("daily-new"), attachments.listed)
        assertEquals(1, attachments.opened.size)
        assertEquals(2, reviews().size)
        assertTrue(reviews().all { !it.historical && it.suggestion.attachment })
        val opened = attachments.opened.toList()
        assertTrue(sync.cancelHistory(owner))
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finishAttachments())
        assertEquals(listOf("daily-new"), attachments.listed)
        assertEquals(opened, attachments.opened)
        assertEquals(2, reviews().size)
        assertTrue(reviews().none { it.historical })
        sync.withdrawAttachments(owner)
        assertTrue(reviews().isEmpty())
        assertNull(state().attachments)
        assertTrue(sync.cancelHistory(owner))
        assertTrue(sync.allowAttachments(owner))
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finishAttachments())
        assertEquals(opened, attachments.opened)
        assertTrue(reviews().isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `legacy attachment receipts adopt together and consent withdrawal never reopens dismissed messages`() {
        worker(approved = false, documentsApproved = true)
        assertTrue(sync.start(owner))
        assertTrue(sync.allowAttachments(owner))
        assertFalse(approve())
        val bytes = calendar(event(), secondEvent)
        val attachments = SyntheticAttachments(port).apply { files = { mapOf(part("P", bytes.size) to bytes) } }
        assertEquals(SyncResult.UNAVAILABLE, sync.run(owner, attachments, MailLane.HISTORICAL))
        assertTrue(attachments.opened.isEmpty())
        worker(documentsApproved = true)
        arrive("shared", 10)
        arrive("old", 200)
        port.payload = { id -> mail[id]?.let { inline("", attached = true) } }
        fun finishAttachments(): SyncResult {
            repeat(40) {
                val result = sync.run(owner, attachments, MailLane.HISTORICAL)
                if (result != SyncResult.PARTIAL) return result
            }
            fail("Historical attachment scan did not finish")
        }
        assertTrue(approve())
        // Simulate already-stored receipts from an earlier experimental version,
        // not permission to read attachments on the historical lane. Parse the
        // real synthetic calendar through its normal qualified reader and seed
        // its complete root + derived legs at the storage boundary.
        val documents = BookingDocuments(MailboxTemplate { code, _ -> airports[code] })
        for (id in listOf("old", "shared")) {
            val selection = documents.select(listOf(part("P", bytes.size)))
            val read = documents.read(DocumentType.CALENDAR, bytes.inputStream(), metadata(mail.getValue(id).first))
            assertEquals(MailOutcome.DOCUMENT_PROPOSED, read.outcome)
            assertEquals(2, read.notices.size)
            val attachmentRecord = documents.combine(id, selection, listOf(read))
            store.locked(owner) { record(attachmentRecord, checkNotNull(state.history).id) }
        }
        assertEquals(SyncResult.COMPLETE, finishAttachments())
        assertEquals(4, reviews().size)
        assertTrue(reviews().all { it.historical && it.suggestion.attachment })
        assertTrue(attachments.listed.isEmpty() && attachments.opened.isEmpty())
        val opened = attachments.opened.toList()
        assertEquals(SyncResult.COMPLETE, sync.run(owner, attachments))
        assertEquals(opened, attachments.opened, "Daily adoption must never reopen a historic attachment")
        assertEquals(2, reviews().count { !it.historical })
        assertEquals(2, reviews().count { it.historical })
        val dismissed = reviews().single { it.historical && it.suggestion.leg?.number == "AB124" }
        assertTrue(store.locked(owner) { dismiss(dismissed.id) } == true)
        assertTrue(sync.cancelHistory(owner))
        assertEquals(2, reviews().size)
        assertTrue(reviews().none { it.historical })
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finishAttachments())
        assertEquals(opened, attachments.opened, "A dismissed child must prevent reopening a cancelled root")
        assertEquals(2, reviews().size)
        sync.withdrawAttachments(owner)
        assertTrue(reviews().isEmpty())
        assertNull(state().attachments)
        assertEquals(0, jdbc.queryForObject(
            """SELECT count(*) FROM mailbox_receipt WHERE connection_id = ?
               AND (suggestion IS NOT NULL OR booking_digest IS NOT NULL OR segment_digest IS NOT NULL)""",
            Int::class.java, owner.connection
        ))
        assertTrue(sync.cancelHistory(owner))
        assertTrue(sync.allowAttachments(owner))
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finishAttachments())
        assertEquals(opened, attachments.opened, "Re-opt-in must not replay withdrawn or dismissed attachment data")
        assertTrue(reviews().isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `history needs its own approval gate current disclosure and a started connection`() {
        assertFalse(approve(), "A paused connection cannot be expanded")
        assertTrue(sync.start(owner))
        assertFalse(sync.searchHistory(owner, HistoryRange.YEAR, HistoryScan.DISCLOSURE + 1))
        assertFalse(approve(MailboxOwner(other, owner.connection)))
        assertNull(sync.history(owner))
        assertEquals(SyncResult.UNAVAILABLE, search())

        worker(approved = false)
        assertFalse(approve())
        worker()
        assertTrue(approve())
        assertEquals(0, port.pages, "Consent alone reads nothing")
        assertFalse(approve(HistoryRange.ALL_AVAILABLE), "A range never widens during a search")
        assertEquals(HistoryRange.YEAR, progress().range)
        // Withdrawing the release approval also stops a search that is already stored.
        worker(approved = false)
        assertEquals(SyncResult.UNAVAILABLE, search())
        assertFalse(sync.resumeHistory(owner))
        worker()
        arrive("old", 200)
        port.listed = { window, token ->
            assertEquals(clock.second - 90 * DAY, window.from)
            list(window, token)
        }
        assertEquals(SyncResult.COMPLETE, daily())
        assertTrue(reviews().isEmpty(), "The daily scan stays at 90 days")
    }

    private fun approve(someone: MailboxOwner) =
        sync.searchHistory(someone, HistoryRange.YEAR, HistoryScan.DISCLOSURE)

    @Test
    fun `newest-first slices resume after restart and report ranges without implying travel`() {
        assertTrue(sync.start(owner))
        arrive("recent", 3)
        assertEquals(SyncResult.COMPLETE, daily())
        val before = state()
        val flights = mapOf("recent" to "AB100", "spring" to "AB200", "winter" to "AB300", "ancient" to "AB400")
        // An old notice can describe a trip that is still ahead. A past date never proves a flight.
        arrive("winter", 330, booking("winter").replace(ITINERARY, "AB300 AAA BBB 2027-08-01 2027-08-01"))
        arrive("ancient", 340, booking("ancient").replace(ITINERARY, "AB400 AAA BBB 2025-02-01 2025-02-01"))
        arrive("spring", 200, booking("spring").replace("AB123", "AB200"))
        arrive("beyond", 400)
        assertTrue(approve())
        assertEquals(SyncResult.PARTIAL, search())
        val partial = progress()
        assertEquals(5, state().history?.covered?.single()?.let { (it.until - it.from) / HistoryScan.SLICE }?.toInt())
        assertEquals(clock.second + 1, partial.covered.single().until)
        assertEquals(partial.covered.single().from, partial.unchecked.single().until)
        worker()
        assertEquals(SyncResult.COMPLETE, finish())
        assertEquals(listOf("recent", "spring", "winter", "ancient"), port.fetched)
        val items = reviews()
        assertEquals(listOf(false, true, true, true), items.map { it.historical })
        assertEquals(flights.values.drop(1), items.drop(1).map { it.flight()?.let { flight -> flightNumber(flight) } })
        assertTrue(items.all { it.requiresPassengerConfirmation })
        assertFalse(stored(setOf("beyond")).isNotEmpty())
        val done = progress()
        assertEquals(listOf(ReceiptSpan(HistoryRange.YEAR.from(clock.second + 1), clock.second + 1)), done.covered)
        assertTrue(done.gaps.isEmpty() && done.unchecked.isEmpty())
        // Daily progress, idle retention and travel records are untouched.
        assertEquals(before.copy(history = state().history, leaseLane = MailLane.HISTORICAL), state())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM import_staging_proposal WHERE user_id = ?", Int::class.java, user))
        assertEquals(SyncResult.UNAVAILABLE, search())
    }

    private fun flightNumber(proposal: io.tripventory.intelligence.application.StagedProposal) =
        (proposal.details as io.tripventory.intelligence.application.FlightProposal).flightNumber

    @Test
    fun `dense changing pages need a stable second pass before a slice counts as checked`() {
        assertTrue(sync.start(owner))
        assertEquals(SyncResult.COMPLETE, daily())
        repeat(230) { mail["dense-$it"] = (clock.second - 100 * DAY - it) to booking("dense-$it") }
        assertTrue(approve())
        var removed = false
        port.listed = { window, token ->
            // Deleting a listed message shifts the next page. Its first item would be skipped.
            if (token == "100" && !removed) {
                removed = true
                mail.remove("dense-0")
            }
            list(window, token)
        }
        assertEquals(SyncResult.COMPLETE, finish())
        val all = (1 until 230).map { "dense-$it" }.toSet()
        assertEquals(all, stored(all))
        assertEquals(port.fetched.distinct(), port.fetched, "Replayed pages never fetch a body twice")
        assertTrue(progress().gaps.isEmpty())
    }

    @Test
    fun `an expired page token or endless listing leaves a visible gap and closes on retry`() {
        assertTrue(sync.start(owner))
        assertEquals(SyncResult.COMPLETE, daily())
        arrive("behind", 200)
        assertTrue(approve())
        val newest = clock.second + 1 - HistoryScan.SLICE
        var broken = true
        port.listed = { window, token ->
            if (!broken || window.from < newest) list(window, token)
            else if (token != null && window.until > clock.second - 10 * DAY) throw MailFailure.InvalidPage()
            // Changing tokens with repeated content must also end.
            else MailPage(emptyList(), ((token?.toInt() ?: 0) + 1).toString())
        }
        assertEquals(SyncResult.COMPLETE, finish(200))
        assertEquals(listOf(ReceiptSpan(newest, clock.second + 1)), progress().gaps)
        assertEquals(newest, progress().covered.single().until)
        assertEquals(1, reviews().size, "Older slices continued past the gap")
        broken = false
        arrive("inside", 5)
        assertTrue(sync.resumeHistory(owner))
        assertTrue(progress().gaps.isEmpty() && progress().unchecked.isNotEmpty())
        assertEquals(SyncResult.COMPLETE, finish())
        assertEquals(2, reviews().size)
        assertTrue(progress().gaps.isEmpty())
        assertFalse(sync.resumeHistory(owner))
    }

    @Test
    fun `a stored continuation expires after seven days and restarts only its slice`() {
        assertTrue(sync.start(owner))
        assertTrue(approve())
        repeat(730) { mail["dense-$it"] = (clock.second - 1 - it) to booking("dense-$it") }
        val until = clock.second + 1
        while (state().history?.cursor?.page == null) assertEquals(SyncResult.PARTIAL, search())
        val raw = jdbc.queryForObject(
            "SELECT encode(state,'escape') FROM mailbox_sync WHERE user_id = ?", String::class.java, user
        ).orEmpty()
        assertFalse(raw.contains("cursor") || raw.contains("YEAR"))
        clock.second += 7 * DAY
        store.expire()
        val scan = assertNotNull(state().history)
        assertNull(scan.cursor)
        assertEquals(until, scan.window().until, "The approved range stays frozen")
        assertTrue(scan.covered.isEmpty() && scan.gaps.isEmpty())
        clock.second += 23 * DAY
        store.expire()
        assertNull(sync.history(owner), "An idle search ends after 30 days")
    }

    @Test
    fun `cancellation drops only undecided results that no daily scan shares`() {
        assertTrue(sync.start(owner))
        arrive("early", 2)
        assertEquals(SyncResult.COMPLETE, daily())
        arrive("shared", 1)
        arrive("old", 150, booking("chain"))
        arrive("dismissed", 160)
        arrive("unsupported", 170, "Hello")
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finish())
        assertEquals(1 + 3, reviews().size)
        // A daily cancellation notice can refer to a booking known only from older mail.
        arrive("cancel", 0, booking("chain").replace("BOOKED", "CANCELLED").replace("LEG1 - 1", "LEG1 - 9").removeSuffix(" $ITINERARY"))
        mail["cancel"] = (clock.second - 1) to mail.getValue("cancel").second
        port.high = "101"
        port.events = { _, _ ->
            MailPage(listOf(MailChange("101", "shared", MailEvent.ADDED), MailChange("101", "cancel", MailEvent.ADDED)))
        }
        clock.second += DAY
        val checked = port.checked.size
        assertEquals(SyncResult.COMPLETE, daily())
        assertTrue("shared" in port.checked.drop(checked), "Sharing needs a current eligibility check")
        assertEquals(1, port.fetched.count { it == "shared" })
        val notice = reviews().single { it.suggestion.kind == NoticeKind.CANCELLED }
        assertEquals(ReviewLink.RELATED, notice.suggestion.link)
        val ids = setOf("early", "shared", "cancel", "old", "dismissed", "unsupported")
        assertEquals(ids, stored(ids))
        val dismissed = reviews().filter { it.historical }[1].id
        assertEquals(true, store.locked(owner) { dismiss(dismissed) })

        assertFalse(sync.cancelHistory(MailboxOwner(other, owner.connection)))
        assertTrue(sync.cancelHistory(owner))
        assertFalse(sync.cancelHistory(owner))
        assertNull(sync.history(owner))
        assertEquals(setOf("early", "shared", "cancel", "dismissed"), stored(ids))
        assertTrue(reviews().none { it.historical })
        val orphan = reviews().single { it.suggestion.kind == NoticeKind.CANCELLED }.suggestion
        assertEquals(ReviewLink.POSSIBLE_MATCH, orphan.link)
        assertTrue(orphan.related.isEmpty())
        // A new approval replays mail but not the earlier decision.
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finish())
        assertEquals(1, reviews().count { it.historical })
        assertEquals(1, port.fetched.count { it == "dismissed" })
    }

    @Test
    fun `cancelling during a daily page replays it instead of losing the shared booking`() {
        assertTrue(sync.start(owner))
        assertTrue(approve())
        arrive("shared", 1)
        assertEquals(SyncResult.PARTIAL, search())
        assertTrue(reviews().single().historical)
        port.headers = { id ->
            if (sync.history(owner) != null) assertTrue(sync.cancelHistory(owner))
            mail[id]?.let { metadata(it.first) }
        }
        assertEquals(SyncResult.PARTIAL, daily())
        assertFalse(port.cancelled, "The running daily request is not interrupted")
        assertTrue(reviews().isEmpty())
        assertEquals(SyncResult.COMPLETE, daily())
        assertFalse(reviews().single().historical)
    }

    @Test
    fun `cancel pause and erase fence a late historical response`() {
        assertTrue(sync.start(owner))
        arrive("late", 1)
        for (stop in listOf<() -> Unit>(
            { assertTrue(sync.pauseHistory(owner)) }, { assertTrue(sync.cancelHistory(owner)) },
            { sync.pause(owner) }, { sync.disconnect(owner) }
        )) {
            if (state().result == SyncResult.PAUSED) assertTrue(sync.start(owner))
            if (!sync.resumeHistory(owner) && sync.history(owner) == null) assertTrue(approve())
            port.cancelled = false
            port.payload = {
                stop()
                InlineMail("text/plain", 1, false, object : java.io.InputStream() {
                    override fun read(): Int = fail("A late response must not be read")
                })
            }
            assertEquals(SyncResult.UNAVAILABLE, search())
            assertTrue(port.cancelled)
            assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM mailbox_receipt WHERE connection_id = ?", Int::class.java, owner.connection
            ))
            if (sync.history(owner) != null) {
                assertEquals(SyncResult.PAUSED, progress().result)
                assertEquals(SyncResult.UNAVAILABLE, search())
            }
        }
        assertNull(store.locked(owner) { state })
        assertFalse(approve())
    }

    @Test
    fun `daily and historical failures stay separate except for a provider wait`() {
        assertTrue(sync.start(owner))
        assertEquals(SyncResult.COMPLETE, daily())
        assertTrue(approve())
        val before = state()
        port.listed = { _, _ -> throw MailFailure.Temporary() }
        repeat(4) {
            assertEquals(SyncResult.BACKOFF, search())
            assertEquals(SyncResult.UNAVAILABLE, search())
            clock.second = assertNotNull(state().history).nextRun
        }
        assertEquals(SyncResult.STALLED, search())
        val after = state()
        assertEquals(
            before.copy(history = after.history, leaseLane = MailLane.HISTORICAL, deadline = after.deadline), after
        )
        // The daily scan now stalls by itself while the resumed search completes.
        clock.second += DAY
        port.high = "102"
        port.events = { _, _ -> throw MailFailure.Temporary() }
        repeat(5) { daily(); clock.second = state().nextRun }
        assertEquals(SyncResult.STALLED, state().result)
        port.listed = { window, token -> list(window, token) }
        assertTrue(sync.resumeHistory(owner))
        assertEquals(SyncResult.COMPLETE, finish())
        assertEquals(SyncResult.STALLED, state().result)

        // Retry-After applies to the mailbox, not to the scan that happened to receive it.
        assertTrue(sync.start(owner))
        port.events = { _, _ -> MailPage(emptyList()) }
        assertTrue(sync.cancelHistory(owner))
        assertTrue(approve())
        port.listed = { _, _ -> throw MailFailure.Temporary(900) }
        assertEquals(SyncResult.BACKOFF, search())
        clock.second += 899
        assertEquals(SyncResult.UNAVAILABLE, daily())
        clock.second++
        assertEquals(SyncResult.COMPLETE, daily())
    }

    @Test
    fun `a busy quota postpones history without failures and daily still completes`() {
        quota = MailboxQuota(clock, 16, 16, MailMethod.entries.associateWith { 1 })
        worker()
        assertTrue(sync.start(owner))
        assertTrue(approve())
        assertTrue(quota.enqueue(owner.connection, MailLane.HISTORICAL))
        assertTrue(quota.enqueue(owner.connection))
        assertEquals(SyncResult.COMPLETE, sync.runNext { owner to port })
        repeat(2) { sync.runNext { owner to port } }
        assertEquals(SyncResult.WAITING, progress().result)
        assertEquals(0, state().history?.retries)
        assertTrue(quota.allow(owner.connection, MailMethod.PROFILE), "Daily scans keep their half")
        repeat(20) {
            if (progress().result == SyncResult.COMPLETE) return@repeat
            clock.second += 60
            search()
        }
        assertEquals(SyncResult.COMPLETE, progress().result)
    }

    /** Runs whenever the search says it may. Returns the number of runs until it stops asking. */
    private fun patient(limit: Int): Int {
        repeat(limit) { run ->
            if (progress().result !in setOf(SyncResult.PARTIAL, SyncResult.WAITING)) return run
            clock.second = maxOf(clock.second + 60, assertNotNull(state().history).nextRun)
            search()
        }
        fail("Still ${progress().result} after $limit runs")
    }

    @Test
    fun `a small quota resumes inside a page and does not pay twice for mail outside the template`() {
        quota = MailboxQuota(clock, 8, 8, MailMethod.entries.associateWith { 1 })
        worker()
        assertTrue(sync.start(owner))
        repeat(30) { mail["other-$it"] = (clock.second - 100 * DAY - it) to "Hello" }
        arrive("wanted", 101)
        port.headers = { id -> mail[id]?.let { if (id == "wanted") metadata(it.first) else null } }
        assertTrue(approve())
        patient(120)
        assertEquals(SyncResult.COMPLETE, progress().result)
        assertEquals(1, reviews().size)
        assertEquals(listOf("wanted"), port.fetched)
        assertEquals(30, port.checked.count { it != "wanted" })
    }

    @Test
    fun `a listing that shifts between runs is read again instead of skipping unread mail`() {
        quota = MailboxQuota(clock, 8, 8, MailMethod.entries.associateWith { 1 })
        worker()
        assertTrue(sync.start(owner))
        repeat(12) { mail["mail-$it"] = (clock.second - 5 * DAY - it) to booking("mail-$it") }
        // Some listings repeat a message. Positions must not count it twice.
        port.listed = { window, token -> list(window, token).let { MailPage(it.items.take(1) + it.items, it.next) } }
        port.headers = { id -> mail[id]?.let { if (id in setOf("mail-0", "mail-1")) null else metadata(it.first) } }
        assertTrue(approve())
        assertEquals(SyncResult.WAITING, search())
        val position = assertNotNull(state().history?.cursor)
        assertTrue(position.done > 0 && progress().covered.isEmpty())
        // Unread messages move into positions that the previous run had already passed.
        mail.remove("mail-0")
        mail.remove("mail-1")
        patient(60)
        assertEquals(SyncResult.COMPLETE, progress().result)
        val all = (2 until 12).map { "mail-$it" }.toSet()
        assertEquals(all, stored(all))
        assertEquals(all.size, port.fetched.size)
    }

    @Test
    fun `a quota too small for one message stalls visibly instead of repeating or erasing itself`() {
        quota = MailboxQuota(clock, 5, 5, MailMethod.entries.associateWith { if (it == MailMethod.BODY) 5 else 1 })
        worker()
        assertTrue(sync.start(owner))
        arrive("blocked", 1)
        assertTrue(approve())
        patient(HistoryScan.MAX_IDLE + 5)
        assertEquals(SyncResult.STALLED, progress().result)
        assertTrue(progress().covered.isEmpty() && progress().unchecked.isNotEmpty())
        assertTrue(port.pages <= HistoryScan.MAX_IDLE)
        assertEquals(SyncResult.UNAVAILABLE, search())
        assertTrue(sync.resumeHistory(owner))
    }

    @Test
    fun `a slow provider saves each run before its lease ends`() {
        assertTrue(sync.start(owner))
        repeat(9) { arrive("slow-$it", 2L + it) }
        assertTrue(approve())
        port.payload = { id ->
            clock.second += 30
            mail[id]?.let { inline(it.second) }
        }
        patient(40)
        assertEquals(SyncResult.COMPLETE, progress().result)
        assertEquals(9, reviews().size)
        assertEquals(9, port.fetched.size)
    }

    @Test
    fun `gaps cannot be reopened under changed terms and the finished results stay`() {
        assertTrue(sync.start(owner))
        arrive("old", 200)
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finish())
        store.locked(owner) {
            val done = checkNotNull(state.history)
            state = state.copy(history = done.copy(gaps = done.covered, covered = emptyList(), disclosure = HistoryScan.DISCLOSURE + 1))
        }
        assertFalse(sync.resumeHistory(owner))
        assertEquals(1, reviews().size)
        assertEquals(1, progress().gaps.size)
        assertTrue(sync.cancelHistory(owner))
        assertTrue(reviews().isEmpty())
    }

    @Test
    fun `a booking found after its later change is never offered as a clean match`() {
        assertTrue(sync.start(owner))
        arrive("rebooked", 100, "SYNTH-V1 REBOOKED ABC123 LEG2 LEG1 2 ONE $ITINERARY")
        arrive("original", 120, BOOKING)
        arrive("cancelled", 130, "SYNTH-V1 CANCELLED XYZ456 ALL - 3 ONE")
        arrive("cancelled-original", 140, BOOKING.replace("ABC123", "XYZ456"))
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finish())
        assertEquals(4, reviews().size)
        assertTrue(reviews().all { it.suggestion.link == ReviewLink.POSSIBLE_MATCH })
    }

    @Test
    fun `revocation and account deletion remove the search and all of its results`() {
        assertTrue(sync.start(owner))
        arrive("old", 100)
        assertTrue(approve())
        assertEquals(SyncResult.COMPLETE, finish())
        assertFalse(approve(HistoryRange.FIVE_YEARS), "Its results would lose the control that removes them")
        assertEquals(1, reviews().size)
        assertTrue(sync.cancelHistory(owner))
        assertTrue(reviews().isEmpty())
        assertTrue(approve(HistoryRange.FIVE_YEARS))
        port.listed = { _, _ -> throw MailFailure.Revoked() }
        assertEquals(SyncResult.RECONNECT_REQUIRED, search())
        assertNull(sync.history(owner))
        owner = requireNotNull(store.register(user, 2))
        port = SyntheticMailbox(owner.connection, clock)
        assertTrue(sync.start(owner))
        assertTrue(approve())
        assertEquals(SyncResult.PARTIAL, search())
        jdbc.update("DELETE FROM app_user WHERE id = ?", user)
        assertNull(sync.history(owner))
        assertEquals(SyncResult.UNAVAILABLE, search())
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM mailbox_receipt WHERE connection_id = ?", Int::class.java, owner.connection
        ))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_mailbox_history_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
