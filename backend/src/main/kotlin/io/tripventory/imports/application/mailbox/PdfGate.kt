package io.tripventory.imports.application.mailbox

import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * First-party check of raw PDF bytes before any PDF library sees them. It looks at every byte, including
 * strings, comments and stream data, because a lenient reader can be steered to an object hidden in any of
 * them. A harmless file may be refused. The user then imports the booking by hand.
 */
internal object PdfGate {
    private const val MAX_EXPANDED = 8 * 1024 * 1024
    private const val MAX_STREAMS = 200
    private const val MAX_PAGES = 20
    private const val MAX_DICTIONARY = 4096
    private const val BLANK = "\u0000\t\n\u000c\r "
    private const val WS = """[\u0000\t\n\u000c\r ]*"""

    private val header = Regex("""%PDF-(?:1\.[0-7]|2\.0)[\r\n]""")
    private val name = Regex("""/([^\u0000\t\n\u000c\r ()<>\[\]{}/%]+)""")
    private val escape = Regex("#([0-9A-Fa-f]{2})")
    // One direct filter, alone or in a one-item array. References and chains do not match.
    private val filter = Regex("""/Filter$WS(?:/(\w+)$WS(?=/|>>)|\[$WS/(\w+)$WS])""")
    private val active = setOf(
        "JavaScript", "JS", "OpenAction", "AA", "Launch", "URI", "GoToR", "GoToE", "SubmitForm", "ImportData",
        "EmbeddedFile", "EmbeddedFiles", "Filespec", "AF", "RichMedia", "Rendition", "Movie", "Sound", "XFA", "AcroForm"
    )
    private val refused = setOf(
        "LZWDecode", "LZW", "ASCII85Decode", "A85", "ASCIIHexDecode", "AHx", "RunLengthDecode", "RL",
        "CCITTFaxDecode", "CCF", "JBIG2Decode", "JPXDecode", "Crypt", "Fl", "FFilter"
    )
    private val counted = active + refused +
        setOf("Encrypt", "Page", "FlateDecode", "Filter", "F", "DecodeParms", "DP")

    fun check(bytes: ByteArray) = Inspection(bytes).run()

    /** Counts only the names that matter, with #xx escapes resolved, so memory stays bounded. */
    private fun names(text: String): Map<String, Int> {
        val found = mutableMapOf<String, Int>()
        for (match in name.findAll(text)) {
            val raw = match.groupValues[1]
            val value = if ('#' !in raw) raw else escape.replace(raw) {
                Regex.escapeReplacement(it.groupValues[1].toInt(16).toChar().toString())
            }
            if (value in counted) found.merge(value, 1, Int::plus)
        }
        return found
    }

    private class Inspection(private val bytes: ByteArray) {
        private val raw = String(bytes, Charsets.ISO_8859_1)
        private var budget = MAX_EXPANDED
        private var pages = 0
        private var compressed = 0

        fun run() {
            if (!header.matchesAt(raw, 0) || !raw.trimEnd { it in BLANK }.endsWith("%%EOF")) throw BookingDocuments.unsupported()
            val names = names(raw)
            inspect(names)
            expand()
            // Every declared compressed stream must be one we expanded and inspected ourselves.
            if ((names["FlateDecode"] ?: 0) != compressed) throw BookingDocuments.unsupported()
        }

        private fun inspect(names: Map<String, Int>) {
            if ("Encrypt" in names) throw DocumentRejected(MailOutcome.DOCUMENT_ENCRYPTED)
            if (names.keys.any { it in active }) throw DocumentRejected(MailOutcome.DOCUMENT_ACTIVE)
            if (names.keys.any { it in refused }) throw BookingDocuments.unsupported()
            pages += names["Page"] ?: 0
            if (pages > MAX_PAGES) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
        }

        private fun expand() {
            var streams = 0
            var index = raw.indexOf("stream")
            while (index >= 0) {
                var end = index
                while (end > 0 && raw[end - 1] in BLANK) end--
                if (raw.startsWith(">>", end - 2)) {
                    val opening = raw.lastIndexOf("obj", end)
                    if (opening < 0 || end - opening > MAX_DICTIONARY) throw BookingDocuments.unsupported()
                    if (++streams > MAX_STREAMS) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
                    val start = when {
                        raw.startsWith("\r\n", index + 6) -> index + 8
                        raw.startsWith("\n", index + 6) -> index + 7
                        else -> throw BookingDocuments.unsupported()
                    }
                    if (isCompressed(raw.substring(opening, end))) {
                        compressed++
                        inflate(start)
                    }
                }
                index = raw.indexOf("stream", index + 6)
            }
        }

        private fun isCompressed(dictionary: String): Boolean {
            val names = names(dictionary)
            // An external file, or a predictor that interleaves bytes, would escape this inspection.
            // No exception for cross-reference streams: their label is only the file's own claim.
            if ("F" in names || "DecodeParms" in names || "DP" in names) throw BookingDocuments.unsupported()
            if ("Filter" !in names) return false
            val groups = filter.find(dictionary)?.groupValues
            if (groups == null || names["Filter"] != 1) throw BookingDocuments.unsupported()
            return when (groups[1] + groups[2]) {
                "FlateDecode" -> true
                "DCTDecode" -> false
                else -> throw BookingDocuments.unsupported()
            }
        }

        private fun inflate(start: Int) {
            val inflater = Inflater()
            val content = StringBuilder()
            try {
                inflater.setInput(bytes, start, bytes.size - start)
                val buffer = ByteArray(16 * 1024)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (count == 0 && !inflater.finished()) throw BookingDocuments.unsupported()
                    budget -= count
                    if (budget < 0) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
                    content.append(String(buffer, 0, count, Charsets.ISO_8859_1))
                }
                var end = start + inflater.bytesRead.toInt()
                if (raw.startsWith("\r", end)) end++
                if (raw.startsWith("\n", end)) end++
                if (!raw.startsWith("endstream", end)) throw BookingDocuments.unsupported()
            } catch (_: DataFormatException) {
                throw BookingDocuments.unsupported()
            } finally {
                inflater.end()
            }
            val names = names(content.toString())
            inspect(names)
            if ("FlateDecode" in names) throw BookingDocuments.unsupported()
        }
    }
}
