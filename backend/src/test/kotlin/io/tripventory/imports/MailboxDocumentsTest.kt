package io.tripventory.imports

import io.tripventory.imports.application.mailbox.*
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.test.*

class MailboxDocumentsTest {
    private val airports = mapOf("AAA" to UUID.randomUUID(), "BBB" to UUID.randomUUID())
    private val template = MailboxTemplate { code, _ -> airports[code] }
    private val reader = FakePdfText()
    private val documents = BookingDocuments(template, reader)
    private val mail = metadata(10)

    private fun ics(bytes: ByteArray) = documents.read(DocumentType.CALENDAR, bytes.inputStream(), mail)
    private fun pdfRead(bytes: ByteArray) = documents.read(DocumentType.PDF, bytes.inputStream(), mail)
    private fun combine(vararg reads: DocumentRead) =
        documents.combine("SYNTH", DocumentSelection(emptyList()), reads.toList())
    private fun legs(record: MailRecord) = listOfNotNull(record.extraction.notice) + record.more

    @Test
    fun `only small direct attachments with matching type and name are ever selected`() {
        val accepted = listOf(
            part("1", 10), part("2", 10, "Text/Calendar; charset=UTF-8; method=PUBLISH", "Booking.ICS"), pdfPart("3", 10)
        )
        assertEquals(listOf("1", "2", "3"), documents.select(accepted).files.map { it.part })
        val ignored = listOf(
            part("a", 10, "application/octet-stream", "booking.pdf"), part("b", 10, "application/pdf", "booking.ics"),
            part("c", 10, "text/html", "booking.ics"), part("d", 10, "application/pdf", "booking.pdf.exe"),
            part("e", 10, "application/zip", "booking.zip"), part("f", 10, "message/rfc822", "booking.eml"),
            part("g", 10, name = "../booking.ics"), part("h", 10, name = "booking\u202e.ics"), part("i", 10, name = "a\r\n.ics"),
            part("j", 10, "text/calendar; charset=utf-7"), part("k", 10, depth = 9), part("l", 10, embedded = true),
            part("m", 10, "application/pdf, text/calendar", "booking.pdf"), part("n", 10, name = "a".repeat(200) + ".ics")
        )
        val none = documents.select(ignored)
        assertTrue(none.files.isEmpty())
        assertNull(none.failure)
        assertEquals(MailOutcome.UNSUPPORTED, documents.combine("SYNTH", none, emptyList()).extraction.outcome)
        for (excess in listOf(
            List(5) { part("$it", 10) }, List(51) { part("$it", 10, "image/png", "logo.png") }, listOf(part("1", 64 * 1024 + 1)),
            listOf(part("1", -1)), List(3) { pdfPart("$it", 2 * 1024 * 1024) }
        )) {
            val selection = documents.select(excess)
            assertTrue(selection.files.isEmpty())
            assertEquals(MailOutcome.DOCUMENT_OVERSIZE, documents.combine("SYNTH", selection, emptyList()).extraction.outcome)
        }
        // Without an approved PDF reader the file is not even requested, and the gap stays visible.
        val closed = BookingDocuments(template)
        val selection = closed.select(listOf(pdfPart("1", 10)))
        assertTrue(selection.files.isEmpty())
        assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, closed.combine("SYNTH", selection, emptyList()).extraction.outcome)
    }

    @Test
    fun `calendar accepts folded multi-leg bookings and all-day exclusive ends`() {
        val folded = calendar(event("SYNTH-V1 BOOKED ABC123\r\n  LEG1 - 1 ONE $ITINERARY"), secondEvent, head = listOf("METHOD:PUBLISH"))
        val read = ics(folded)
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, read.outcome)
        assertEquals(listOf("LEG1", "LEG2"), read.notices.map { it.segment })
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, ics(calendar(event(end = null))).outcome)
        // Crossing the date line can land the day before departure. The calendar entry still spans one day.
        val dateLine = event(LEG_ONE.replace("2026-04-03", "2026-04-01"), end = "20260403")
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, ics(calendar(dateLine)).outcome)
        val cancelled = ics(calendar(event("SYNTH-V1 CANCELLED ABC123 LEG1 - 2 ONE", extra = listOf("STATUS:CANCELLED")), head = listOf("METHOD:CANCEL")))
        assertEquals(NoticeKind.CANCELLED, cancelled.notices.single().suggestion.kind)
        assertNull(cancelled.notices.single().suggestion.leg)
    }

    @Test
    fun `cancellations still require an internally consistent optional all-day interval`() {
        for (segment in listOf("LEG1", "ALL")) {
            val text = "SYNTH-V1 CANCELLED ABC123 $segment - 2 ONE"
            val status = listOf("STATUS:CANCELLED")
            val method = listOf("METHOD:CANCEL")
            fun cancelled(lines: List<String>) = ics(calendar(lines, head = method))
            assertEquals(MailOutcome.DOCUMENT_PROPOSED, cancelled(event(text, extra = status)).outcome)
            assertEquals(MailOutcome.DOCUMENT_PROPOSED, cancelled(event(text, end = null, extra = status)
                .filterNot { it.startsWith("DTSTART;") }).outcome)
            for (invalid in listOf(
                event(text, end = "20260402", extra = status),
                event(text, end = "20260401", extra = status),
                event(text, extra = status).filterNot { it.startsWith("DTSTART;") },
            )) {
                val read = cancelled(invalid)
                assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, read.outcome)
                assertTrue(read.notices.isEmpty())
            }
        }
    }

    @Test
    fun `calendar refuses malformed contradictory active and oversized input`() {
        val unsupported = listOf(
            ByteArray(0), "BEGIN:VCALENDAR".encodeToByteArray(), calendar(), calendar(event()).copyOf(60),
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + calendar(event()),
            calendar(event()) + byteArrayOf(0xC3.toByte()), calendar(event(extra = listOf("X-A:\u0000"))),
            calendar(event(start = "20260403")), calendar(event(end = "20260403")), calendar(event(start = "20260231")),
            calendar(event(extra = listOf("STATUS:CANCELLED"))), calendar(event(), head = listOf("METHOD:CANCEL")),
            calendar(event(), head = listOf("METHOD:REQUEST")), calendar(event(extra = listOf("RRULE:FREQ=DAILY"))),
            calendar(event(extra = listOf("STATUS:TENTATIVE"))), calendar(event(extra = listOf("ATTENDEE:mailto:test@example.invalid"))),
            calendar(event(extra = listOf("UID:SYNTH-2"))), calendar(event("$LEG_ONE Passenger TEST")),
            calendar(event(LEG_ONE.replace("AAA", "ZZZ"))), calendar(event(extra = listOf("BEGIN:VEVENT"))),
            calendar(event(extra = listOf("BEGIN:VTIMEZONE"))), calendar(event("https://carrier.example/booking"))
        )
        unsupported.forEachIndexed { index, bytes ->
            val read = ics(bytes)
            assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, read.outcome, "case $index")
            assertTrue(read.notices.isEmpty())
        }
        for (line in listOf("ATTACH:https://carrier.example/x", "URL:https://carrier.example", "BEGIN:VALARM", "X-ALT-DESC:<script>")) {
            assertEquals(MailOutcome.DOCUMENT_ACTIVE, ics(calendar(event(extra = listOf(line)))).outcome, line)
        }
        for (bytes in listOf(
            calendar(*Array(9) { event() }), calendar(event(extra = listOf("X" + " ".repeat(1001)))),
            calendar(event(extra = List(500) { " a" })), ByteArray(64 * 1024 + 1) { 'A'.code.toByte() }
        )) assertEquals(MailOutcome.DOCUMENT_OVERSIZE, ics(bytes).outcome)
    }

    @Test
    fun `pdf gate stops encrypted active and disguised files before any reader runs`() {
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, pdfRead(pdf("$LEG_ONE\n$LEG_TWO".encodeToByteArray())).outcome)
        assertEquals(1, reader.calls)
        val ordinary = "8 0 obj\n[1 -2.5 .5 true null (a \\( b (c)) <4F 4B> /N#61me 3 0 R << /K [4 0 R] >>]\nendobj\n" +
            "xref\n0 1\n0000000000 65535 f\n%comment\n"
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, pdfRead(pdf(extra = ordinary, dictionary = "<< /Length 9 0 R /Fil#74er [ /FlateDecode ] >>")).outcome)
        assertEquals(2, reader.calls)
        // Two MiB of tiny strings or comments must stay far below the five-second limit.
        for (many in listOf("8 0 obj\n[${"()".repeat(1_000_000)}]\nendobj\n", "%\n".repeat(1_000_000))) {
            assertEquals(MailOutcome.DOCUMENT_PROPOSED, pdfRead(pdf(extra = many)).outcome)
        }
        assertEquals(4, reader.calls)
        val stream = "9 0 obj\n%s\nstream\n%s\nendstream\nendobj\n"
        fun hidden(text: String) = stream.format("<< /Filter /FlateDecode >>", String(deflate(text.encodeToByteArray()), Charsets.ISO_8859_1))
        // Compression level 0 leaves the text readable in the raw file.
        fun stored(text: String) = stream.format("<< /Filter /FlateDecode >>", String(deflate(text.toByteArray(Charsets.ISO_8859_1), 0), Charsets.ISO_8859_1))
        val zipped = String(deflate("SYNTH".encodeToByteArray()), Charsets.ISO_8859_1)
        val flate = "<< /Filter /FlateDecode >>"
        val cases = mapOf(
            MailOutcome.DOCUMENT_ENCRYPTED to listOf(
                // Some readers skip one byte after a short escape, whatever it is.
                pdf(extra = stored("<< /Encry#7 t 8 0 R >>")), pdf(extra = stored("<< /Encry#7/t 8 0 R >>")),
                pdf(extra = stored("<< /Encry#7\u0085t 8 0 R >>")), pdf(extra = hidden("<< /Encry#7 t 8 0 R >>")),
                pdf(extra = stored("#4/Encry#7 t")),
                pdf(extra = stored("/N#4/Encry#7 t")),
                pdf(extra = "<< /Encrypt 8 0 R >>\n"), pdf(extra = "<< /Encr#79pt 8 0 R >>\n")),
            MailOutcome.DOCUMENT_ACTIVE to listOf(
                pdf(extra = "<< /OpenAction << /S /JavaScript /JS (x) >> >>\n"), pdf(extra = "<< /S /J#61vaScript >>\n"),
                pdf(extra = "<< /S /URI /URI (https://carrier.example) >>\n"), pdf(extra = "<< /S /Launch >>\n"),
                pdf(extra = "8 0 obj\n<< /Subtype /Link /Dest [3 0 R /Fit] >>\nendobj\n"),
                pdf(extra = "<< /Subtype /L#69nk /Dest [3 0 R /Fit] >>\n"),
                pdf(extra = "<< /Type /Action /S /GoTo /D [3 0 R /Fit] >>\n"),
                pdf(extra = "<< /S /GoTo /D [3 0 R /Fit] >>\n"),
                pdf(extra = "<< /S /Named /N /NextPage >>\n"),
                pdf(extra = "<< /A << /S /Hide /T (field) >> >>\n"),
                pdf(extra = "<< /S /SetOCGState /State [/OFF 3 0 R] >>\n"),
                pdf(extra = "<< /S /ResetForm >>\n"),
                pdf(extra = "<< /S /RichMediaExecute >>\n"),
                pdf(extra = "<< /S /GoTo3DView >>\n"),
                pdf(extra = "<< /S /Thread >>\n"), pdf(extra = "<< /S /Trans >>\n"),
                pdf(extra = "<< /A 8 0 R >>\n"),
                pdf(extra = "<< /D#65st [3 0 R /Fit] >>\n"),
                pdf(extra = "<< /Type /EmbeddedFile >>\n"), pdf(extra = "% /JavaScript in a comment\n"),
                pdf(extra = "(/JavaScript in a string)\n"), pdf(extra = hidden("<< /S /JavaScript >>")),
                pdf(extra = "8 0 obj\n<< /Subtype /FileAttachment >>\nendobj\n"), pdf(extra = "<< /EF << /X 7 0 R >> >>\n"),
                pdf(extra = "<< /J#00 (x) /JS#00 (x) >>\n"), pdf(extra = "<< /OpenAction#00 1 >>\n"),
                pdf("<< /AA 1 0 R >>".encodeToByteArray())
            ),
            MailOutcome.DOCUMENT_UNSUPPORTED to listOf(
                ByteArray(0), "MZ".encodeToByteArray() + pdf(), pdf() + "PK".encodeToByteArray(), pdf().copyOf(120),
                "%PDF-9.9\n%%EOF".encodeToByteArray(), pdf(data = "not deflate".encodeToByteArray()),
                pdf(data = deflate(LEG_ONE.encodeToByteArray()).copyOf(20)),
                pdf(dictionary = "<< /Filter [/FlateDecode /FlateDecode] >>"), pdf(dictionary = "<< /Filter /LZWDecode >>"),
                pdf(dictionary = "<< /Filter 5 0 R >>"), pdf(dictionary = "<< /X (obj) /Filter /FlateDecode /Y (obj) >>"),
                pdf(dictionary = "<< /F (other.pdf) /Filter /FlateDecode >>"),
                pdf(dictionary = "<< /Filter /FlateDecode /DecodeParms << /Predictor 12 >> >>"),
                pdf(dictionary = "<< /Type /XRef /Filter /FlateDecode /DecodeParms << /Predictor 12 >> >>"),
                // Readers that end names at NUL or guess malformed escapes must not see another key.
                pdf(dictionary = "<< /Filter#00x /FlateDecode#00x >>"), pdf(dictionary = "<< /Filter#00x /X >>"),
                pdf(dictionary = "<< /Filter /FlateDecode /Decode#5Zarms << /X 12 >> >>"), pdf(extra = "<< /X#2F 1 >>\n"),
                pdf(extra = "<< /X# 1 >>\n"), pdf(extra = "<< /#5Zage 1 >>\n"),
                // Objects hidden in a string or a raw stream could give the reader another dictionary.
                pdf(extra = "8 0 obj\n<< >>\nstream\n4 0 obj << /Z (\nendstream\nendobj\n"),
                pdf(extra = "8 0 obj\n<< >>\nstream\n4 0%c\nobj << /Z (\nendstream\nendobj\n"),
                pdf(extra = stored("4 0 obj << /Z (")), pdf(extra = stored("4 -obj << /Z (")), pdf(extra = stored("4 +obj << /Z (")),
                pdf(extra = stored("xref\n0 1\n")), pdf(extra = stored("trailer\n<< /Root 1 0 R >>")), pdf(extra = "% trailer\n"),
                pdf(extra = stream.format("<< >>", "x")), pdf(extra = "8 0 obj\n(xref)\nendobj\n"),
                pdf(dictionary = "<< /Type /ObjStm /Filter /FlateDecode >>"),
                pdf(dictionary = "<< /N 1 /First 4 /Filter /FlateDecode >>"),
                // One object counted twice must not make room for a stream that is never inspected.
                pdf(
                    extra = "7 0 obj\n$flate\nstream\n$zipped\nendstream\n>>\nstream\n$zipped\nendstream\nendobj\n",
                    dictionary = "$flate %c"
                ),
                pdf(dictionary = "<< /DecodeParms << /Predictor 12 >> /X (obj) /Filter /FlateDecode >>"),
                pdf(dictionary = "<< /F (other.pdf) /X (obj) /Filter /FlateDecode >>"),
                pdf(dictionary = "<< /X (4 0 obj <<) /Filter /FlateDecode >>"), pdf(extra = "% 4 0 obj << /X 1\n"),
                pdf(extra = "8 0 obj\n(stream)\nendobj\n"), pdf(extra = "8 0 obj\n<< /X 1\nendobj\n"),
                pdf(extra = "8 0 obj\n(open\nendobj\n"), pdf(extra = "8 0 obj\n${"[".repeat(40)}${"]".repeat(40)}\nendobj\n"),
                pdf(extra = "8 0 obj\n<< /X 1 /X 2 >>\nendobj\n"), pdf(extra = "loose words\n"),
                pdf(dictionary = "<< /Filter /DCTDecode >>"), pdf(dictionary = "<< /Filter [/DCTDecode] >>"),
                pdf(dictionary = "<< /Filter /FlateDecode >> % note"), pdf(dictionary = "<< /Fil#74er /LZW#44ecode >>"),
                pdf(extra = hidden("<< /Filter /FlateDecode >>")), pdf(extra = "<< /X /FlateDecode >>\n")
            ),
            MailOutcome.DOCUMENT_OVERSIZE to listOf(
                pdf(extra = "<< /Type /Page >>\n".repeat(20)), pdf(extra = "<< /Contents 4 0 R >>\n".repeat(20)),
                pdf(extra = hidden("<< /Type /Page >>\n".repeat(20))),
                pdf(extra = hidden("x").repeat(200)), ByteArray(2 * 1024 * 1024 + 1)
            )
        )
        for ((outcome, files) in cases) files.forEachIndexed { index, file ->
            assertEquals(outcome, pdfRead(file).outcome, "$outcome case $index")
        }
        assertEquals(4, reader.calls)
    }

    @Test
    fun `decompression bombs stop at the shared expansion budget`() {
        val zeros = deflate(ByteArray(9 * 1024 * 1024))
        assertTrue(zeros.size < 16 * 1024)
        assertEquals(MailOutcome.DOCUMENT_OVERSIZE, pdfRead(pdf(data = zeros)).outcome)
        // Many streams share one budget, so splitting a bomb does not help.
        val part = String(deflate(ByteArray(3 * 1024 * 1024)), Charsets.ISO_8859_1)
        val split = "9 0 obj\n<< /Filter /FlateDecode >>\nstream\n$part\nendstream\nendobj\n".repeat(3)
        assertEquals(MailOutcome.DOCUMENT_OVERSIZE, pdfRead(pdf(extra = split)).outcome)
        assertEquals(0, reader.calls)
    }

    @Test
    fun `reader failures and hangs stay generic and stuck work cannot pile up`() {
        reader.lines = { error("SYNTH ABC123 must not escape") }
        assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, pdfRead(pdf()).outcome)
        reader.lines = { throw StackOverflowError() }
        assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, pdfRead(pdf()).outcome)
        reader.lines = { listOf("$LEG_ONE<script>") }
        assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, pdfRead(pdf()).outcome)
        reader.lines = { List(9) { LEG_ONE } }
        assertEquals(MailOutcome.DOCUMENT_OVERSIZE, pdfRead(pdf()).outcome)
        val release = CountDownLatch(1)
        reader.lines = {
            while (release.count > 0) runCatching { release.await() }
            listOf(LEG_ONE)
        }
        val limited = BookingDocuments(template, reader, timeoutMillis = 100, workers = 1)
        try {
            assertEquals(MailOutcome.DOCUMENT_TIMEOUT, limited.read(DocumentType.PDF, pdf().inputStream(), mail).outcome)
            // Later files count as unread. They must not stall ordinary sync behind the stuck reader.
            assertEquals(MailOutcome.DOCUMENT_TIMEOUT, limited.read(DocumentType.CALENDAR, calendar(event()).inputStream(), mail).outcome)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `sequential completed and rejected parses never consume the next reader slot`() {
        val serial = BookingDocuments(template, reader, workers = 1)
        val valid = calendar(event())
        val invalid = calendar(event(end = "20260402"))
        repeat(64) {
            assertEquals(MailOutcome.DOCUMENT_PROPOSED, serial.read(DocumentType.CALENDAR, valid.inputStream(), mail).outcome)
            assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, serial.read(DocumentType.CALENDAR, invalid.inputStream(), mail).outcome)
        }
    }

    @Test
    fun `a saturated reader returns unread without waiting for a parser slot`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        reader.lines = {
            entered.countDown()
            release.await()
            listOf(LEG_ONE)
        }
        val limited = BookingDocuments(template, reader, timeoutMillis = 20_000, workers = 1)
        val first = FutureTask { limited.read(DocumentType.PDF, pdf().inputStream(), mail) }
        val second = FutureTask { limited.read(DocumentType.CALENDAR, calendar(event()).inputStream(), mail) }
        Thread.ofPlatform().daemon().start(first)
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS), "The first reader must own the only slot")
            Thread.ofPlatform().daemon().start(second)
            // The original 20-second slot wait could not finish while the first reader is held.
            assertEquals(MailOutcome.DOCUMENT_TIMEOUT, second.get(5, TimeUnit.SECONDS).outcome)
            assertFalse(first.isDone)
        } finally {
            second.cancel(true)
            release.countDown()
        }
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, first.get(5, TimeUnit.SECONDS).outcome)
    }

    @Test
    fun `copies collapse while contradictory or unlabelled legs stay separate and lose their identity`() {
        val calendar = ics(calendar(event(), secondEvent))
        val copies = legs(combine(calendar, pdfRead(pdf("$LEG_ONE\n$LEG_TWO".encodeToByteArray()))))
        assertEquals(listOf<String?>("LEG1", "LEG2"), copies.map { it.segment })
        assertTrue(copies.all { it.suggestion.attachment && it.suggestion.unread == 0 })

        for (other in listOf(
            LEG_ONE.replace("2026-04-02 2026-04-03", "2026-04-03 2026-04-03"), LEG_ONE.replace("LEG1", "LEG9"),
            LEG_TWO.replace("LEG2", "-"), LEG_ONE.replace("ABC123", "XYZ456")
        )) {
            val unclear = legs(combine(ics(calendar(event())), pdfRead(pdf(other.encodeToByteArray()))))
            assertEquals(listOf<String?>(null, null), unclear.map { it.segment }, other)
        }
        val rebooked = "SYNTH-V1 REBOOKED ABC123 LEG2 LEG1 2 ONE AB124 BBB AAA 2026-04-10 2026-04-10"
        val rival = "SYNTH-V1 REBOOKED ABC123 LEG3 LEG1 2 ONE AB125 AAA BBB 2026-04-12 2026-04-12"
        for (other in listOf(LEG_ONE, rival)) {
            val competing = legs(combine(pdfRead(pdf("$rebooked\n$other".encodeToByteArray()))))
            assertEquals(2, competing.size)
            assertTrue(competing.all { it.segment == null && it.replaces == null }, other)
        }
        val partial = combine(ics(calendar(event())), DocumentRead(MailOutcome.DOCUMENT_ENCRYPTED))
        assertEquals(1, partial.extraction.notice?.suggestion?.unread)
        assertEquals("LEG1", partial.extraction.notice?.segment)
        val whole = pdfRead(pdf("SYNTH-V1 CANCELLED ABC123 ALL - 2 ONE".encodeToByteArray()))
        assertEquals(MailOutcome.DOCUMENT_PROPOSED, combine(whole).extraction.outcome)
        val mixed = combine(calendar, whole)
        assertEquals(MailOutcome.DOCUMENT_UNSUPPORTED, mixed.extraction.outcome)
        assertTrue(legs(mixed).isEmpty())
    }

    @Test
    fun `unverified senders and the inline path never reach attachment parsing`() {
        val attached = inline(LEG_ONE, attached = true)
        assertTrue(documents.eligible(mail, attached))
        assertFalse(documents.eligible(metadata(10, auth = MailAuthentication.UNKNOWN), attached))
        assertFalse(documents.eligible(mail, inline(LEG_ONE)))
        assertFalse(documents.eligible(mail, inline(LEG_ONE, depth = 9, attached = true)))
        assertEquals(MailOutcome.UNSUPPORTED, template.extract(mail, attached).outcome)
        assertFalse(AttachmentPort::class.java.isInstance(SyntheticMailbox(UUID.randomUUID(), MailClock())))
    }
}
