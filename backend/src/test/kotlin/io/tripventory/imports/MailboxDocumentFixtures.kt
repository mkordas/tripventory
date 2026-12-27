package io.tripventory.imports

import io.tripventory.imports.application.mailbox.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.Deflater

internal const val LEG_ONE = BOOKING
internal const val LEG_TWO = "SYNTH-V1 BOOKED ABC123 LEG2 - 1 ONE AB124 BBB AAA 2026-04-10 2026-04-10"

internal fun event(
    text: String = LEG_ONE, start: String = "20260402", end: String? = "20260404", extra: List<String> = emptyList()
) = listOf("BEGIN:VEVENT", "UID:SYNTH-1", "DTSTAMP:20260101T000000Z", "SUMMARY:SYNTH", "DTSTART;VALUE=DATE:$start") +
    listOfNotNull(end?.let { "DTEND;VALUE=DATE:$it" }) + extra + listOf("DESCRIPTION:$text", "END:VEVENT")

internal val secondEvent = event(LEG_TWO, "20260410", "20260411")

internal fun calendar(vararg events: List<String>, head: List<String> = emptyList()) =
    (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:SYNTH") + head + events.flatMap { it } + "END:VCALENDAR")
        .joinToString("\r\n", postfix = "\r\n").encodeToByteArray()

internal fun deflate(content: ByteArray, level: Int = 9): ByteArray {
    val deflater = Deflater(level)
    deflater.setInput(content)
    deflater.finish()
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
    deflater.end()
    return out.toByteArray()
}

/** A minimal invented PDF. [text] is the page stream that the fake reader returns line by line. */
internal fun pdf(
    text: ByteArray = LEG_ONE.encodeToByteArray(), extra: String = "",
    dictionary: String = "<< /Filter /FlateDecode >>", data: ByteArray = deflate(text)
): ByteArray = ByteArrayOutputStream().apply {
    fun put(value: String) = write(value.toByteArray(Charsets.ISO_8859_1))
    put("%PDF-1.7\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
    put("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n3 0 obj\n<< /Type /Page /Contents 4 0 R >>\nendobj\n$extra")
    put("4 0 obj\n$dictionary\nstream\n")
    write(data)
    put("\nendstream\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n")
}.toByteArray()

/** Fake adapter. It understands only the fixture above and stays in test sources. */
internal class FakePdfText : PdfTextReader {
    var calls = 0
    var lines: (ByteArray) -> List<String> = { document ->
        val raw = String(document, Charsets.ISO_8859_1)
        val start = raw.lastIndexOf(">>\nstream\n") + 10
        java.util.zip.InflaterInputStream(document.inputStream(start, document.size - start))
            .readBytes().decodeToString().lines()
    }
    override fun lines(document: ByteArray): List<String> {
        calls++
        return lines.invoke(document)
    }
}

internal fun part(
    id: String, size: Int, type: String = "text/calendar", name: String = "booking.ics", depth: Int = 1, embedded: Boolean = false
) = MailPart(id, type, name, size.toLong(), depth, embedded)

internal fun pdfPart(id: String, size: Int) = part(id, size, "application/pdf", "booking.pdf")

/** The optional capability. The plain [SyntheticMailbox] has no way to list or open an attachment. */
internal class SyntheticAttachments(val inbox: SyntheticMailbox) : AttachmentPort, MailboxPort by inbox {
    var files: (String) -> Map<MailPart, ByteArray>? = { emptyMap() }
    var stream: (ByteArray) -> InputStream? = { it.inputStream() }
    val listed = mutableListOf<String>()
    val opened = mutableListOf<String>()

    override fun parts(id: String, revision: String, deadline: Long): List<MailPart>? {
        check(revision == "1")
        listed += id
        return files(id)?.keys?.toList()
    }

    override fun open(id: String, revision: String, part: String, limit: Int, deadline: Long): InputStream? {
        check(revision == "1")
        opened += "$id/$part"
        return files(id)?.entries?.single { it.key.id == part }?.value?.let(stream)
    }
}
