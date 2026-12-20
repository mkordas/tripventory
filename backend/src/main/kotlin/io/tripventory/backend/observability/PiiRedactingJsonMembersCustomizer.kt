package io.tripventory.backend.observability

import ch.qos.logback.classic.spi.ILoggingEvent
import org.springframework.boot.json.JsonWriter
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer
import java.util.function.UnaryOperator

/**
 * Rewrites personal data out of structured (ECS) log output: message and exception text only.
 * Registered in META-INF/spring.factories, which is how Spring Boot discovers logging customizers.
 * Request bodies and the `Authorization` / `Tripventory-Live-Link` headers are never logged, so they are not handled here.
 */
class PiiRedactingJsonMembersCustomizer : StructuredLoggingJsonMembersCustomizer<ILoggingEvent> {
    override fun customize(members: JsonWriter.Members<ILoggingEvent>) {
        members.applyingValueProcessor(
            JsonWriter.ValueProcessor.of(
                String::class.java,
                UnaryOperator<String?> { text -> text?.let { PiiRedactor.redactForLog(it) } }
            )
                .whenHasPath { path -> path.toUnescapedString() in REDACTED_PATHS }
        )
    }

    companion object {
        /** ECS fields that carry free text: the log message and the exception message and stack trace. */
        val REDACTED_PATHS: Set<String> = setOf("message", "error.message", "error.stack_trace")
    }
}

/**
 * Pure text redaction, shared by the JSON customizer, the access line and the tests.
 * Patterns cover raw and percent-encoded forms, because request paths are logged raw.
 * Rules are applied in order; each one replaces only what it matches.
 */
object PiiRedactor {
    private const val REDACTED_EMAIL = "[redacted-email]"
    private const val REDACTED_TOKEN = "[redacted-token]"
    private const val REDACTED_COORDINATES = "[redacted-coordinates]"
    private const val REDACTED_BOOKING = "[redacted]"

    // Separators between values: plain punctuation, "+" and "/" (paths), and their percent-encoded forms.
    // "%25" alone is a three-character token; "%25XX" with XX a separator escape is a five-character double-encoded one.
    // Every alternative consumes only separator characters, so a value next to a separator is never swallowed.
    private const val ENCODED_SEPARATOR =
        """%(?:20|2[bBdDfF]|3[aAbBdD]|2[cC]|26|28|7[cC]|0[aA]|09|25(?:2[bBcCdDfF]|20|26|28|3[aA]|7[cC]|09|0[aA])?)"""
    private const val SEPARATOR = """(?:[^\p{L}\p{N}.]|$ENCODED_SEPARATOR)+"""
    private const val PNR_SEPARATOR = """(?:[^\p{L}\p{N}]|$ENCODED_SEPARATOR)"""
    private const val PNR_LABEL =
        """(?:(?:reference|ref|code|locator|confirmation|booking|number|numer|kod|no|nr|is|record|reservation|rezerwacji|rezerwacja|referencja|rez|id|value)(?![A-Za-z0-9])$PNR_SEPARATOR*)"""
    /**
     * Input beyond MAX_INPUT is not redacted at all; the first MAX_INPUT characters are, and the last GUARD characters
     * of that redacted output are dropped. A value starting in the dropped tail is therefore never shown in part.
     */
    private const val MAX_INPUT = 1024
    private const val GUARD = 256
    /** Raw input beyond this is not decoded or matched at all; the line is marked truncated. */
    private const val MAX_RAW = 4096
    /** Separator codes that "%25" + code stands for, as in "%2520" (a double-encoded space) or "%252C" (a comma). */
    private val DOUBLE_ENCODED_SEPARATORS = setOf("20", "2C", "2B", "2F", "26", "3A", "28", "2D", "3D", "7C", "3B", "09", "0A")
    private const val SEPARATOR_RUN = 16
    private const val TRUNCATED = " [truncated]"
    private const val REDACTION_FAILED = "[redaction-failed]"
    // Gap between a label and its value: every separator the pair regex accepts, so "lat,50.0" is still labelled.
    private const val GAP = """(?:[^\p{L}\p{N}.]|$ENCODED_SEPARATOR)*"""
    private const val LABEL = """(?:[A-Za-z]{1,12}(?:$GAP(?:[=:]|%3[Dd]|%3[Aa]))?$GAP)"""
    private const val DEGREES = """(?:\s*°)?(?:\s*[NSEWnsew](?![\p{L}\p{N}]))?"""
    private const val DECIMAL = """-?\d{1,3}\.\d{3,}"""
    private const val DECIMAL_COMMA = """-?\d{1,3},\d{3,}"""
    // An explicitly labelled value may have two decimals ("lat=50.12").
    private const val LABELLED_DECIMAL = """-?\d{1,3}[.,]\d{2,}"""

