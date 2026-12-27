package io.tripventory.imports.application.mailbox

import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * First-party check of raw PDF bytes before any PDF library sees them. Two independent rules must hold.
 * The whole file must follow a small strict grammar, so every stream is found, expanded and inspected.
 * And no refused name may occur in any byte, including strings, comments and stream data, because a lenient
 * reader can be steered into them. A harmless file may be refused. The user then imports the booking by hand.
 *
 * This does not bound the work of a reader that follows repeated references. Its isolated process must.
 */
internal object PdfGate {
    private const val MAX_EXPANDED = 8 * 1024 * 1024
    private const val MAX_STREAMS = 200
    private const val MAX_PAGES = 20
    private const val MAX_DEPTH = 32
    private const val BLANK = "\u0000\t\n\u000c\r "
    private const val DELIMITERS = "()<>[]{}/%"

    private val header = Regex("""%PDF-(?:1\.[0-7]|2\.0)[\r\n]""")
    private val name = Regex("""/([^\u0000\t\n\u000c\r ()<>\[\]{}/%]+)""")
    private val escape = Regex("#([0-9A-Fa-f]{2})")
    private val lenientEscape = Regex("#([0-9A-Fa-f])(.?)")
    private val number = Regex("""[+-]?(?:\d{1,20}\.?\d{0,20}|\.\d{1,20})""")
    private val integer = Regex("""\d{1,10}""")
    private val active = setOf(
        "JavaScript", "JS", "OpenAction", "AA", "Launch", "URI", "GoToR", "GoToE", "SubmitForm", "ImportData",
        "EmbeddedFile", "EmbeddedFiles", "Filespec", "AF", "RichMedia", "Rendition", "Movie", "Sound", "XFA", "AcroForm",
        "EF", "FileAttachment", "Collection"
    )
    // Filters we do not expand, and predictors, which interleave bytes and would hide names from us.
    private val refused = setOf(
        "LZWDecode", "LZW", "ASCII85Decode", "A85", "ASCIIHexDecode", "AHx", "RunLengthDecode", "RL",
        "CCITTFaxDecode", "CCF", "JBIG2Decode", "JPXDecode", "DCTDecode", "DCT", "Crypt", "Fl", "FFilter",
        "DecodeParms", "DP",
        // Objects inside a stream escape the grammar.
        "ObjStm"
    )
    private val pageNames = listOf("Page", "Contents", "MediaBox")
    private val counted = active + refused + pageNames + setOf("Encrypt", "FlateDecode")

    fun check(bytes: ByteArray) = Inspection(bytes).run()

    private fun decoded(raw: String) = if ('#' !in raw) raw else escape.replace(raw) {
        Regex.escapeReplacement(it.groupValues[1].toInt(16).toChar().toString())
    }

    /** Some readers end a name at NUL and take `#5Z` as `#50`. Look at the name both ways. */
    private fun readings(raw: String): Set<String> {
        if ('#' !in raw) return setOf(raw)
        val lenient = lenientEscape.replace(raw) {
            val low = it.groupValues[2].singleOrNull()?.digitToIntOrNull(16) ?: 0
            Regex.escapeReplacement((it.groupValues[1].toInt(16) * 16 + low).toChar().toString())
        }
        return setOf(decoded(raw), lenient).mapTo(mutableSetOf()) { it.substringBefore('\u0000') }
    }

    /** Counts only the names that matter, so memory stays bounded. */
    private fun names(text: String): Map<String, Int> {
        val found = mutableMapOf<String, Int>()
        for (match in name.findAll(text)) {
            for (value in readings(match.groupValues[1])) if (value in counted) found.merge(value, 1, Int::plus)
        }
        return found
    }

    private class Inspection(private val bytes: ByteArray) {
        private val raw = String(bytes, Charsets.ISO_8859_1)
        private var at = 0
        private var budget = MAX_EXPANDED
        private var pages = 0
        private var objects = 0
        private var streams = 0
        private var compressed = 0

        private fun refuse(): Nothing = throw BookingDocuments.unsupported()

        fun run() {
            if (!header.matchesAt(raw, 0) || !raw.trimEnd { it in BLANK }.endsWith("%%EOF")) refuse()
            val names = names(raw)
            inspect(names)
            while (skipBetweenObjects()) {
                if (raw.startsWith("<<", at)) dictionary(0)
                else when (val word = word()) {
                    "xref", "trailer", "startxref", "n", "f" -> Unit
                    else -> {
                        if (!integer.matches(word)) refuse()
                        val back = at
                        if (integer.matches(nextWord()) && nextWord() == "obj") indirectObject() else at = back
                    }
                }
            }
            // Any other keyword, even in a string, comment or stream, could steer a reader to something we did not parse.
            val starts = occurrences("obj").count { raw[it - 1] in BLANK || raw[it - 1] in DELIMITERS || raw[it - 1].isDigit() }
            if (starts != objects || occurrences("stream").count() != 2 * streams ||
                (names["FlateDecode"] ?: 0) != compressed
            ) refuse()
        }

        private fun inspect(names: Map<String, Int>) {
            if ("Encrypt" in names) throw DocumentRejected(MailOutcome.DOCUMENT_ENCRYPTED)
            if (names.keys.any { it in active }) throw DocumentRejected(MailOutcome.DOCUMENT_ACTIVE)
            if (names.keys.any { it in refused }) refuse()
            pages += pageNames.maxOf { names[it] ?: 0 }
            if (pages > MAX_PAGES) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
        }

