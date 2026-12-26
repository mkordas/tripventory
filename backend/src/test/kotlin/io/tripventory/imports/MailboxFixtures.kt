package io.tripventory.imports

import io.tripventory.imports.application.mailbox.*
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

internal const val ITINERARY = "AB123 AAA BBB 2026-04-02 2026-04-03"
internal const val BOOKING = "SYNTH-V1 BOOKED ABC123 LEG1 - 1 ONE $ITINERARY"

internal class MailClock : Clock() {
    var second = Instant.parse("2026-01-02T00:00:00Z").epochSecond
    override fun instant(): Instant = Instant.ofEpochSecond(second)
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
}

internal fun metadata(
    second: Long, sender: String = "bookings@carrier.example", match: Boolean = true,
    excluded: Boolean = false, forwarded: Boolean = false, auth: MailAuthentication = MailAuthentication.ALIGNED
) = MailMetadata(second, sender, match, excluded, forwarded, auth, "1")

internal fun inline(text: String, type: String = "text/plain", depth: Int = 1, attached: Boolean = false) =
    InlineMail(type, depth, attached, text.byteInputStream())

internal class SyntheticMailbox(override val connection: UUID, val clock: MailClock) : MailboxPort {
    var high = "100"
    var listed: (ReceiptWindow, String?) -> MailPage<String> = { _, _ -> MailPage(listOf("SYNTH-MAIL")) }
    var events: (String, String?) -> MailPage<MailChange> = { _, _ -> MailPage(emptyList()) }
    var headers: (String) -> MailMetadata? = { metadata(clock.second - 1) }
    var payload: (String) -> InlineMail? = { inline(BOOKING) }
    var profile: () -> String = { high }
    val fetched = mutableListOf<String>()
    val checked = mutableListOf<String>()
    var cancelled = false
    var pages = 0

    override fun watermark(deadline: Long) = profile()
    override fun search(window: ReceiptWindow, token: String?, limit: Int, deadline: Long): MailPage<String> {
        check(limit == 100)
        pages++
        return listed(window, token)
    }
    override fun history(after: String, token: String?, limit: Int, deadline: Long): MailPage<MailChange> {
        check(limit == 100)
        pages++
        return events(after, token)
    }
    override fun metadata(id: String, window: ReceiptWindow, deadline: Long): MailMetadata? {
        checked.add(id)
        return headers(id)
    }
    override fun inline(id: String, revision: String, deadline: Long): InlineMail? {
        check(revision == "1")
        fetched.add(id)
        return payload(id)
    }
    override fun cancelOutstanding() { cancelled = true }
}