    /** Public share links and similar bearer-like tokens, raw or percent-encoded, with any case. */
    private val SHARE_TOKEN = Regex("""(?i)\b(?:tvs_snap|tvs|share|snap)(?:_|%5F)[A-Za-z0-9_%-]{20,}""")
    private val BEARER = Regex("""(?i)\bBearer(?:\s+|:\s*|(?:%20|%3[Aa])+)["']?[A-Za-z0-9._~+/=:%-]+["']?""")

    // Unicode letters and digits: the app is bilingual PL/EN. "@" may arrive as "%40" in a path.
    // The lookbehind starts a match only at the beginning of a local-part run, so a long run is scanned once, not per character.
    // '/' is part of the local part, so "john/doe@domain" is never shown as "john/" plus an address. Logged request paths
    // do not reach this rule as raw text: a matched route is logged by its template (see RequestCorrelationFilter).
    private val EMAIL = Regex(
        """(?:"[^"\n]{1,64}"|(?<![\p{L}\p{N}!#$%&'*+/=?^_`{|}~.\-@\x{80}-\x{10FFFF}])[\p{L}\p{N}!#$%&'*+/=?^_`{|}~.\-@\x{80}-\x{10FFFF}]+)(?:@|%40)[\p{L}\p{N}._-]+\.\p{L}{2,}"""
    )

    // A percent escape that survives normalization is double-encoded text that is not decoded (for example %2541 or
    // %252E). Its value cannot be matched reliably, so the whole line is replaced rather than risking a partial value.
    private val SURVIVING_ESCAPE = Regex("%[0-9A-Fa-f]{2}")
    private const val REDACTED_ENCODED_LINE = "[redacted-encoded-line]"

    // A lone three-decimal value left after a pair split ("1.000 50.0612,19.9372") is redacted too: the partner of a
    // coordinate must never remain visible on its own.
    private val DECIMAL_SINGLE = Regex("""(?<!\d)-?\d{1,3}\.\d{3,}(?!\d)""")

    // Decimal pairs: separator, optional labels after either value, degree signs and compass letters.
    private val DECIMAL_PAIR = Regex(
        """(?<![\d.])$DECIMAL$DEGREES(?:\s*(?<![\p{L}])[A-Za-z]{1,12}(?![\p{L}]))?$SEPARATOR$LABEL?$DECIMAL$DEGREES"""
    )

    // Decimal-comma pairs need three or more decimals. This also matches some thousands ("1,000 2,000"): over-redaction
    // is preferred to showing a coordinate.
    private val DECIMAL_COMMA_PAIR = Regex("""(?<![\d,])$DECIMAL_COMMA$DEGREES$SEPARATOR$DECIMAL_COMMA$DEGREES""")

    // A single latitude or longitude value with its own label (English and Polish, incl. "szer. geogr."), raw or encoded.
    private val LABELLED_COORDINATE = Regex(
        """(?iu)((?:lat(?:itude)?|lon|lng|long(?:itude)?|szer(?:okość)?|długość|dł(?:ugość)?|coord(?:inates?|s)?|gps|geo|współrzędne|wsp)(?!\p{L})""" +
            """(?:\.?$GAP(?:geograficzna|geogr)\.?|\.)?$GAP(?:[=:]|%3[Dd]|%3[Aa])?$GAP)$LABELLED_DECIMAL$DEGREES""" +
            """(?:$SEPARATOR$LABELLED_DECIMAL$DEGREES)?"""
    )

    // An explicitly labelled booking reference: "PNR", "booking reference" or "reservation reference" (optionally followed
    // by label words and separators), then the whole token of letters, digits and hyphens (no length ceiling: the window bounds the input). The lookbehind is not \b: "_" (the
    // window's collapse character) is a word character and must not block a match.
    private val PNR = Regex(
        """(?i)((?<![\p{L}\p{N}])(?:PNR|(?:booking|reservation)$PNR_SEPARATOR{1,32}(?:reference|ref|code|locator|number)(?![\p{L}]))""" +
            """$PNR_SEPARATOR*(?:$PNR_LABEL)*)[A-Z0-9][A-Z0-9-]{4,}(?![A-Za-z0-9-])"""
    )