        private fun occurrences(text: String) = generateSequence(raw.indexOf(text).takeIf { it >= 0 }) { from ->
            raw.indexOf(text, from + text.length).takeIf { it >= 0 }
        }

        private fun skipBlanks() {
            while (at < raw.length && raw[at] in BLANK) at++
        }

        /** Comments are allowed only here. Inside an object readers disagree about them. */
        private fun skipBetweenObjects(): Boolean {
            skipBlanks()
            while (at < raw.length && raw[at] == '%') {
                while (at < raw.length && raw[at] != '\n' && raw[at] != '\r') at++
                skipBlanks()
            }
            return at < raw.length
        }

        private fun word(): String {
            val from = at
            while (at < raw.length && raw[at] !in BLANK && raw[at] !in DELIMITERS) at++
            if (at == from || at - from > MAX_WORD) refuse()
            return raw.substring(from, at)
        }

        private fun nextWord(): String {
            skipBlanks()
            return if (at < raw.length && raw[at] !in DELIMITERS) word() else ""
        }

        private fun key(): String {
            if (raw.getOrNull(at) != '/') refuse()
            at++
            val name = word()
            // Readers disagree about malformed escapes and about escaped control characters and delimiters.
            if (escape.replace(name, "").contains('#') || escape.findAll(name).any {
                    val char = it.groupValues[1].toInt(16).toChar()
                    char < ' ' || char == '\u007f' || char in DELIMITERS
                }
            ) refuse()
            return decoded(name)
        }

        private fun indirectObject() {
            objects++
            skipBlanks()
            val flate = if (raw.startsWith("<<", at)) dictionary(0) else {
                value(0)
                null
            }
            var next = nextWord()
            if (next == "stream" && flate != null) {
                stream(flate)
                next = nextWord()
            }
            if (next != "endobj") refuse()
        }

        /** Returns whether a stream with this dictionary is compressed. */
        private fun dictionary(depth: Int): Boolean {
            if (depth > MAX_DEPTH) refuse()
            at += 2
            val keys = mutableSetOf<String>()
            var flate = false
            while (true) {
                skipBlanks()
                if (raw.startsWith(">>", at)) break
                val key = key()
                if (!keys.add(key)) refuse()
                skipBlanks()
                if (key == "Filter") {
                    filter()
                    flate = true
                } else value(depth + 1)
            }
            at += 2
            // In a stream dictionary, F names an external file and First marks a stream that holds objects.
            foreign = "F" in keys || "First" in keys
            return flate
        }

        private var foreign = false

        /** One direct FlateDecode, alone or in a one-item array. No references and no chains. */
        private fun filter() {
            val array = raw.getOrNull(at) == '['
            if (array) {
                at++
                skipBlanks()
            }
            if (key() != "FlateDecode") refuse()
            if (array) {
                skipBlanks()
                if (raw.getOrNull(at) != ']') refuse()
                at++
            }
        }

        private fun value(depth: Int) {
            if (depth > MAX_DEPTH) refuse()
            when {
                raw.startsWith("<<", at) -> dictionary(depth)
                raw.startsWith("<", at) -> {
                    at++
                    while (at < raw.length && (raw[at] in BLANK || raw[at].digitToIntOrNull(16) != null)) at++
                    if (raw.getOrNull(at) != '>') refuse()
                    at++
                }
                raw.startsWith("(", at) -> text()
                raw.startsWith("/", at) -> key()
                raw.startsWith("[", at) -> {
                    at++
                    while (true) {
                        skipBlanks()
                        if (raw.getOrNull(at) == ']') break
                        value(depth + 1)
                    }
                    at++
                }
                else -> {
                    val word = word()
                    if (integer.matches(word)) {
                        val back = at
                        if (!integer.matches(nextWord()) || nextWord() != "R") at = back
                    } else if (word !in setOf("true", "false", "null") && !number.matches(word)) refuse()
                }
            }
        }

        private fun text() {
            var open = 0
            do {
                when (raw.getOrNull(at) ?: refuse()) {
                    '\\' -> at++
                    '(' -> open++
                    ')' -> open--
                }
                at++
            } while (open > 0)
            if (at > raw.length) refuse()
        }

        private fun stream(flate: Boolean) {
            if (foreign) refuse()
            if (++streams > MAX_STREAMS) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
            at += when {
                raw.startsWith("\r\n", at) -> 2
                raw.startsWith("\n", at) -> 1
                else -> refuse()
            }
            if (flate) {
                compressed++
                inflate()
                if (raw.startsWith("\r", at)) at++
                if (raw.startsWith("\n", at)) at++
            } else {
                at = raw.indexOf("endstream", at).takeIf { it >= 0 } ?: refuse()
            }
            if (word() != "endstream") refuse()
        }

        private fun inflate() {
            val inflater = Inflater()
            val content = StringBuilder()
            try {
                inflater.setInput(bytes, at, bytes.size - at)
                val buffer = ByteArray(16 * 1024)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (count == 0 && !inflater.finished()) refuse()
                    budget -= count
                    if (budget < 0) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
                    content.append(String(buffer, 0, count, Charsets.ISO_8859_1))
                }
                at += inflater.bytesRead.toInt()
            } catch (_: DataFormatException) {
                refuse()
            } finally {
                inflater.end()
            }
            val names = names(content.toString())
            inspect(names)
            if ("FlateDecode" in names) refuse()
        }
    }

    private const val MAX_WORD = 200
}
