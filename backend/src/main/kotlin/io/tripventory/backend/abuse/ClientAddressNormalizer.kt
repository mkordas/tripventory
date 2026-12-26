package io.tripventory.backend.abuse

import java.util.Enumeration

/**
 * Pure, zero-DNS canonicalizer for IPv4/IPv6 client addresses and trusted `X-Forwarded-For` chains.
 *
 * Collapses textual variations (IPv6 zero-compression/casing, optional brackets/ports/zone IDs, and
 * IPv4-mapped IPv6 addresses) so callers cannot bypass per-IP rate limits by varying representation.
 */
internal object ClientAddressNormalizer {
    private const val MAX_ADDR_LENGTH = 128
    private const val MAX_XFF_HOPS = 32
    private const val MAX_XFF_TOKEN_LENGTH = 128
    const val UNKNOWN_CLIENT_IDENTITY = "unknown"

    /**
     * Resolves a canonical client identity from the TCP peer [remoteAddr] and, only when [remoteAddr]
     * matches [normalizedTrustedProxies], the rightmost untrusted valid IP literal in [forwardedHeaders].
     * Always fails closed to [UNKNOWN_CLIENT_IDENTITY] when [remoteAddr] is missing or blank.
     */
    fun resolveClientIdentity(
        remoteAddr: String?,
        forwardedHeaders: Enumeration<String>?,
        normalizedTrustedProxies: Set<String>,
    ): String {
        val rawRemote = remoteAddr?.trim().orEmpty()
        if (rawRemote.isEmpty()) return UNKNOWN_CLIENT_IDENTITY
        val normalizedRemote = normalize(rawRemote)
        if (normalizedRemote !in normalizedTrustedProxies) return normalizedRemote
        if (forwardedHeaders == null) return normalizedRemote

        val headerValues = mutableListOf<String>()
        while (forwardedHeaders.hasMoreElements()) {
            val value = forwardedHeaders.nextElement()
            if (!value.isNullOrBlank()) headerValues.add(value)
        }
        if (headerValues.isEmpty()) return normalizedRemote

        // Scan from the rightmost header and rightmost hop so a client prepending many forged XFF entries
        // cannot push the proxy-appended peer address beyond the bounded hop budget. Only step leftward
        // past verified trusted proxies; any malformed or unparseable hop stops traversal fail-closed.
        var inspectedSegments = 0
        for (headerIndex in headerValues.lastIndex downTo 0) {
            val header = headerValues[headerIndex]
            var end = header.length
            while (end > 0 && inspectedSegments < MAX_XFF_HOPS) {
                val comma = header.lastIndexOf(',', end - 1)
                val tokenStart = comma + 1
                val tokenEnd = end
                end = comma
                inspectedSegments++

                val trimmedToken = extractTrimmedBounded(header, tokenStart, tokenEnd) ?: return normalizedRemote
                val candidate = parseIpLiteralOrNull(trimmedToken) ?: return normalizedRemote
                if (candidate !in normalizedTrustedProxies) return candidate
            }
            if (inspectedSegments >= MAX_XFF_HOPS) break
        }
        return normalizedRemote
    }

    /** Normalizes an IP literal to canonical form, or lowercases/bounds non-IP fallback strings. */
    fun normalize(raw: String): String =
        parseIpLiteralOrNull(raw) ?: raw.trim().lowercase().take(MAX_ADDR_LENGTH)

    /** Parses an IPv4 or IPv6 literal (with optional brackets, port, or zone ID) into RFC 5952 canonical form. */
    fun parseIpLiteralOrNull(raw: String): String? {
        val cleaned = stripBracketsPortAndZone(raw) ?: return null
        if (cleaned.isEmpty() || cleaned.length > 45) return null
        parseIpv4Bytes(cleaned)?.let { return formatIpv4(it) }
        if (':' in cleaned) {
            parseIpv6Bytes(cleaned)?.let { bytes ->
                if (isIpv4MappedIpv6(bytes)) {
                    return formatIpv4(bytes.copyOfRange(12, 16))
                }
                return formatIpv6Canonical(bytes)
            }
        }
        return null
    }

    private fun extractTrimmedBounded(source: String, start: Int, end: Int): String? {
        var left = start
        var right = end
        while (left < right && source[left].isWhitespace()) left++
        while (right > left && source[right - 1].isWhitespace()) right--
        if (left >= right || right - left > MAX_XFF_TOKEN_LENGTH) return null
        return source.substring(left, right)
    }

    private fun stripBracketsPortAndZone(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_ADDR_LENGTH) return null
        if (trimmed.startsWith('[')) {
            val close = trimmed.indexOf(']')
            if (close <= 1) return null
            if (close < trimmed.lastIndex) {
                if (trimmed[close + 1] != ':') return null
                if (!isValidPort(trimmed.substring(close + 2))) return null
            }
            val inner = trimmed.substring(1, close).substringBefore('%')
            return inner.takeIf { ':' in it }
        }

