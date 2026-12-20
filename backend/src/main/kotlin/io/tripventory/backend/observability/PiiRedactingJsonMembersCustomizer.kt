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
    private const val SEPARATOR = """(?:\s|\u00a0|,|;|&|\+|/|\||:|\(|_|-|$ENCODED_SEPARATOR)+"""
    private const val PNR_SEPARATOR =
        """(?:[\s\u00a0:=#/.,;*<>`'"‘’‚“”„«»\[\](){}_+|-]|%(?:20|2[cC]|2[dDfF]|23|0[aA]|09|3[AaDdBb]|5[BbDd]|22|27|2[Bb]|5[Ff]|7[Cc]|25(?:2[bBdDcCfF]|20|26|28|3[aA]|7[cC]|09|0[aA])?))"""
    private const val PNR_LABEL =
        """(?:(?:reference|ref|code|locator|confirmation|booking|number|numer|kod|no|nr|is|record|reservation|rezerwacji|rezerwacja|referencja|rez|id|value)(?![A-Za-z0-9])$PNR_SEPARATOR*)"""
    /**
     * Input beyond MAX_INPUT is not redacted at all; the first MAX_INPUT characters are, and the last GUARD characters
     * of that redacted output are dropped. A value starting in the dropped tail is therefore never shown in part.
     */
    private const val MAX_INPUT = 1024
    private const val GUARD = 256
    private const val SEPARATOR_RUN = 16
    private const val TRUNCATED = " [truncated]"
    private const val REDACTION_FAILED = "[redaction-failed]"
    private const val LABEL = """(?:[A-Za-z]{1,12}(?:[\s_]*(?:[=:]|%3[Dd]|%3[Aa]))?[\s_]*)"""
    private const val DEGREES = """(?:\s*°)?(?:\s*[NSEWnsew](?![\p{L}\p{N}]))?"""
    private const val DECIMAL = """-?\d{1,3}\.\d{3,}"""
    private const val DECIMAL_COMMA = """-?\d{1,3},\d{4,}"""

    /** Public share links and similar bearer-like tokens, raw or percent-encoded, with any case. */
    private val SHARE_TOKEN = Regex("""(?i)\b(?:tvs_snap|tvs|share|snap)(?:_|%5F)[A-Za-z0-9_%-]{20,}""")
    private val BEARER = Regex("""(?i)\bBearer(?:\s+|:\s*|(?:%20|%3[Aa])+)["']?[A-Za-z0-9._~+/=:%-]+["']?""")

    // Unicode letters and digits: the app is bilingual PL/EN. "@" may arrive as "%40" in a path.
    // The lookbehind starts a match only at the beginning of a local-part run, so a long run is scanned once, not per character.
    private val EMAIL = Regex("""(?<![\p{L}\p{N}._%+'!#$*^`{|}~-])[\p{L}\p{N}._%+'!#$*^`{|}~-]+(?:@|%40)[\p{L}\p{N}.-]+\.\p{L}{2,}""")

    // Decimal pairs: separator, optional labels after either value, degree signs and compass letters.
    private val DECIMAL_PAIR = Regex(
        """(?<![\d.])$DECIMAL$DEGREES(?:\s*(?<![\p{L}])[A-Za-z]{1,12}(?![\p{L}]))?$SEPARATOR$LABEL?$DECIMAL$DEGREES"""
    )

    // Decimal-comma pairs need four or more decimals, so "1,000 2,000" (thousands) is not touched.
    private val DECIMAL_COMMA_PAIR = Regex("""(?<![\d,])$DECIMAL_COMMA$DEGREES$SEPARATOR$DECIMAL_COMMA$DEGREES""")

    // A single latitude or longitude value with its own label (English and Polish, incl. "szer. geogr."), raw or encoded.
    private val LABELLED_COORDINATE = Regex(
        """(?iu)((?<!\p{L})(?:lat(?:itude)?|lon|lng|long(?:itude)?|szer(?:okość)?|długość|dł(?:ugość)?)(?!\p{L})""" +
            """(?:\.?[\s_]*(?:geograficzna|geogr)\.?|\.)?[\s_]*(?:[=:]|%3[Dd]|%3[Aa])?[\s_]*)(?:$DECIMAL|$DECIMAL_COMMA)$DEGREES"""
    )

    // Booking references after "PNR" or a reference label: any run of label words and common separators (brackets,
    // quotes, guillemets, "_", ",", ";", "<>", "|" and percent-encoded forms), then exactly six alphanumerics.
    // The lookbehind is not \b: "_" (the window's collapse character) is a word character and must not block a match.
    private val PNR = Regex("""(?i)((?<![\p{L}\p{N}])PNR$PNR_SEPARATOR*(?:$PNR_LABEL)*)[A-Z0-9]{6}(?![A-Za-z0-9])""")

    /** A 256-bit base64url token: exactly 43 characters, delimited, mixing upper case, lower case and digits. */
    private val BASE64URL_43 = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9_-]{43}(?![A-Za-z0-9])""")

    /**
     * Redacts text for a log line. Overlong input is bounded before any regex runs (so repetitive input cannot overflow
     * the stack or cost quadratic time), and the output of an overlong input always ends with [truncated].
     */
    fun redact(input: String): String {
        val window = window(input)
        val processed = redactBounded(window.text)
        return if (window.complete) processed else processed.substring(0, maxOf(0, processed.length - GUARD)) + TRUNCATED
    }

    private class Window(val text: String, val complete: Boolean)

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

    /**
     * Width of a separator token at [index], or 0. Any character that is not a letter or digit is a separator, and a
     * percent-escape "%XX" is one token: so every form the regexes can use between values is also collapsed by the window.
     */
    private fun separatorWidth(input: String, index: Int): Int {
        val ch = input[index]
        if (ch == '%' && hexPairAt(input, index + 1)) {
            // "%25XX" with XX a separator escape is a double-encoded separator: one token. Any other "%25" is three
            // characters, so content after it (such as the partner value's digits) is never consumed.
            return if (input.regionMatches(index, "%25", 0, 3, ignoreCase = true) && hexPairAt(input, index + 3) &&
                input.substring(index + 3, index + 5).uppercase() in DOUBLE_ENCODED_SEPARATORS
            ) 5 else 3
        }
        return if (ch.isLetterOrDigit()) 0 else 1
    }

    private val DOUBLE_ENCODED_SEPARATORS = setOf("2C", "20", "2B", "2F", "26", "3A", "28", "2D", "3D", "7C", "3B", "09", "0A")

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

    private fun redactBounded(text: String): String {
        var result = SHARE_TOKEN.replace(text, REDACTED_TOKEN)
        result = BEARER.replace(result, "Bearer [redacted]")
        result = EMAIL.replace(result, REDACTED_EMAIL)
        result = DECIMAL_PAIR.replace(result, REDACTED_COORDINATES)
        result = DECIMAL_COMMA_PAIR.replace(result, REDACTED_COORDINATES)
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
