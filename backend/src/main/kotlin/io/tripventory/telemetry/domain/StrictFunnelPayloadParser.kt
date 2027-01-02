package io.tripventory.telemetry.domain

import io.tripventory.shared.telemetry.FunnelEvent
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Strict, zero-lenience parser for `{"event":"<allowlisted_name>"}` (TV-716 section 4).
 *
 * Enforces:
 * - Maximum 256 bytes before parsing.
 * - Strict UTF-8 decoding (no replacement characters).
 * - Exact JSON object with exactly one string property named `"event"`.
 * - Rejects duplicate keys, trailing JSON, unknown fields, non-string values, control chars, and non-allowlisted names.
 * - Never echoes untrusted input in error results.
 */
object StrictFunnelPayloadParser {
    const val MAX_BODY_BYTES: Int = 256

    sealed interface ParseResult {
        data class Valid(val event: FunnelEvent) : ParseResult
        data object PayloadTooLarge : ParseResult
        data object Invalid : ParseResult
    }

    fun parse(rawBytes: ByteArray, shareEventApproved: Boolean = false, founderEventApproved: Boolean = false): ParseResult {
        if (rawBytes.isEmpty()) return ParseResult.Invalid
        if (rawBytes.size > MAX_BODY_BYTES) return ParseResult.PayloadTooLarge

        val text = decodeStrictUtf8(rawBytes) ?: return ParseResult.Invalid
        val cursor = Cursor(text)
        cursor.skipWs()
        if (!cursor.consume('{')) return ParseResult.Invalid
        cursor.skipWs()

        val key = cursor.readJsonString() ?: return ParseResult.Invalid
        if (key != "event") return ParseResult.Invalid

        cursor.skipWs()
        if (!cursor.consume(':')) return ParseResult.Invalid
        cursor.skipWs()

        val value = cursor.readJsonString() ?: return ParseResult.Invalid
        cursor.skipWs()

        // Must immediately close object; any comma (duplicate key or extra field) or other token is rejected.
        if (!cursor.consume('}')) return ParseResult.Invalid
        cursor.skipWs()
        if (!cursor.isEof()) return ParseResult.Invalid

        val event = FunnelEvent.fromWireName(value) ?: return ParseResult.Invalid
        if (!event.isAllowed(shareEventApproved, founderEventApproved)) return ParseResult.Invalid
        return ParseResult.Valid(event)
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private class Cursor(private val s: String) {
        private var pos = 0

        fun isEof(): Boolean = pos >= s.length

        fun skipWs() {
            while (pos < s.length) {
                when (s[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun consume(expected: Char): Boolean {
            if (pos < s.length && s[pos] == expected) {
                pos++
                return true
            }
            return false
        }

        fun readJsonString(): String? {
            if (!consume('"')) return null
            val out = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (pos >= s.length) return null
                        when (val esc = s[pos++]) {
                            '"', '\\', '/' -> out.append(esc)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) return null
                                val hex = s.substring(pos, pos + 4)
                                if (!hex.all(::isAsciiHexDigit)) return null
                                val code = hex.toInt(16)
                                out.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    c.code < 0x20 -> return null
                    else -> out.append(c)
                }
            }
            return null
        }

        private fun isAsciiHexDigit(c: Char): Boolean =
            c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
    }
}
