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

/** Pure text redaction, shared by the JSON customizer, the access line and the tests. */
object PiiRedactor {
    private const val REDACTED_EMAIL = "[redacted-email]"
    private const val REDACTED_TOKEN = "[redacted-token]"
    private const val REDACTED_COORDINATES = "[redacted-coordinates]"

    /** Public share links use this prefix; percent-encoded forms in a path are covered too. */
    private val SHARE_TOKEN = Regex("""tvs(?:_|%5[Ff])snap(?:_|%5[Ff])[A-Za-z0-9_%-]+""")
    private val BEARER = Regex("""(?i)\bBearer\s+["']?[A-Za-z0-9._~+/=:-]+["']?""")

    // Unicode letters and digits: the app is bilingual PL/EN, so local parts such as "michał.kowalski" must not leak.
    private val EMAIL = Regex("""[\p{L}\p{N}._%+'!#$*^`{|}~-]+@[\p{L}\p{N}.-]+\.\p{L}{2,}""")

    // Two decimal coordinates joined by comma, semicolon, ampersand, space, encoded comma or space, with optional
    // labels ("lat", "lon=", "lon:"), degree signs and compass letters.
    private val COORDINATE = """-?\d{1,3}\.\d{3,}(?:\s*°)?(?:\s*[NSEW]\b)?"""
    private val COORDINATES = Regex(
        """(?<![\d.])$COORDINATE(?:(?:\s|,|;|&|%(?:25)?2[cC]|%26|%20)+(?:[A-Za-z]{1,12}\s*[=:]?\s*)?$COORDINATE)"""
    )

    // Booking references after "PNR", with an optional label word and common separators, including quotes and brackets.
    private val PNR = Regex(
        """(?i)(\bPNR\b(?:[\s:=#/.'"‘’“”(-]*(?:reference|code|number|ref|no|nr)\b)?[\s:=#/.'"‘’“”(-]*)[A-Z0-9]{6}\b"""
    )

    /** A 256-bit base64url token: exactly 43 characters, delimited, mixing upper case, lower case and digits. */
    private val BASE64URL_43 = Regex("""(?<![A-Za-z0-9_-])[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])""")

    fun redact(text: String): String {
        var result = SHARE_TOKEN.replace(text, REDACTED_TOKEN)
        result = BEARER.replace(result, "Bearer [redacted]")
        result = EMAIL.replace(result, REDACTED_EMAIL)
        result = COORDINATES.replace(result, REDACTED_COORDINATES)
        result = PNR.replace(result) { match -> match.groupValues[1] + "[redacted]" }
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
