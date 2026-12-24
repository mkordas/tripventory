package io.tripventory.shared.domain.motion

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Raised by [StrictJsonParser]; carries the first structural problem only. */
class MotionParseException(val error: MotionError) : Exception(error.detail)

/**
 * RFC 8259 parser producing a [JsonElement] tree, stricter than the lenient library one: duplicate object keys,
 * leading zeros, non-finite numbers, trailing content and excessive nesting are rejected with a path.
 */
internal class StrictJsonParser(private val text: String, private val maxDepth: Int) {
    private var pos = 0

    fun parse(): JsonElement {
        val value = readValue("$", 0)
        skipWs()
        if (pos != text.length) fail("$", MotionErrorCode.MALFORMED_JSON, "trailing content at $pos")
        return value
    }

    private fun fail(path: String, code: MotionErrorCode, detail: String): Nothing =
        throw MotionParseException(MotionError(path, code, detail))

    private fun skipWs() {
        while (pos < text.length && text[pos].let { it == ' ' || it == '\n' || it == '\r' || it == '\t' }) pos++
    }

    private fun readValue(path: String, depth: Int): JsonElement {
        if (depth > maxDepth) fail(path, MotionErrorCode.TOO_DEEP, "depth > $maxDepth")
        skipWs()
        if (pos >= text.length) fail(path, MotionErrorCode.MALFORMED_JSON, "unexpected end")
        return when (val c = text[pos]) {
            '{' -> readObject(path, depth)
            '[' -> readArray(path, depth)
            '"' -> JsonPrimitive(readString(path))
            't' -> literal(path, "true", JsonPrimitive(true))
            'f' -> literal(path, "false", JsonPrimitive(false))
            'n' -> literal(path, "null", JsonNull)
            else -> if (c == '-' || c in '0'..'9') readNumber(path) else fail(path, MotionErrorCode.MALFORMED_JSON, "unexpected '$c' at $pos")
        }
    }

    private fun literal(path: String, word: String, value: JsonElement): JsonElement {
        if (!text.startsWith(word, pos)) fail(path, MotionErrorCode.MALFORMED_JSON, "bad literal at $pos")
        pos += word.length
        return value
    }

    private fun readObject(path: String, depth: Int): JsonElement {
        pos++
        val map = LinkedHashMap<String, JsonElement>()
        skipWs()
        if (peek() == '}') { pos++; return JsonObject(map) }
        while (true) {
            skipWs()
            if (peek() != '"') fail(path, MotionErrorCode.MALFORMED_JSON, "expected key at $pos")
            val key = readString(path)
            if (key in map) fail("$path.${pathName(key)}", MotionErrorCode.DUPLICATE_KEY, "duplicate key '$key'")
            skipWs()
            if (peek() != ':') fail(path, MotionErrorCode.MALFORMED_JSON, "expected ':' at $pos")
            pos++
            map[key] = readValue("$path.${pathName(key)}", depth + 1)
            skipWs()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return JsonObject(map) }
                else -> fail(path, MotionErrorCode.MALFORMED_JSON, "expected ',' or '}' at $pos")
            }
        }
    }

    private fun readArray(path: String, depth: Int): JsonElement {
        pos++
        val list = ArrayList<JsonElement>()
        skipWs()
        if (peek() == ']') { pos++; return JsonArray(list) }
        while (true) {
            list += readValue("$path[${list.size}]", depth + 1)
            skipWs()
            when (peek()) {
                ',' -> pos++
                ']' -> { pos++; return JsonArray(list) }
                else -> fail(path, MotionErrorCode.MALFORMED_JSON, "expected ',' or ']' at $pos")
            }
        }
    }

    private fun peek(): Char = if (pos < text.length) text[pos] else fail("$", MotionErrorCode.MALFORMED_JSON, "unexpected end")

    private fun readString(path: String): String {
        pos++ // opening quote
        val sb = StringBuilder()
        while (true) {
            if (pos >= text.length) fail(path, MotionErrorCode.MALFORMED_JSON, "unterminated string")
            val c = text[pos++]
            when {
                c == '"' -> return sb.toString()
                c < ' ' -> fail(path, MotionErrorCode.MALFORMED_JSON, "control character in string")
                c == '\\' -> {
                    if (pos >= text.length) fail(path, MotionErrorCode.MALFORMED_JSON, "unterminated escape")
                    when (val e = text[pos++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'b' -> sb.append('\b')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (pos + 4 > text.length) fail(path, MotionErrorCode.MALFORMED_JSON, "bad unicode escape")
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16)
                            if (code == null || hex.any { it == '+' || it == '-' }) fail(path, MotionErrorCode.MALFORMED_JSON, "bad unicode escape")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> fail(path, MotionErrorCode.MALFORMED_JSON, "bad escape '\\$e'")
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun readNumber(path: String): JsonElement {
        val start = pos
        if (text[pos] == '-') pos++
        if (pos >= text.length) fail(path, MotionErrorCode.MALFORMED_JSON, "bad number")
        if (text[pos] == '0') {
            pos++
            if (pos < text.length && text[pos] in '0'..'9') fail(path, MotionErrorCode.MALFORMED_JSON, "leading zero")
        } else if (text[pos] in '1'..'9') {
            while (pos < text.length && text[pos] in '0'..'9') pos++
        } else fail(path, MotionErrorCode.MALFORMED_JSON, "bad number")
        var integral = true
        if (pos < text.length && text[pos] == '.') {
            integral = false
            pos++
            val digits = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            if (pos == digits) fail(path, MotionErrorCode.MALFORMED_JSON, "bad fraction")
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            integral = false
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            val digits = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            if (pos == digits) fail(path, MotionErrorCode.MALFORMED_JSON, "bad exponent")
        }
        val raw = text.substring(start, pos)
        // v1 has no fractional fields: any non-integer (or Long-overflowing) number becomes a Double primitive
        // whose content is not an integer literal, so the typed walker reports WRONG_TYPE with a path.
        raw.toLongOrNull()?.let { return JsonPrimitive(it) }
        if (integral) return JsonPrimitive(Long.MAX_VALUE) // overflow: out of range for every v1 field, reported by the walker
        val d = raw.toDouble()
        if (!d.isFinite()) fail(path, MotionErrorCode.MALFORMED_JSON, "non-finite number")
        return JsonPrimitive(d)
    }
}

private val plainName = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")

/** One property is one path step: a name with dots, brackets or spaces must not read like several steps. */
internal fun pathName(key: String): String = if (plainName.matches(key)) key else "?"