    /** A 256-bit base64url token: exactly 43 characters, delimited, mixing upper case, lower case and digits. */
    private val BASE64URL_43 = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9_-]{43}(?![A-Za-z0-9])""")

    /**
     * Redacts text for a log line. Overlong input is bounded before any regex runs (so repetitive input cannot overflow
     * the stack or cost quadratic time), and the output of an overlong input always ends with [truncated].
     */
    fun redact(input: String): String {
        val rawComplete = input.length <= MAX_RAW
        val normalized = normalize(if (rawComplete) input else input.substring(0, MAX_RAW))
        if (SURVIVING_ESCAPE.containsMatchIn(normalized)) return REDACTED_ENCODED_LINE
        val window = window(normalized)
        val processed = redactBounded(window.text)
        val complete = rawComplete && window.complete
        return if (complete) processed else truncatedHead(processed) + TRUNCATED
    }

    /**
     * The redacted head of an overlong line, cut so that no value straddling the cut can show its opening part: nothing
     * from the non-space run that touches the cut is kept, and nothing within GUARD characters of the cut either.
     */
    private fun truncatedHead(processed: String): String {
        var runStart = processed.length
        while (runStart > 0 && !processed[runStart - 1].isWhitespace()) runStart--
        return processed.substring(0, maxOf(0, minOf(runStart, processed.length - GUARD)))
    }

    /**
     * One bounded, linear decoding pass over a line. "%XX" becomes the character XX. "%25" followed by a separator code
     * (see DOUBLE_ENCODED_SEPARATORS) becomes that separator, so "%2520" is a space and "%252C" a comma. Any other "%25"
     * becomes a literal "%" that is never decoded again, so the digits after it are never consumed as an escape.
     * Deeper encodings are not decoded; a residual "%" is an ordinary separator character.
     */
    internal fun normalize(input: String): String {
        if ('%' !in input) return input
        val out = StringBuilder(input.length)
        var index = 0
        while (index < input.length) {
            if (input[index] == '%' && hexPairAt(input, index + 1)) {
                val code = input.substring(index + 1, index + 3).uppercase()
                if (code == "25" && hexPairAt(input, index + 3) &&
                    input.substring(index + 3, index + 5).uppercase() in DOUBLE_ENCODED_SEPARATORS
                ) {
                    out.append(input.substring(index + 3, index + 5).toInt(16).toChar())
                    index += 5
                } else {
                    out.append(code.toInt(16).toChar())
                    index += 3
                }
            } else {
                out.append(input[index])
                index++
            }
        }
        return out.toString()
    }

    /**
     * The first MAX_INPUT characters, after each run of SEPARATOR_RUN or more separator tokens is collapsed to one space.
     * A coordinate pair or PNR gap made of separators therefore stays inside the window, so the cut cannot leave one value
     * of a pair visible. Linear: the scan stops once the window is full.
     */
    private fun window(input: String): Window {
        val out = StringBuilder(minOf(input.length, MAX_INPUT))
        var index = 0
        while (index < input.length && out.length < MAX_INPUT) {
            if (separatorWidth(input, index) == 0) {
                out.append(input[index])
                index++
                continue
            }
            var end = index
            var tokens = 0
            while (end < input.length && separatorWidth(input, end) > 0) {
                end += separatorWidth(input, end)
                tokens++
            }
            // "_" rather than a space: it is a separator for pairs and PNRs, and a local-part character for e-mail,
            // so a long run inside an address still leaves one whole address for the e-mail rule.
            if (tokens >= SEPARATOR_RUN) out.append('_') else out.append(input, index, end)
            index = end
        }
        val complete = index >= input.length && out.length <= MAX_INPUT
        if (out.length > MAX_INPUT) out.setLength(MAX_INPUT)
        return Window(out.toString(), complete)
    }

    /** Width of a separator token at [index], or 0. After normalization every separator is one character. */
    private fun separatorWidth(input: String, index: Int): Int = if (input[index].isLetterOrDigit()) 0 else 1

    private fun hexPairAt(input: String, index: Int): Boolean =
        index + 1 < input.length && Character.digit(input[index], 16) >= 0 && Character.digit(input[index + 1], 16) >= 0

    /**
     * Never throws, so a redaction failure cannot break request handling or the logging call. A failed line is replaced
     * by a marker: nothing of the unredacted text is written.
     */
    fun redactForLog(input: String): String = try {
        redact(input)
    } catch (failure: RuntimeException) {
        REDACTION_FAILED
    } catch (failure: StackOverflowError) {
        REDACTION_FAILED
    }

    /** A window of the input: its text, and whether it covers the whole input (no characters were cut). */
    private class Window(val text: String, val complete: Boolean)

    private fun redactBounded(text: String): String {
        var result = SHARE_TOKEN.replace(text, REDACTED_TOKEN)
        result = BEARER.replace(result, "Bearer [redacted]")
        result = EMAIL.replace(result, REDACTED_EMAIL)
        result = DECIMAL_PAIR.replace(result, REDACTED_COORDINATES)
        result = DECIMAL_COMMA_PAIR.replace(result, REDACTED_COORDINATES)
        result = DECIMAL_SINGLE.replace(result, REDACTED_COORDINATES)
        result = LABELLED_COORDINATE.replace(result) { match -> match.groupValues[1] + REDACTED_COORDINATES }
        result = PNR.replace(result) { match -> match.groupValues[1] + REDACTED_BOOKING }
        result = BASE64URL_43.replace(result) { match ->
            val value = match.value
            if (value.any { it.isUpperCase() } && value.any { it.isLowerCase() } && value.any { it.isDigit() }) {
                REDACTED_TOKEN
            } else {
                value
            }
        }
        return result
    }
}
