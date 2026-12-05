package io.tripventory.shared.resources

/**
 * Pure Kotlin Multiplatform parser for UTF-8 `.properties` files.
 *
 * Unlike `java.util.Properties`, this works identically across JVM, Android, iOS and Wasm
 * without ISO-8859-1 escaping (`\uXXXX`), keeping multilingual text readable in git diffs.
 */
object Utf8Properties {
    fun parse(text: String): Map<String, String> = parseInternal(text, strict = false)

    fun parseStrict(text: String): Map<String, String> = parseInternal(text, strict = true)

    private fun parseInternal(text: String, strict: Boolean): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val cleanText = text.removePrefix("\uFEFF")
        cleanText.lineSequence().forEachIndexed { index, rawLine ->
            val trimmedStart = rawLine.trimStart()
            if (trimmedStart.isEmpty() || trimmedStart[0] == '#' || trimmedStart[0] == '!') {
                return@forEachIndexed
            }
            val separatorIndex = findSeparatorIndex(trimmedStart)
            if (separatorIndex <= 0) {
                if (strict) {
                    throw IllegalArgumentException("Invalid properties entry at line ${index + 1}: '$rawLine'")
                }
                return@forEachIndexed
            }
            val key = unescape(trimmedStart.substring(0, separatorIndex).trim())
            if (key.isEmpty()) {
                if (strict) {
                    throw IllegalArgumentException("Blank properties key at line ${index + 1}")
                }
                return@forEachIndexed
            }
            val rawValue = trimmedStart.substring(separatorIndex + 1).trimStart()
            val value = unescape(rawValue)
            if (strict && key in result) {
                throw IllegalArgumentException("Duplicate properties key '$key' at line ${index + 1}")
            }
            result[key] = value
        }
        return result
    }

    private fun findSeparatorIndex(line: String): Int {
        var escaped = false
        for (i in line.indices) {
            val c = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
            } else if (c == '=' || c == ':') {
                return i
            }
        }
        return -1
    }

    private fun unescape(value: String): String {
        if ('\\' !in value) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '\\' -> sb.append('\\')
                    '=' -> sb.append('=')
                    ':' -> sb.append(':')
                    '#' -> sb.append('#')
                    '!' -> sb.append('!')
                    else -> {
                        sb.append('\\')
                        sb.append(next)
                    }
                }
                i += 2
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }
}
