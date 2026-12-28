package io.tripventory.imports.application.mailbox

import io.tripventory.intelligence.application.FlightProposal
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.StagedProposal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal enum class NoticeKind { BOOKED, REBOOKED, CANCELLED }
/**
 * Persisted by name. The DOCUMENT prefix lets withdrawn attachment access erase exactly its own results.
 * DOCUMENT_LEG marks further legs, whose rows exist only because of an attachment.
 */
internal enum class MailOutcome {
    PROPOSED, UNSUPPORTED, OVERSIZE, GONE,
    DOCUMENT_PROPOSED, DOCUMENT_LEG, DOCUMENT_UNSUPPORTED, DOCUMENT_OVERSIZE, DOCUMENT_TIMEOUT, DOCUMENT_ENCRYPTED, DOCUMENT_ACTIVE
}
internal enum class ReviewLink { SEPARATE, RELATED, POSSIBLE_MATCH }

internal data class MailLeg(
    val origin: UUID, val destination: UUID, val number: String,
    val departure: LocalDate, val arrival: LocalDate
)

internal data class MailSuggestion(
    val kind: NoticeKind,
    val leg: MailLeg?,
    val authenticated: Boolean,
    val wholeBooking: Boolean,
    val link: ReviewLink = ReviewLink.SEPARATE,
    val related: List<UUID> = emptyList(),
    /** Read from an attachment under its separate opt-in. */
    val attachment: Boolean = false,
    /** Other supported attachments of this message that could not be read. */
    val unread: Int = 0
)

/** Immutable Tier C version. A change can be reviewed even without a new itinerary. */
internal class MailReview(
    val id: UUID, val created: Instant, val suggestion: MailSuggestion, val historical: Boolean = false
) {
    val requiresPassengerConfirmation = true
    fun flight(): StagedProposal? = suggestion.leg?.let {
        StagedProposal(
            id, ProposalSource.BOOKING, null,
            FlightProposal(it.origin, it.destination, it.departure, it.arrival, flightNumber = it.number),
            created
        )
    }
}

/** Transient only. Identifiers never cross the persistence boundary in plaintext. */
internal class MailNotice(
    val suggestion: MailSuggestion,
    val reference: String?,
    val segment: String?,
    val replaces: String?,
    val order: Long?,
    val group: Boolean
)

internal class MailExtraction(val outcome: MailOutcome, val notice: MailNotice? = null)

/**
 * Version 1 accepts only this synthetic issuer and its exact, single-leg, date-only template.
 * The catalogue lookup is injected by the fake harness. No generic MIME/HTML or name parsing.
 */
internal class MailboxTemplate(private val airport: (String, LocalDate) -> UUID?) {
    fun eligible(meta: MailMetadata, window: ReceiptWindow): Boolean =
        window.templateVersion == VERSION && meta.currentQueryMatch && !meta.spamOrTrash &&
            meta.receivedSecond in window.from until window.until &&
            meta.from.matches(sender) && !meta.forwarded && meta.authentication != MailAuthentication.FAILED

    fun extract(meta: MailMetadata, body: InlineMail): MailExtraction = body.decoded.use { stream ->
        if (body.depth !in 0..8 || body.attachmentOrEmbedded || body.contentType != "text/plain") return unsupported
        val bytes = stream.readNBytes(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) return MailExtraction(MailOutcome.OVERSIZE)
        val notice = notice(meta, bytes.decodeToString()) ?: return unsupported
        MailExtraction(MailOutcome.PROPOSED, notice)
    }

    /** The one booking grammar, shared by inline text and attachment text. Null means unsupported. */
    fun notice(meta: MailMetadata, text: String): MailNotice? {
        val fields = template.matchEntire(text)?.groupValues ?: return null
        val kind = NoticeKind.valueOf(fields[1])
        val whole = fields[3] == "ALL"
        if (whole && kind != NoticeKind.CANCELLED) return null
        val leg = if (kind == NoticeKind.CANCELLED) {
            if (fields[7].isNotEmpty()) return null
            null
        } else {
            val departure = date(fields[10]) ?: return null
            val arrival = date(fields[11]) ?: return null
            if (arrival < departure.minusDays(1) || arrival > departure.plusDays(2)) return null
            val origin = airport(fields[8], departure) ?: return null
            val destination = airport(fields[9], arrival) ?: return null
            if (origin == destination) return null
            MailLeg(origin, destination, fields[7], departure, arrival)
        }
        return MailNotice(
            MailSuggestion(kind, leg, meta.authentication == MailAuthentication.ALIGNED, whole),
            fields[2].takeUnless { it == "-" }, fields[3].takeUnless { it == "-" || whole },
            fields[4].takeUnless { it == "-" }, fields[5].toLongOrNull(), fields[6] == "GROUP"
        )
    }

    private fun date(value: String) = try {
        LocalDate.parse(value)
    } catch (_: java.time.DateTimeException) {
        null
    }

    companion object {
        const val VERSION = 1
        const val MAX_BYTES = 256 * 1024
        private val sender = Regex("(?i:bookings@carrier[.]example)")
        private val unsupported = MailExtraction(MailOutcome.UNSUPPORTED)
        private val template = Regex(
            """SYNTH-V1 (BOOKED|REBOOKED|CANCELLED) ([A-Z0-9]{6}|-) ([A-Z0-9]{1,12}|-) """ +
                """([A-Z0-9]{1,12}|-) ([0-9]{1,18}|-) (ONE|GROUP)""" +
                """(?: ([A-Z]{2}[0-9]{1,4}) ([A-Z]{3}) ([A-Z]{3}) (\d{4}-\d\d-\d\d) (\d{4}-\d\d-\d\d))?"""
        )
    }
}
