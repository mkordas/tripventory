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
        // Random ciphertext can contain short ASCII fragments by chance. In
        // particular, concatenating DOCUMENT_LEG with the next binary row can
        // fabricate LEG1 at the boundary. Authenticate each actual stored row
        // and prove exactly which data is present instead of inspecting noise.
        val expectedMessages = listOf("SYNTH-MAIL", "COPY").flatMap { listOf(it, "$it\u00001") }.toMutableSet()
        val expectedReviews = reviews().associateBy { it.id }
        val mapper = tools.jackson.module.kotlin.jacksonObjectMapper()
        val receiptIds = jdbc.query(
            """SELECT id, message_digest, booking_digest, segment_digest, outcome, suggestion, key_version
               FROM mailbox_receipt WHERE connection_id = ?""", { rs, _ ->
                val id = rs.getObject(1, UUID::class.java)
                val message = assertNotNull(expectedMessages.singleOrNull {
                    first.message(owner.connection, it).contentEquals(rs.getBytes(2))
                }, "Receipt must contain the keyed digest of one expected message or derived leg")
                assertTrue(expectedMessages.remove(message))
                val child = message.endsWith("\u00001")
                assertContentEquals(first.booking(owner.connection, "ABC123"), rs.getBytes(3))
                assertContentEquals(first.segment(owner.connection, "ABC123", if (child) "LEG2" else "LEG1"), rs.getBytes(4))
                assertEquals(if (child) MailOutcome.DOCUMENT_LEG.name else MailOutcome.DOCUMENT_PROPOSED.name, rs.getString(5))
                assertEquals(first.version, rs.getInt(7))

                val sealed = assertNotNull(rs.getBytes(6))
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.DECRYPT_MODE, encryption, javax.crypto.spec.GCMParameterSpec(128, sealed.copyOf(12)))
                cipher.updateAAD("mailbox/v1/$user/${owner.connection}/$id".encodeToByteArray())
                val plain = cipher.doFinal(sealed, 12, sealed.size - 12)
                val expected = assertNotNull(expectedReviews[id]).suggestion
                assertEquals(mapper.readTree(mapper.writeValueAsBytes(expected)), mapper.readTree(plain))
                assertEquals(if (child) "AB124" else "AB123", expected.leg?.number)
                for (marker in listOf("ABC123", "LEG1", "LEG2", "booking.ics", "SYNTH-MAIL", "COPY", "VCALENDAR"))
                    assertFalse(plain.decodeToString().contains(marker), "Unexpected raw identifier or attachment content: $marker")
                id
            }, owner.connection
        )
        assertEquals(expectedReviews.keys, receiptIds.toSet())
        assertEquals(4, receiptIds.size)
        assertTrue(expectedMessages.isEmpty())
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
    fun `withdrawing access mid-fetch discards the file erases its results and keeps ordinary sync`() {
        assertTrue(sync.allowAttachments(owner))
        // Ordinary notices in the same mailbox. The cancellation points at the attached first leg.
        val text = mapOf("PLAIN" to BOOKING.replace("ABC123", "XYZ456"), "CANCEL" to "SYNTH-V1 CANCELLED ABC123 LEG1 - 2 ONE")
        inbox.listed = { _, _ -> MailPage(listOf("SYNTH-MAIL", "PLAIN", "CANCEL")) }
        inbox.payload = { id -> text[id]?.let { inline(it) } ?: inline("", attached = true) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(4, reviews().size)
        assertEquals(ReviewLink.RELATED, reviews().single { it.suggestion.kind == NoticeKind.CANCELLED }.suggestion.link)
        // Also dismiss the leg that the cancellation points at. Its link must still go.
        for (leg in reviews().filter { it.suggestion.attachment }) assertEquals(true, store.locked(owner) { dismiss(leg.id) })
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
        val kept = reviews()
        assertEquals(setOf(NoticeKind.BOOKED, NoticeKind.CANCELLED), kept.map { it.suggestion.kind }.toSet())
        assertTrue(kept.size == 2 && kept.none { it.suggestion.attachment })
        val cancellation = kept.single { it.suggestion.kind == NoticeKind.CANCELLED }.suggestion
        assertEquals(ReviewLink.POSSIBLE_MATCH, cancellation.link)
        assertTrue(cancellation.related.isEmpty())
        // The two ordinary notices survive. Both dismissed attachment legs
        // retain only opaque replay barriers (the child may otherwise outlive a removed root).
        assertEquals(4, count())
        assertEquals(2, jdbc.queryForObject(
            "SELECT count(*) FROM mailbox_receipt WHERE connection_id = ? AND outcome = 'DISMISSED'",
            Int::class.java, owner.connection
        ))
        assertEquals(0, jdbc.queryForObject(
            """SELECT count(*) FROM mailbox_receipt WHERE connection_id = ? AND (outcome LIKE 'DOCUMENT%'
               OR (outcome IN ('UNSUPPORTED', 'DISMISSED') AND (booking_digest IS NOT NULL OR segment_digest IS NOT NULL
                   OR suggestion IS NOT NULL OR event_order IS NOT NULL OR kind IS NOT NULL OR ambiguous)))""",
            Int::class.java, owner.connection
        ))
        assertNull(state()?.attachments)
        sync.withdrawAttachments(owner)
        port.stream = { it.inputStream() }
        inbox.payload = { inline(BOOKING) }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(3, reviews().size)

        // A new opt-in, a changed file and a key rotation still cannot bring anything back.
        sync.withdrawAttachments(owner)
        worker(key(2), listOf(first))
        assertTrue(sync.allowAttachments(owner))
        inbox.payload = { inline("", attached = true) }
        nextDay("SYNTH-MAIL")
        assertEquals(SyncResult.COMPLETE, runSync())
        assertTrue(reviews().none { it.suggestion.attachment })
        assertEquals(3, reviews().size)
    }

    @Test
    fun `a dismissed first leg leaves the others and pausing mid-fetch stores nothing`() {
        assertTrue(sync.allowAttachments(owner))
        port.stream = {
            sync.pause(owner)
            it.inputStream()
        }
        assertEquals(SyncResult.UNAVAILABLE, runSync())
        assertEquals(0, count())
        assertEquals(BookingDocuments.CONSENT, state()?.attachments)
        port.stream = { it.inputStream() }
        assertTrue(sync.start(owner))
        assertEquals(SyncResult.COMPLETE, runSync())
        val first = reviews().single { it.suggestion.leg?.number == "AB123" }.id
        assertEquals(true, store.locked(owner) { dismiss(first) })
        assertEquals("AB124", reviews().single().suggestion.leg?.number)
        nextDay("SYNTH-MAIL")
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals("AB124", reviews().single().suggestion.leg?.number)
    }

    @Test
    fun `slow files end the run early and keep the mail already read`() {
        assertTrue(sync.allowAttachments(owner))
        val ids = (1..4).map { "SYNTH-MAIL-$it" }
        val received = clock.second - 1
        inbox.headers = { metadata(received) }
        inbox.listed = { _, _ -> MailPage(ids) }
        port.stream = {
            clock.second += 35
            it.inputStream()
        }
        assertEquals(SyncResult.PARTIAL, runSync())
        assertEquals(3, port.opened.size)
        assertEquals(6, count())
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(ids.map { "$it/P1" }, port.opened)
    }

    @Test
    fun `an email that fills a whole run finishes with its remaining files unread`() {
        assertTrue(sync.allowAttachments(owner))
        val file = calendar(event())
        port.files = { (1..4).associate { part("P$it", file.size) to file } }
        port.stream = {
            clock.second += 35
            it.inputStream()
        }
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals(3, port.opened.size)
        assertEquals(1, reviews().single().suggestion.unread)

        // Time spent on an earlier page is progress. The email waits for the next run instead of losing its file.
        nextDay("OTHER", "SYNTH-NEXT")
        val received = clock.second - 1
        inbox.listed = { _, page -> if (page == null) MailPage(listOf("OTHER"), "2") else MailPage(listOf("SYNTH-NEXT")) }
        inbox.headers = { id ->
            if (id == "OTHER") clock.second += 105
            metadata(received, match = id != "OTHER")
        }
        port.files = { mapOf(part("P1", file.size) to file) }
        port.stream = { it.inputStream() }
        assertEquals(SyncResult.PARTIAL, runSync())
        assertEquals(3, port.opened.size)
        assertEquals(SyncResult.COMPLETE, runSync())
        assertEquals("SYNTH-NEXT/P1", port.opened.last())
        assertEquals(0, unread())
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
