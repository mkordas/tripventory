package io.tripventory.imports.application.mailbox

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal class CalendarEvent(
    val text: String, private val start: LocalDate?, private val end: LocalDate?, private val cancelled: Boolean
) {
    /** The calendar fields must tell the same story as the booking text. All-day DTEND is exclusive and never precedes DTSTART. */
    fun agrees(notice: MailNotice): Boolean {
        if (cancelled != (notice.suggestion.kind == NoticeKind.CANCELLED)) return false
        // Cancellation notices have no leg to compare, but cannot legitimize an invalid all-day interval.
        if (end != null && (start == null || end <= start)) return false
        val leg = notice.suggestion.leg ?: return true
        return start == leg.departure && (end == null || end == maxOf(leg.departure, leg.arrival).plusDays(1))
    }
}

/**
 * Strict allowlist for mailbox attachments. The manual import keeps its own lenient reader because the user
 * picks that file and checks every row. Unknown content fails the whole file. Nothing is fetched or run.
 */
internal object CalendarDocument {
    private const val MAX_LINES = 400
    private const val MAX_LINE = 1000
    private val property = Regex("""([A-Z-]{1,40})((?:;[A-Z-]{1,40}=[^;:"]{0,100}){0,4}):(.*)""")
    private val date = DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT)
    private val calendarFields = setOf("VERSION", "PRODID", "CALSCALE", "METHOD")
    private val eventFields = setOf("UID", "DTSTAMP", "SUMMARY", "DTSTART", "DTEND", "STATUS", "DESCRIPTION")
    private val active = setOf("ATTACH", "URL", "IMAGE", "CONFERENCE", "X-ALT-DESC")

    fun events(bytes: ByteArray): List<CalendarEvent> {
        val lines = unfold(decode(bytes))
        if (lines.first() != "BEGIN:VCALENDAR" || lines.last() != "END:VCALENDAR") throw BookingDocuments.unsupported()
        val calendar = mutableMapOf<String, String>()
        val events = mutableListOf<Map<String, String>>()
        var event: MutableMap<String, String>? = null
        for (line in lines.subList(1, lines.lastIndex)) {
            val open = event
            when {
                line == "BEGIN:VEVENT" && open == null -> event = mutableMapOf()
                line == "END:VEVENT" && open != null -> {
                    events += open
                    event = null
                    if (events.size > BookingDocuments.MAX_LEGS) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
                }
                line == "BEGIN:VALARM" -> throw DocumentRejected(MailOutcome.DOCUMENT_ACTIVE)
                else -> {
                    val (name, parameters, value) = property.matchEntire(line)?.destructured
                        ?: throw BookingDocuments.unsupported()
                    if (name in active) throw DocumentRejected(MailOutcome.DOCUMENT_ACTIVE)
                    val expected = if (name == "DTSTART" || name == "DTEND") ";VALUE=DATE" else ""
                    if (name !in (if (open == null) calendarFields else eventFields) || parameters != expected ||
                        (open ?: calendar).put(name, value) != null
                    ) throw BookingDocuments.unsupported()
                }
            }
        }
        val method = calendar["METHOD"] ?: "PUBLISH"
        if (event != null || calendar["VERSION"] != "2.0" || (calendar["CALSCALE"] ?: "GREGORIAN") != "GREGORIAN" ||
            method !in setOf("PUBLISH", "CANCEL")
        ) throw BookingDocuments.unsupported()
        return events.map { read(it, method == "CANCEL") }
    }

    private fun read(event: Map<String, String>, cancel: Boolean): CalendarEvent {
        val status = event["STATUS"] ?: if (cancel) "CANCELLED" else "CONFIRMED"
        if (status !in setOf("CONFIRMED", "CANCELLED") || cancel != (status == "CANCELLED")) throw BookingDocuments.unsupported()
        return CalendarEvent(
            event["DESCRIPTION"] ?: throw BookingDocuments.unsupported(),
            event["DTSTART"]?.let(::date), event["DTEND"]?.let(::date), cancel
        )
    }

    private fun date(value: String): LocalDate = try {
        LocalDate.parse(value, date)
    } catch (_: DateTimeException) {
        throw BookingDocuments.unsupported()
    }

    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().replace("\r\n", "\n")
    } catch (_: CharacterCodingException) {
        throw BookingDocuments.unsupported()
    }

    private fun unfold(text: String): List<String> {
        if (text.any { it.isISOControl() && it != '\n' && it != '\t' }) throw BookingDocuments.unsupported()
        val physical = text.removeSuffix("\n").split('\n')
        if (physical.size > MAX_LINES) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
        val lines = mutableListOf<StringBuilder>()
        for (line in physical) {
            if (line.startsWith(' ') || line.startsWith('\t')) {
                (lines.lastOrNull() ?: throw BookingDocuments.unsupported()).append(line, 1, line.length)
            } else lines += StringBuilder(line)
            if (lines.last().length > MAX_LINE) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
        }
        return lines.map { it.toString() }
    }
}
