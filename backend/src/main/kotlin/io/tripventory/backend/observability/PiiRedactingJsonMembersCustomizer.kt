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
                UnaryOperator<String?> { text -> PiiRedactor.redact(requireNotNull(text)) }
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
    private const val ENCODED_SEPARATOR = """%(?:20|2[bBfF]|25(?:2[cC]|20|2[fF])|2[cC]|26|3[aAbB]|7[cC]|0[aA]|09)"""
    private const val SEPARATOR = """(?:\s|\u00a0|,|;|&|\+|/|\||$ENCODED_SEPARATOR)+"""
    private const val PNR_SEPARATOR =
        """(?:[\s\u00a0:=#/.,;*<>`'"‘’‚“”„«»\[\](){}_+|-]|%(?:20|2[cC]|2[fF]|23|0[aA]|09|3[AaDdBb]|5[BbDd]|22|27|2[Bb]|5[Ff]|7[Cc]))"""
    private const val PNR_LABEL =
        """(?:(?:reference|ref|code|locator|confirmation|booking|number|numer|kod|no|nr|is|record|reservation|rezerwacji|rezerwacja|referencja|rez|id|value)(?![A-Za-z0-9])$PNR_SEPARATOR*)"""
    /** Longer input is cut at a delimiter before redaction: keeps the regexes fast and their stacks shallow. */
    private const val MAX_INPUT = 1024
    private const val LABEL = """(?:[A-Za-z]{1,12}(?:\s*(?:[=:]|%3[Dd]|%3[Aa]))?\s*)"""
    private const val DEGREES = """(?:\s*°)?(?:\s*[NSEWnsew](?![\p{L}\p{N}]))?"""
    private const val DECIMAL = """-?\d{1,3}\.\d{3,}"""
    private const val DECIMAL_COMMA = """-?\d{1,3},\d{4,}"""

    /** Public share links and similar bearer-like tokens, raw or percent-encoded, with any case. */
    private val SHARE_TOKEN = Regex("""(?i)\b(?:tvs_snap|tvs|share|snap)(?:_|%5F)[A-Za-z0-9_%-]{20,}""")
    private val BEARER = Regex("""(?i)\bBearer(?:\s+|:\s*|(?:%20|%3[Aa])+)["']?[A-Za-z0-9._~+/=:%-]+["']?""")

    // Unicode letters and digits: the app is bilingual PL/EN. "@" may arrive as "%40" in a path.
    private val EMAIL = Regex("""[\p{L}\p{N}._%+'!#$*^`{|}~-]+(?:@|%40)[\p{L}\p{N}.-]+\.\p{L}{2,}""")

    // Decimal pairs: separator, optional labels after either value, degree signs and compass letters.
    private val DECIMAL_PAIR = Regex(
        """(?<![\d.])$DECIMAL$DEGREES(?:\s*(?<![\p{L}])[A-Za-z]{1,12}(?![\p{L}]))?$SEPARATOR$LABEL?$DECIMAL$DEGREES"""
    )

    // Decimal-comma pairs need four or more decimals, so "1,000 2,000" (thousands) is not touched.
    private val DECIMAL_COMMA_PAIR = Regex("""(?<![\d,])$DECIMAL_COMMA$DEGREES$SEPARATOR$DECIMAL_COMMA$DEGREES""")

    // A single latitude or longitude value with its own label (English and Polish, incl. "szer. geogr."), raw or encoded.
    private val LABELLED_COORDINATE = Regex(
        """(?iu)((?<!\p{L})(?:lat(?:itude)?|lon|lng|long(?:itude)?|szer(?:okość)?|długość|dł(?:ugość)?)(?!\p{L})""" +
            """(?:\.?\s*(?:geograficzna|geogr)\.?|\.)?\s*(?:[=:]|%3[Dd]|%3[Aa])?\s*)(?:$DECIMAL|$DECIMAL_COMMA)$DEGREES"""
    )

    // Booking references after "PNR" or a reference label: any run of label words and common separators (brackets,
    // quotes, guillemets, "_", ",", ";", "<>", "|" and percent-encoded forms), then exactly six alphanumerics.
    private val PNR = Regex("""(?i)(\bPNR$PNR_SEPARATOR*(?:$PNR_LABEL)*)[A-Z0-9]{6}(?![A-Za-z0-9])""")

    /** A 256-bit base64url token: exactly 43 characters, delimited, mixing upper case, lower case and digits. */
    private val BASE64URL_43 = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9_-]{43}(?![A-Za-z0-9])""")

    /**
     * Cuts overlong text at its last delimiter inside MAX_INPUT, so no token straddles the cut; text with no delimiter
     * in range is replaced whole. Without this, the regexes overflow the stack or run quadratically on long input.
     */
    private fun bound(text: String): String {
        if (text.length <= MAX_INPUT) return text
        val head = text.substring(0, MAX_INPUT)
        val cut = head.indexOfLast { it.isWhitespace() || it in "/?&,;=" }
        return if (cut > 0) head.substring(0, cut) + " [truncated]" else "[redacted-overlong]"
    }

    fun redact(input: String): String {
        val text = bound(input)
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
