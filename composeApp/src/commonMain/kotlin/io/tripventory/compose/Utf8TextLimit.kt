package io.tripventory.compose

/** Count UTF-16 units in valid UTF-8 without allocating a decoded string. */
internal fun ByteArray.exceedsTextLimit(maxChars: Int): Boolean {
    if (size <= maxChars) return false
    var units = 0
    for (byte in this) {
        val b = byte.toInt() and 255
        if (b !in 0x80..0xbf) units += if (b >= 0xf0) 2 else 1
        if (units > maxChars) return true
    }
    return false
}
