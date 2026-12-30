package io.tripventory.shared.flight.share

/**
 * Interoperable 20-byte BLE GATT characteristic payload shared between Android and iOS.
 * Fits within the minimum 23-byte ATT_MTU (20-byte value payload) with zero MTU negotiation.
 *
 * Frame layout (exactly 20 bytes):
 * - Byte 0: protocol version ([PROTOCOL_VERSION] = 0x01)
 * - Byte 1: flags ([FLAGS_NONE] = 0x00)
 * - Byte 2: [NearbyMatchSymbol] ordinal index (0 until entries.size)
 * - Byte 3: match number (10..99)
 * - Bytes 4..19: 16-byte opaque rotating server-issued discovery token
 *
 * Contains ZERO device name, user name, account ID, route, flight number, or permanent identifier.
 */
object FlightNearbyWireCodec {
    const val PROTOCOL_VERSION: Byte = 0x01
    const val FLAGS_NONE: Byte = 0x00
    const val HEADER_BYTES: Int = 4
    const val TOKEN_BYTES: Int = 16
    const val FRAME_BYTES: Int = HEADER_BYTES + TOKEN_BYTES // 20 bytes
    const val MIN_MATCH_NUMBER: Int = 10
    const val MAX_MATCH_NUMBER: Int = 99

    data class NearbyWireFrame(
        val version: Byte,
        val flags: Byte,
        val symbolKey: String,
        val matchNumber: String,
        val tokenHex: String,
    )

    fun encode(tokenHex: String, symbolKey: String?, matchNumber: String?): ByteArray? {
        val tokenBytes = hexToBytesOrNull(tokenHex) ?: return null
        if (tokenBytes.size != TOKEN_BYTES) return null
        val symbol = NearbyMatchSymbol.entries.firstOrNull { it.key == symbolKey } ?: return null
        val number = matchNumber?.trim()?.toIntOrNull() ?: return null
        if (number !in MIN_MATCH_NUMBER..MAX_MATCH_NUMBER) return null

        val out = ByteArray(FRAME_BYTES)
        out[0] = PROTOCOL_VERSION
        out[1] = FLAGS_NONE
        out[2] = symbol.ordinal.toByte()
        out[3] = number.toByte()
        tokenBytes.copyInto(out, destinationOffset = HEADER_BYTES)
        return out
    }

    fun decode(bytes: ByteArray?): NearbyWireFrame? {
        if (bytes == null || bytes.size != FRAME_BYTES) return null
        val version = bytes[0]
        if (version != PROTOCOL_VERSION) return null
        val flags = bytes[1]
        if (flags != FLAGS_NONE) return null
        val symbolIdx = bytes[2].toInt() and 0xFF
        if (symbolIdx !in NearbyMatchSymbol.entries.indices) return null
        val number = bytes[3].toInt() and 0xFF
        if (number !in MIN_MATCH_NUMBER..MAX_MATCH_NUMBER) return null
        val tokenHex = bytesToHex(bytes, start = HEADER_BYTES, endExclusive = FRAME_BYTES)
        return NearbyWireFrame(
            version = version,
            flags = flags,
            symbolKey = NearbyMatchSymbol.entries[symbolIdx].key,
            matchNumber = number.toString(),
            tokenHex = tokenHex,
        )
    }

    fun hexToBytesOrNull(hex: String): ByteArray? {
        val clean = hex.trim().lowercase()
        if (clean.length != TOKEN_BYTES * 2) return null
        val out = ByteArray(TOKEN_BYTES)
        for (i in 0 until TOKEN_BYTES) {
            val hi = hexDigit(clean[i * 2]) ?: return null
            val lo = hexDigit(clean[i * 2 + 1]) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun hexDigit(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> 10 + (c - 'a')
        else -> null
    }

    private const val HEX_CHARS = "0123456789abcdef"

    fun bytesToHex(bytes: ByteArray, start: Int = 0, endExclusive: Int = bytes.size): String {
        val chars = CharArray((endExclusive - start) * 2)
        var out = 0
        for (i in start until endExclusive) {
            val v = bytes[i].toInt() and 0xFF
            chars[out++] = HEX_CHARS[v ushr 4]
            chars[out++] = HEX_CHARS[v and 0x0F]
        }
        return chars.concatToString()
    }
}
