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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlin.test.*

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], properties = ["tripventory.local.demo-data.enabled=false"])
@ActiveProfiles("local")
class MailboxSyncIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transaction: TransactionTemplate
    private val clock = MailClock()
    private val encryption = KeyGenerator.getInstance("AES").generateKey()
    private val first = key(1)
    private val user = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val airports = mapOf("AAA" to UUID.randomUUID(), "BBB" to UUID.randomUUID())
    private val quota = MailboxQuota(clock, 10000, 10000, MailMethod.entries.associateWith { 1 })
    private lateinit var store: JdbcMailboxStore
    private lateinit var owner: MailboxOwner
    private lateinit var port: SyntheticMailbox
    private lateinit var sync: MailboxSync

    private fun key(version: Int): MailboxKey {
        val generator = KeyGenerator.getInstance("HmacSHA256")
        return MailboxKey(version, generator.generateKey(), generator.generateKey(), generator.generateKey())
    }

    private fun worker(current: MailboxKey, old: List<MailboxKey> = emptyList()) {
        store = JdbcMailboxStore(jdbc, transaction, MailboxKeys(encryption, current, old), clock)
        sync = MailboxSync(store, MailboxTemplate { code, _ -> airports[code] }, clock, quota) { 0L }
    }

    @BeforeEach
    fun prepare() {
        for (id in listOf(user, other)) jdbc.update("INSERT INTO app_user(id) VALUES (?)", id)
        for ((code, id) in airports) jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?)", id, code
        )
        worker(first)
        owner = requireNotNull(store.register(user, 1))
        port = SyntheticMailbox(owner.connection, clock)
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertTrue(sync.start(owner))
    }

    @AfterEach
    fun remove() {
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?)", user, other)
        for (id in airports.values) jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
    }

    private fun runSync() = sync.run(owner, port)
    private fun state() = store.locked(owner) { state }
    private fun reviews() = store.locked(owner) { review() }.orEmpty()
    private fun count() = jdbc.queryForObject(
        "SELECT count(*) FROM mailbox_receipt WHERE connection_id = ?", Int::class.java, owner.connection
    )
    private fun noTravel() {
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM import_staging_proposal WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `mid-page replay after restart neither skips nor resurrects dismissed proposals`() {
        val ids = (1..51).map { "SYNTH-MAIL-$it" }
        port.listed = { window, token ->
            assertNull(token)
            assertEquals(clock.second - 90 * DAY, window.from)
            MailPage(ids + ids.first())
        }
        assertEquals(SyncResult.PARTIAL, runSync())
        assertEquals(50, port.fetched.size)
        assertNull(state()?.checkpoint)
        assertNull(state()?.lastComplete)
        val item = reviews().first()
        assertTrue(item.requiresPassengerConfirmation)
        assertTrue(assertNotNull(item.flight()).needsPassengerNameConfirmation)
        assertEquals(true, store.locked(owner) { dismiss(item.id) })
        assertEquals(false, store.locked(owner) { dismiss(item.id) })
        worker(first)
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(ids, port.fetched)
        assertEquals(50, reviews().size)
        assertFalse(reviews().any { it.id == item.id })
        assertEquals("100", state()?.checkpoint)
        assertEquals(51, count())
        noTravel()
        worker(key(2), listOf(first))
        clock.second += DAY
        port.high = "102"
        port.events = { _, _ -> MailPage(listOf(MailChange("102", ids.first(), MailEvent.ADDED))) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(51, port.fetched.size)
        worker(key(3))
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertEquals(SyncResult.RECONNECT_REQUIRED, state()?.result)
    }

    @Test
    fun `history intersects all search pages freezes numeric high water and rechecks labels`() {
        port.high = "9999999999999999999"
        port.listed = { _, _ -> MailPage(emptyList()) }
        assertEquals(SyncResult.COMPLETE, runSync())
        clock.second += DAY
        val upper = "10000000000000000001"
        val future = "10000000000000000002"
        port.high = upper
        port.events = { after, _ ->
            assertEquals("9999999999999999999", after)
            MailPage(listOf(
                MailChange(upper, "personal", MailEvent.ADDED),
                MailChange(upper, "trash", MailEvent.LABEL_ADDED),
                MailChange(upper, "old", MailEvent.ADDED),
                MailChange(upper, "gone", MailEvent.DELETED),
                MailChange(upper, "unmatched", MailEvent.ADDED),
                MailChange(upper, "restored", MailEvent.LABEL_REMOVED),
                MailChange(future, "later", MailEvent.ADDED)
            ))
        }
        port.headers = { id ->
            metadata(clock.second - if (id == "old") 91 * DAY else 1, match = id != "unmatched", excluded = id == "trash")
        }
        port.listed = { _, token ->
            val index = token?.toInt() ?: 0
            if (index == 4) MailPage(listOf("trash", "old", "gone", "unmatched", "restored", "later"))
            else MailPage(listOf("irrelevant-$index"), (index + 1).toString())
        }
        port.pages = 0
        assertEquals(SyncResult.PARTIAL, runSync())
        assertEquals(5, port.pages)
        assertEquals("9999999999999999999", state()?.checkpoint)
        port.high = future
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(upper, state()?.checkpoint)
        assertEquals(listOf("restored"), port.fetched)
        assertFalse("personal" in port.checked || "gone" in port.checked || "later" in port.checked)
        clock.second += DAY
        port.events = { after, _ ->
            assertEquals(upper, after)
            MailPage(listOf(MailChange(future, "later", MailEvent.ADDED)))
        }
        port.listed = { _, _ -> MailPage(listOf("later")) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(listOf("restored", "later"), port.fetched)
    }

    @Test
    fun `baseline catches concurrent arrival and 404 recovery leaves a visible gap`() {
        var baseline = true
        port.listed = { _, _ ->
            if (baseline) {
                baseline = false
                port.high = "103"
                MailPage(emptyList())
            } else MailPage(listOf("new"))
        }
        port.events = { low, _ ->
            assertEquals("100", low)
            MailPage(listOf(MailChange("103", "new", MailEvent.ADDED)))
        }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(1, count())
        clock.second += DAY
        port.events = { _, _ -> throw MailFailure.ExpiredHistory() }
        assertEquals(SyncResult.PARTIAL, runSync())
        assertTrue(assertNotNull(state()).gap)
        assertNull(state()?.checkpoint)
        assertEquals(clock.second - DAY, state()?.lastComplete)
        port.events = { _, _ -> MailPage(emptyList()) }
        port.high = "200"
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals("200", state()?.checkpoint)
        assertTrue(assertNotNull(state()).gap)
        assertEquals(1, count())
    }

    @Test
    fun `invalid continuation splits frozen receipt range and bounded retries stall`() {
        val widths = mutableListOf<Long>()
        port.listed = { window, token ->
            if (token != null) throw MailFailure.InvalidPage()
            widths.add(window.until - window.from)
            MailPage(listOf("same"), "SYNTH-NEXT")
        }
        repeat(3) { assertEquals(SyncResult.PARTIAL, runSync()) }
        assertEquals(SyncResult.STALLED, runSync())
        assertTrue(widths.zipWithNext().all { (first, next) -> next == first / 2 })
        assertNull(state()?.checkpoint)
        assertEquals(1, count())
        assertEquals(SyncResult.UNAVAILABLE, runSync())
    }

    @Test
    fun `revocation purges and owner deletion cascades without cross-account reads or writes`() {
        assertNull(store.register(user, 2))
        assertEquals(SyncResult.COMPLETE, runSync())
        val second = requireNotNull(store.register(other, 1))
        val id = reviews().single().id
        assertNull(store.locked(MailboxOwner(other, owner.connection)) { review() })
        assertEquals(false, store.locked(second) { dismiss(id) })
        assertTrue(sync.start(second))
        assertEquals(SyncResult.UNAVAILABLE, sync.run(second, port))
        assertEquals(SyncResult.COMPLETE, sync.run(second, SyntheticMailbox(second.connection, clock)))
        clock.second += DAY
        port.profile = { throw MailFailure.Revoked() }
        assertEquals(SyncResult.RECONNECT_REQUIRED, runSync())
        assertNull(state())
        assertEquals(0, count())
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertEquals(1, store.locked(second) { review().size })
        jdbc.update("DELETE FROM app_user WHERE id = ?", other)
        assertNull(store.locked(second) { review() })
        assertNull(store.register(other, 1))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM mailbox_receipt WHERE connection_id = ?", Int::class.java, second.connection))
        noTravel()
    }

    @Test
    fun `pause wins in-flight fetch a second worker cannot acquire and disconnect is idempotent`() {
        val fetching = CountDownLatch(1)
        val resume = CountDownLatch(1)
        port.payload = {
            fetching.countDown()
            check(resume.await(15, TimeUnit.SECONDS))
            inline(BOOKING)
        }
        val result = CompletableFuture.supplyAsync { runSync() }
        try {
            assertTrue(fetching.await(15, TimeUnit.SECONDS))
            assertEquals(SyncResult.UNAVAILABLE, runSync())
            val impostor = MailboxOwner(other, owner.connection)
            sync.pause(impostor)
            sync.disconnect(impostor)
            assertFalse(port.cancelled)
            assertNotNull(state()?.lease)
            sync.pause(owner)
            assertTrue(port.cancelled)
        } finally {
            resume.countDown()
        }
        assertEquals(SyncResult.UNAVAILABLE, result.get(15, TimeUnit.SECONDS))
        assertEquals(0, count())
        assertEquals(SyncResult.PAUSED, state()?.result)
        assertTrue(sync.start(owner))
        port.payload = {
            sync.disconnect(owner)
            inline(BOOKING)
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        sync.disconnect(owner)
        assertNull(state())
        assertEquals(0, count())
    }

    @Test
    fun `late body cannot cross lease deadline or recreate a deleted owner`() {
        // The same message keeps its receipt time when the expired lease is retried
        // inside the original frozen baseline window.
        val received = clock.second - 1
        port.headers = { metadata(received) }
        var discarded = 0
        fun lateBody() = InlineMail("text/plain", 1, false, object : java.io.InputStream() {
            override fun read(): Int = fail("A late response must not be read")
            override fun close() { discarded++ }
        })
        port.payload = {
            clock.second += 120
            lateBody()
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertEquals(1, discarded)
        assertEquals(0, count())
        port.payload = {
            assertEquals(1, jdbc.update("DELETE FROM app_user WHERE id = ?", user))
            lateBody()
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertEquals(2, discarded)
        assertEquals(listOf("SYNTH-MAIL", "SYNTH-MAIL"), port.fetched)
        assertNull(state())
        assertEquals(0, count())
    }

    @Test
    fun `retry-after is a floor and failures never renew idle retention`() {
        val expires = state()?.expires
        var calls = 0
        port.profile = { calls++; throw MailFailure.Temporary(600) }
        repeat(4) {
            assertEquals(SyncResult.BACKOFF, runSync())
            clock.second += 599
            assertEquals(SyncResult.UNAVAILABLE, runSync())
            clock.second++
        }
        assertEquals(SyncResult.STALLED, runSync())
        assertEquals(5, calls)
        assertEquals(expires, state()?.expires)
        clock.second = requireNotNull(expires)
        store.expire()
        assertNull(state())
    }

    @Test
    fun `transaction rollback leaves neither staging nor checkpoint and lost acknowledgement is safe`() {
        val initial = state()
        val notice = MailboxTemplate { code, _ -> airports[code] }.extract(metadata(clock.second), inline(BOOKING))
        assertFailsWith<IllegalStateException> {
            store.locked<Unit>(owner) {
                record(MailRecord("SYNTH-MAIL", notice))
                state = state.copy(checkpoint = "101")
                error("synthetic rollback")
            }
        }
        assertEquals(initial, state())
        assertEquals(0, count())
        port.listed = { _, token ->
            if (token == null) MailPage(listOf("SYNTH-MAIL"), "SYNTH-OPAQUE")
            else error("synthetic worker crash after first commit")
        }
        assertFailsWith<IllegalStateException> { runSync() }
        assertNull(state()?.checkpoint)
        assertEquals(1, count())
        val raw = jdbc.queryForObject(
            """SELECT encode(s.state,'escape') || encode(r.suggestion,'escape') || encode(r.message_digest,'escape')
               FROM mailbox_sync s JOIN mailbox_receipt r USING(connection_id) WHERE s.user_id = ?""",
            String::class.java, user
        ).orEmpty()
        for (marker in listOf("SYNTH-OPAQUE", "ABC123", "SYNTH-MAIL", "AB123", "carrier.example")) {
            assertFalse(raw.contains(marker))
        }
        worker(first)
        port.listed = { _, token ->
            assertEquals("SYNTH-OPAQUE", token)
            MailPage(listOf("SYNTH-MAIL"))
        }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals("100", state()?.checkpoint)
        assertFalse(assertNotNull(state()).gap)
        assertEquals(1, count())
        assertEquals(1, port.fetched.size)
    }

    @Test
    fun `terminal history overlap is deduplicated and does not restart the scan`() {
        assertEquals(SyncResult.COMPLETE, runSync())
        clock.second += DAY
        port.high = "101"
        port.events = { _, token ->
            val event = MailChange("101", "SYNTH-MAIL", MailEvent.ADDED)
            MailPage(listOf(event), if (token == null) "SYNTH-NEXT" else null)
        }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals("101", state()?.checkpoint)
        assertFalse(assertNotNull(state()).gap)
        assertEquals(1, count())
        assertEquals(1, port.fetched.size)
    }

    @Test
    fun `rebooking cancellation and ambiguous notices remain independent review items`() {
        val notices = linkedMapOf(
            "original" to BOOKING,
            "replacement" to "SYNTH-V1 REBOOKED ABC123 LEG2 LEG1 2 ONE $ITINERARY",
            "late" to "SYNTH-V1 CANCELLED ABC123 LEG1 - 1 ONE",
            "other" to BOOKING.replace("ABC123", "XYZ456"),
            "cancel" to "SYNTH-V1 CANCELLED XYZ456 ALL - 3 ONE",
            "ambiguous" to "SYNTH-V1 CANCELLED XYZ456 - - 4 ONE",
            "group" to BOOKING.replace(" ONE ", " GROUP "),
            "unknown" to BOOKING.replace("ABC123", "-"),
            "gone" to null
        )
        port.listed = { _, _ -> MailPage(notices.keys.toList()) }
        port.payload = { notices[it]?.let { text -> inline(text) } }
        assertEquals(SyncResult.COMPLETE, runSync())
        val items = reviews()
        assertEquals(8, items.size)
        val change = items.single { it.suggestion.kind == NoticeKind.REBOOKED }
        assertEquals(ReviewLink.RELATED, change.suggestion.link)
        assertTrue(items.single { it.id == change.suggestion.related.single() }.suggestion.kind == NoticeKind.BOOKED)
        val cancellations = items.filter { it.suggestion.kind == NoticeKind.CANCELLED }
        assertEquals(1, cancellations.count { it.suggestion.link == ReviewLink.RELATED })
        assertEquals(2, cancellations.count { it.suggestion.link == ReviewLink.POSSIBLE_MATCH })
        assertTrue(cancellations.all { it.flight() == null })
        assertTrue(items.all { it.requiresPassengerConfirmation })
        noTravel()
    }

    @Test
    fun `daily replay cannot renew suggestion or dedup and idle paused connectors expire`() {
        assertEquals(SyncResult.COMPLETE, runSync())
        var elapsed = 0
        for (day in listOf(20, 30, 50, 70, 89, 90)) {
            clock.second += (day - elapsed) * DAY
            elapsed = day
            port.high = (101 + day).toString()
            port.events = { _, _ -> MailPage(listOf(MailChange(port.high, "SYNTH-MAIL", MailEvent.ADDED))) }
            if (day == 90) port.listed = { _, _ -> MailPage(emptyList()) }
            assertEquals(SyncResult.COMPLETE, runSync())
            if (day == 30) assertTrue(reviews().isEmpty())
            if (day == 89) assertEquals(1, count())
        }
        assertEquals(1, port.fetched.size)
        assertEquals(0, count())
        sync.pause(owner)
        clock.second += 30 * DAY
        store.expire()
        assertNull(state())
    }

    @Test
    fun `changed history during search never skips newly eligible earlier results`() {
        port.listed = { _, _ -> MailPage(emptyList()) }
        assertEquals(SyncResult.COMPLETE, runSync())
        clock.second += DAY
        port.high = "102"
        var id = "unrelated"
        port.events = { _, _ -> MailPage(listOf(MailChange("102", id, MailEvent.ADDED))) }
        port.listed = { _, token ->
            val number = token?.toInt() ?: 0
            MailPage(listOf("eligible-$number"), (number + 1).toString())
        }
        assertEquals(SyncResult.PARTIAL, runSync())
        id = "eligible"
        assertEquals(SyncResult.PARTIAL, runSync())
        assertNull(state()?.scan?.searchPage)
        assertEquals("100", state()?.checkpoint)
        port.listed = { _, _ -> MailPage(listOf("eligible")) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(listOf("eligible"), port.fetched)
    }

    @Test
    fun `abandoned continuation expires without extending the frozen lookback`() {
        port.listed = { _, token -> MailPage(emptyList(), ((token?.toInt() ?: 0) + 1).toString()) }
        assertTrue(quota.enqueue(owner.connection))
        sync.disconnect(MailboxOwner(other, owner.connection))
        assertEquals(SyncResult.PARTIAL, sync.runNext { owner to port })
        assertNotNull(state()?.scan?.searchPage)
        clock.second += 7 * DAY
        store.expire()
        assertTrue(assertNotNull(state()).gap)
        assertNull(state()?.scan)
        port.listed = { window, token ->
            assertNull(token)
            assertEquals(clock.second - 90 * DAY, window.from)
            MailPage(emptyList())
        }
        assertEquals(SyncResult.COMPLETE, sync.runNext { owner to port })
    }

    @Test
    fun `rotating search tokens and cycling history pages have a bounded restart budget`() {
        port.listed = { _, token -> MailPage(listOf("same"), ((token?.toInt() ?: 0) + 1).toString()) }
        repeat(3) { assertEquals(SyncResult.PARTIAL, runSync()) }
        assertEquals(SyncResult.STALLED, runSync())
        assertNull(state()?.checkpoint)
        assertEquals(1, count())

        sync.disconnect(owner)
        owner = requireNotNull(store.register(user, 2))
        port = SyntheticMailbox(owner.connection, clock)
        assertTrue(sync.start(owner))
        port.listed = { _, _ -> MailPage(emptyList()) }
        assertEquals(SyncResult.COMPLETE, runSync())
        port.high = "102"
        clock.second += DAY
        port.events = { _, token ->
            MailPage(listOf(MailChange("102", "same", MailEvent.ADDED)), if (token == "A") "B" else "A")
        }
        repeat(3) { assertEquals(SyncResult.PARTIAL, runSync()) }
        // Split windows may require another bounded run before the repeated event is reached.
        repeat(4) { if (state()?.result == SyncResult.PARTIAL) runSync() }
        assertEquals(SyncResult.STALLED, state()?.result)
        assertEquals("100", state()?.checkpoint)
    }

    @Test
    fun `a rebooking that reuses a different existing leg needs separate review`() {
        val messages = mapOf(
            "first" to BOOKING, "other" to BOOKING.replace("LEG1", "LEG2"),
            "change" to "SYNTH-V1 REBOOKED ABC123 LEG2 LEG1 3 ONE $ITINERARY"
        )
        port.listed = { _, _ -> MailPage(messages.keys.toList()) }
        port.payload = { inline(messages.getValue(it)) }
        assertEquals(SyncResult.COMPLETE, runSync())
        val change = reviews().single { it.suggestion.kind == NoticeKind.REBOOKED }
        assertEquals(ReviewLink.POSSIBLE_MATCH, change.suggestion.link)
        assertTrue(change.suggestion.related.isEmpty())
    }

    @Test
    fun `a cycle longer than the fingerprint history exhausts the durable interval limit`() {
        port.listed = { _, token ->
            val index = token?.toInt() ?: 0
            MailPage(listOf("SYNTH-${index % 9}"), (index + 1).toString())
        }
        repeat(12) {
            // A fresh worker on every run cannot reset the persisted quota for this interval.
            sync = MailboxSync(store, MailboxTemplate { code, _ -> airports[code] }, clock, quota, intervalPageLimit = 12)
            val result = runSync()
            assertEquals(if (it == 11) SyncResult.STALLED else SyncResult.PARTIAL, result)
        }
        assertEquals(48, port.pages)
        assertEquals(9, count())
        assertNull(state()?.checkpoint)
        assertTrue(assertNotNull(state()).gap)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_mailbox_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
