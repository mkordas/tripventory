package io.tripventory.imports

import io.tripventory.imports.application.mailbox.*
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MailboxSafetyTest {
    private val template = MailboxTemplate { _, _ -> UUID.randomUUID() }
    private val window = ReceiptWindow(10, 20, 1)

    @Test
    fun `reject ambiguous headers forwards and untrusted sender suffixes before body access`() {
        val spoofed = listOf(
            "bookings@carrier.example.evil.example", "bookings@carrіer.example",
            "bookings@carrier.example\r\nAuthentication-Results: pass",
            "bookings%40carrier.example", "bookings@carrier.example, test@example.invalid"
        )
        for (sender in spoofed) assertFalse(template.eligible(metadata(10, sender), window))
        assertFalse(template.eligible(metadata(9), window))
        assertFalse(template.eligible(metadata(20), window))
        assertTrue(template.eligible(metadata(10, "BOOKINGS@CARRIER.EXAMPLE"), window))
        assertTrue(template.eligible(metadata(19), window))
        assertFalse(template.eligible(metadata(10, forwarded = true), window))
        assertFalse(template.eligible(metadata(10, auth = MailAuthentication.FAILED), window))
        val unknown = template.extract(metadata(10, auth = MailAuthentication.UNKNOWN), inline(BOOKING))
        assertFalse(requireNotNull(unknown.notice).suggestion.authenticated)
    }

    @Test
    fun `strict inline grammar rejects active content encoded labels and invalid dates`() {
        for (body in listOf(
            inline(BOOKING, attached = true), inline(BOOKING, depth = 9),
            inline("<img src='https://carrier.example/'>", type = "text/html"),
            inline("$BOOKING\nPassenger: TEST"), inline(BOOKING.replace("LEG1", "LEG%31")),
            inline(BOOKING.replace("2026-04-02", "2026-04-31")), inline(BOOKING.replace(" ONE ", " one ")),
            inline(BOOKING.replace(" ", "\u00a0")), inline("Authentication-Results: pass\n$BOOKING")
        )) assertEquals(MailOutcome.UNSUPPORTED, template.extract(metadata(10), body).outcome)
        val large = inline("A".repeat(MailboxTemplate.MAX_BYTES + 1))
        assertEquals(MailOutcome.OVERSIZE, template.extract(metadata(10), large).outcome)
        assertEquals(MailOutcome.PROPOSED, template.extract(metadata(10), inline(BOOKING, depth = 8)).outcome)
    }

    @Test
    fun `project and connection quotas refill separately and partial work goes to the tail`() {
        val clock = MailClock()
        val quota = MailboxQuota(clock, 2, 1, MailMethod.entries.associateWith { 1 }, workers = 1, capacity = 2)
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        assertTrue(quota.enqueue(a))
        assertFalse(quota.enqueue(a))
        assertTrue(quota.enqueue(b))
        assertFalse(quota.enqueue(UUID.randomUUID()))
        assertEquals(MailWork(a, MailLane.DAILY), quota.acquire())
        assertNull(quota.acquire())
        assertTrue(quota.allow(a, MailMethod.SEARCH))
        assertFalse(quota.allow(a, MailMethod.SEARCH))
        quota.remove(a, forgetBudget = false)
        assertFalse(quota.allow(a, MailMethod.SEARCH))
        quota.release(MailWork(a, MailLane.DAILY), SyncResult.PARTIAL)
        assertTrue(quota.enqueue(a))
        assertEquals(MailWork(b, MailLane.DAILY), quota.acquire())
        assertTrue(quota.allow(b, MailMethod.BODY))
        assertFalse(quota.allow(UUID.randomUUID(), MailMethod.SEARCH))
        clock.second += 60
        assertEquals(60L, quota.backlogAge())
        assertTrue(quota.allow(b, MailMethod.BODY))
    }
}