        val withoutZone = if (':' in trimmed) trimmed.substringBefore('%') else trimmed
        val firstColon = withoutZone.indexOf(':')
        if (firstColon > 0 && withoutZone.indexOf(':', firstColon + 1) < 0 && '.' in withoutZone) {
            val port = withoutZone.substring(firstColon + 1)
            if (!isValidPort(port)) return null
            return withoutZone.substring(0, firstColon)
        }
        return withoutZone
    }

    private fun isValidPort(port: String): Boolean {
        if (port.isEmpty() || port.length > 5) return false
        if (port.length > 1 && port[0] == '0') return false
        for (ch in port) {
            if (ch !in '0'..'9') return false
        }
        return port.toInt() in 0..65535
    }

    private fun parseIpv4Bytes(input: String): ByteArray? {
        val parts = input.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) return null
            if (part.length > 1 && part[0] == '0') return null
            var value = 0
            for (ch in part) {
                if (ch !in '0'..'9') return null
                value = value * 10 + (ch - '0')
            }
            if (value > 255) return null
            out[i] = value.toByte()
        }
        return out
    }

    private fun parseIpv6Bytes(input: String): ByteArray? {
        if (":::" in input) return null
        val doubleColon = input.indexOf("::")
        if (doubleColon >= 0 && input.indexOf("::", doubleColon + 2) >= 0) return null

        val headStr: String
        val tailStr: String?
        if (doubleColon >= 0) {
            headStr = input.substring(0, doubleColon)
            tailStr = input.substring(doubleColon + 2)
            if (headStr.startsWith(':') || headStr.endsWith(':')) return null
            if (tailStr.startsWith(':') || tailStr.endsWith(':')) return null
        } else {
            if (input.startsWith(':') || input.endsWith(':')) return null
            headStr = input
            tailStr = null
        }

        val headAllowIpv4 = tailStr == null
        val headGroups = parseIpv6Section(headStr, allowTrailingIpv4 = headAllowIpv4) ?: return null
        val tailGroups = if (tailStr != null) {
            parseIpv6Section(tailStr, allowTrailingIpv4 = true) ?: return null
        } else {
            emptyList()
        }

        val totalExplicit = headGroups.size + tailGroups.size
        if (tailStr == null) {
            if (totalExplicit != 8) return null
        } else {
            if (totalExplicit >= 8) return null
        }

        val missingZeros = 8 - totalExplicit
        val words = IntArray(8)
        var pos = 0
        for (w in headGroups) words[pos++] = w
        pos += missingZeros
        for (w in tailGroups) words[pos++] = w

        val bytes = ByteArray(16)
        for (i in 0 until 8) {
            bytes[i * 2] = ((words[i] ushr 8) and 0xFF).toByte()
            bytes[i * 2 + 1] = (words[i] and 0xFF).toByte()
        }
        return bytes
    }

    private fun parseIpv6Section(section: String, allowTrailingIpv4: Boolean): List<Int>? {
        if (section.isEmpty()) return emptyList()
        val tokens = section.split(':')
        val groups = ArrayList<Int>(tokens.size + 1)
        for (index in tokens.indices) {
            val token = tokens[index]
            if (token.isEmpty()) return null
            if ('.' in token) {
                if (!allowTrailingIpv4 || index != tokens.lastIndex) return null
                val ipv4 = parseIpv4Bytes(token) ?: return null
                groups.add(((ipv4[0].toInt() and 0xFF) shl 8) or (ipv4[1].toInt() and 0xFF))
                groups.add(((ipv4[2].toInt() and 0xFF) shl 8) or (ipv4[3].toInt() and 0xFF))
            } else {
                if (token.length > 4) return null
                var value = 0
                for (ch in token) {
                    val hex = hexDigit(ch)
                    if (hex < 0) return null
                    value = (value shl 4) or hex
                }
                groups.add(value)
            }
        }
        return groups
    }

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }

    private fun isIpv4MappedIpv6(bytes: ByteArray): Boolean {
        for (i in 0 until 10) {
            if (bytes[i] != 0.toByte()) return false
        }
        return bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
    }

    private fun formatIpv4(bytes: ByteArray): String =
        "${bytes[0].toInt() and 0xFF}.${bytes[1].toInt() and 0xFF}.${bytes[2].toInt() and 0xFF}.${bytes[3].toInt() and 0xFF}"

    private fun formatIpv6Canonical(bytes: ByteArray): String {
        val words = IntArray(8) { i ->
            ((bytes[i * 2].toInt() and 0xFF) shl 8) or (bytes[i * 2 + 1].toInt() and 0xFF)
        }
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (words[i] != 0) {
                i++
                continue
            }
            val start = i
            while (i < 8 && words[i] == 0) i++
            val len = i - start
            if (len >= 2 && len > bestLen) {
                bestStart = start
                bestLen = len
            }
        }
        if (bestStart < 0) {
            return words.joinToString(":") { it.toString(16) }
        }
        val sb = StringBuilder(39)
        for (idx in 0 until bestStart) {
            if (idx > 0) sb.append(':')
            sb.append(words[idx].toString(16))
        }
        sb.append("::")
        for (idx in (bestStart + bestLen) until 8) {
            if (idx > bestStart + bestLen) sb.append(':')
            sb.append(words[idx].toString(16))
        }
        return sb.toString()
    }
}
