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

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], properties = ["tripventory.local.demo-data.enabled=false"])
@ActiveProfiles("local")
class MailboxAttachmentIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transaction: TransactionTemplate
    private val clock = MailClock()
    private val encryption = KeyGenerator.getInstance("AES").generateKey()
    private val first = key(1)
    private val user = UUID.randomUUID()
    private val airports = mapOf("AAA" to UUID.randomUUID(), "BBB" to UUID.randomUUID())
    private val quota = MailboxQuota(clock, 10000, 10000, MailMethod.entries.associateWith { 1 })
    private val template = MailboxTemplate { code, _ -> airports[code] }
    private val reader = FakePdfText()
    private lateinit var store: JdbcMailboxStore
    private lateinit var owner: MailboxOwner
    private lateinit var inbox: SyntheticMailbox
    private lateinit var port: SyntheticAttachments
    private lateinit var sync: MailboxSync

    private fun key(version: Int): MailboxKey {
        val generator = KeyGenerator.getInstance("HmacSHA256")
        return MailboxKey(version, generator.generateKey(), generator.generateKey(), generator.generateKey())
    }

    private fun worker(current: MailboxKey, old: List<MailboxKey> = emptyList()) {
        store = JdbcMailboxStore(jdbc, transaction, MailboxKeys(encryption, current, old), clock)
        sync = MailboxSync(store, template, clock, quota, documents = BookingDocuments(template, reader)) { 0L }
    }

    @BeforeEach
    fun prepare() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
        for ((code, id) in airports) jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?)", id, code
        )
        worker(first)
        owner = requireNotNull(store.register(user, 1))
        inbox = SyntheticMailbox(owner.connection, clock)
        inbox.payload = { inline("", attached = true) }
        port = SyntheticAttachments(inbox)
        attach(calendar(event(), secondEvent))
        assertTrue(sync.start(owner))
    }

    @AfterEach
    fun remove() {
        jdbc.update("DELETE FROM app_user WHERE id = ?", user)
        for (id in airports.values) jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
    }

    private fun attach(bytes: ByteArray) {
        port.files = { mapOf(part("P1", bytes.size) to bytes) }
    }
    private fun runSync() = sync.run(owner, port)
    private fun state() = store.locked(owner) { state }
    private fun reviews() = store.locked(owner) { review() }.orEmpty()
    private fun unread() = store.locked(owner) { unreadDocuments() }
    private fun count() = jdbc.queryForObject(
        "SELECT count(*) FROM mailbox_receipt WHERE connection_id = ?", Int::class.java, owner.connection
    )
    private fun nextDay(vararg ids: String) {
        clock.second += DAY
        inbox.high = (inbox.high.toInt() + 1).toString()
        inbox.events = { _, _ -> MailPage(ids.map { MailChange(inbox.high, it, MailEvent.ADDED) }) }
        inbox.listed = { _, _ -> MailPage(ids.toList()) }
    }

    @Test
    fun `no attachment is listed or opened without the capability the port and the separate opt-in`() {
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(0, unread())
        val initial = MailboxSync(store, template, clock, quota) { 0L }
        assertFalse(initial.allowAttachments(owner))
        assertNull(state()?.attachments)
        assertTrue(sync.allowAttachments(owner))
        assertFalse(sync.allowAttachments(owner))
        nextDay("SECOND")
        assertEquals(SyncResult.COMPLETE, initial.run(owner, port))
        nextDay("THIRD")
        assertEquals(SyncResult.COMPLETE, sync.run(owner, inbox))
        nextDay("FOURTH")
        store.locked(owner) { state = state.copy(attachments = BookingDocuments.CONSENT - 1) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertTrue(port.listed.isEmpty() && port.opened.isEmpty())
        assertTrue(reviews().isEmpty())
        // Opting in never reopens mail that was already checked.
        assertTrue(sync.allowAttachments(owner))
        nextDay("SYNTH-MAIL", "FIFTH")
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(listOf("FIFTH"), port.listed)
        assertEquals(2, reviews().size)
    }

    @Test
    fun `each leg is a separate unconfirmed item and nothing sensitive is stored`() {
        assertTrue(sync.allowAttachments(owner))
        assertEquals(SyncResult.COMPLETE, runSync())
        val items = reviews()
        assertEquals(2, items.size)
        assertEquals(setOf("AB123", "AB124"), items.map { it.suggestion.leg?.number }.toSet())
        assertTrue(items.all {
            it.requiresPassengerConfirmation && it.suggestion.attachment && it.suggestion.link == ReviewLink.SEPARATE &&
                requireNotNull(it.flight()).needsPassengerNameConfirmation
        })
        nextDay("COPY")
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(2, reviews().count { it.suggestion.link == ReviewLink.POSSIBLE_MATCH })
        val raw = jdbc.queryForObject(
            """SELECT string_agg(encode(suggestion,'escape') || encode(message_digest,'escape') || outcome, '')
               FROM mailbox_receipt WHERE connection_id = ?""", String::class.java, owner.connection
        ).orEmpty()
        for (marker in listOf("ABC123", "LEG1", "AB123", "booking.ics", "SYNTH-MAIL", "VCALENDAR")) assertFalse(raw.contains(marker))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM import_staging_proposal WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `an unreadable attachment is counted once and never retried or hidden`() {
        assertTrue(sync.allowAttachments(owner))
        val locked = pdf(extra = "<< /Encrypt 8 0 R >>\n")
        val good = calendar(event())
        inbox.listed = { _, _ -> MailPage(listOf("LOCKED", "MIXED")) }
        port.files = { id ->
            mapOf(pdfPart("P1", locked.size) to locked) + if (id == "MIXED") mapOf(part("P2", good.size) to good) else emptyMap()
        }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(1, unread())
        assertEquals(1, reviews().single().suggestion.unread)
        assertEquals(0, reader.calls)
        nextDay("LOCKED", "MIXED")
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(3, port.opened.size)
    }

    @Test
    fun `withdrawing access mid-fetch discards the file erases pending results and keeps ordinary sync`() {
        assertTrue(sync.allowAttachments(owner))
        assertEquals(SyncResult.COMPLETE, runSync())
        val dismissed = reviews().single { it.suggestion.leg?.number == "AB124" }.id
        assertEquals(true, store.locked(owner) { dismiss(dismissed) })
        nextDay("SECOND")
        var closed = 0
        port.stream = {
            sync.withdrawAttachments(owner)
            object : java.io.InputStream() {
                override fun read(): Int = fail("A late attachment must not be read")
                override fun close() { closed++ }
            }
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertEquals(1, closed)
        assertTrue(inbox.cancelled)
        assertTrue(reviews().isEmpty())
        assertEquals(1, count())
        assertNull(state()?.attachments)
        sync.withdrawAttachments(owner)
        port.stream = { it.inputStream() }
        inbox.payload = { inline(BOOKING) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertFalse(reviews().single().suggestion.attachment)

        // A new opt-in and a key rotation still cannot bring back the dismissed leg.
        sync.withdrawAttachments(owner)
        worker(key(2), listOf(first))
        assertTrue(sync.allowAttachments(owner))
        inbox.payload = { inline("", attached = true) }
        nextDay("SYNTH-MAIL")
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(listOf("AB123"), reviews().filter { it.suggestion.attachment }.map { it.suggestion.leg?.number })
    }

    @Test
    fun `disconnect and account deletion win against an attachment in flight`() {
        assertTrue(sync.allowAttachments(owner))
        port.stream = {
            sync.disconnect(owner)
            it.inputStream()
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertNull(state())
        assertEquals(0, count())
        owner = requireNotNull(store.register(user, 2))
        assertNull(state()?.attachments)
        inbox = SyntheticMailbox(owner.connection, clock).apply { payload = { inline("", attached = true) } }
        port = SyntheticAttachments(inbox)
        attach(calendar(event()))
        assertTrue(sync.start(owner))
        assertTrue(sync.allowAttachments(owner))
        port.stream = {
            assertEquals(1, jdbc.update("DELETE FROM app_user WHERE id = ?", user))
            it.inputStream()
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertNull(state())
        assertEquals(0, count())
    }

    @Test
    fun `the attachment budget splits a page across runs without skipping mail`() {
        assertTrue(sync.allowAttachments(owner))
        val ids = (1..6).map { "SYNTH-MAIL-$it" }
        inbox.listed = { _, _ -> MailPage(ids) }
        val bytes = calendar(event())
        port.files = { mapOf(part("P1", bytes.size) to bytes, part("P2", bytes.size) to bytes) }
        assertEquals(SyncResult.PARTIAL, runSync())
        assertEquals(10, port.opened.size)
        assertEquals(5, count())
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(12, port.opened.size)
        assertEquals(6, count())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_mailbox_attachment_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
