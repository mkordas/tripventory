package io.tripventory.compose.autopilot

/**
 * Pure-KMP PNG encoder (RFC 2083) using uncompressed DEFLATE stored blocks.
 * Emits ONLY IHDR, IDAT, and IEND — strictly zero EXIF, XMP, tEXt, or GPS metadata chunks.
 */
object AutopilotPngEncoder {
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    private val crcTable: IntArray by lazy {
        IntArray(256) { n ->
            var c = n
            repeat(8) {
                c = if ((c and 1) != 0) (0xEDB88320.toInt() xor (c ushr 1)) else (c ushr 1)
            }
            c
        }
    }

    /** Encode an ARGB pixel buffer ([width] × [height]) into a valid RGBA PNG byte array. */
    fun encodeArgb(width: Int, height: Int, argbPixels: IntArray): ByteArray {
        require(width > 0 && height > 0) { "PNG dimensions must be positive" }
        require(argbPixels.size == width * height) { "Pixel buffer size mismatch" }

        val rawRowLen = 1 + width * 4
        val raw = ByteArray(rawRowLen * height)
        var dst = 0
        var src = 0
        for (y in 0 until height) {
            raw[dst++] = 0 // Filter type: None
            for (x in 0 until width) {
                val px = argbPixels[src++]
                raw[dst++] = ((px ushr 16) and 0xFF).toByte() // R
                raw[dst++] = ((px ushr 8) and 0xFF).toByte()  // G
                raw[dst++] = (px and 0xFF).toByte()           // B
                raw[dst++] = ((px ushr 24) and 0xFF).toByte() // A
            }
        }

        val zlib = deflateStored(raw)
        val ihdr = ByteArray(13).apply {
            writeIntBE(0, width)
            writeIntBE(4, height)
            this[8] = 8 // bit depth
            this[9] = 6 // color type: RGBA
            this[10] = 0 // compression: deflate
            this[11] = 0 // filter: adaptive
            this[12] = 0 // interlace: none
        }

        val ihdrChunk = buildChunk("IHDR", ihdr)
        val idatChunk = buildChunk("IDAT", zlib)
        val iendChunk = buildChunk("IEND", ByteArray(0))

        val out = ByteArray(PNG_SIGNATURE.size + ihdrChunk.size + idatChunk.size + iendChunk.size)
        var pos = 0
        PNG_SIGNATURE.copyInto(out, pos); pos += PNG_SIGNATURE.size
        ihdrChunk.copyInto(out, pos); pos += ihdrChunk.size
        idatChunk.copyInto(out, pos); pos += idatChunk.size
        iendChunk.copyInto(out, pos)
        return out
    }

    /** Produce raw RGB24 bytes (width * height * 3) suitable for piping into ffmpeg rawvideo. */
    fun argbToRgb24(argbPixels: IntArray): ByteArray {
        val out = ByteArray(argbPixels.size * 3)
        var j = 0
        for (px in argbPixels) {
            out[j++] = ((px ushr 16) and 0xFF).toByte()
            out[j++] = ((px ushr 8) and 0xFF).toByte()
            out[j++] = (px and 0xFF).toByte()
        }
        return out
    }

    private fun deflateStored(data: ByteArray): ByteArray {
        val maxBlock = 65_535
        val blockCount = ((data.size + maxBlock - 1) / maxBlock).coerceAtLeast(1)
        val out = ByteArray(2 + data.size + blockCount * 5 + 4)
        var pos = 0
        out[pos++] = 0x78 // CMF: DEFLATE, 32K window
        out[pos++] = 0x01 // FLG: no dict, fastest, checksum valid ((0x78*256+0x01) % 31 == 0)

        var offset = 0
        for (b in 0 until blockCount) {
            val len = minOf(maxBlock, data.size - offset)
            val isFinal = (b == blockCount - 1)
            out[pos++] = if (isFinal) 1 else 0
            out[pos++] = (len and 0xFF).toByte()
            out[pos++] = ((len ushr 8) and 0xFF).toByte()
            val nlen = len.inv() and 0xFFFF
            out[pos++] = (nlen and 0xFF).toByte()
            out[pos++] = ((nlen ushr 8) and 0xFF).toByte()
            data.copyInto(out, pos, offset, offset + len)
            pos += len
            offset += len
        }
        val adler = adler32(data)
        out.writeIntBE(pos, adler)
        return out
    }

    private fun adler32(data: ByteArray): Int {
        var s1 = 1
        var s2 = 0
        for (b in data) {
            s1 = (s1 + (b.toInt() and 0xFF)) % 65_521
            s2 = (s2 + s1) % 65_521
        }
        return (s2 shl 16) or s1
    }

    private fun buildChunk(type: String, payload: ByteArray): ByteArray {
        val typeBytes = type.encodeToByteArray()
        val chunk = ByteArray(4 + 4 + payload.size + 4)
        chunk.writeIntBE(0, payload.size)
        typeBytes.copyInto(chunk, 4)
        payload.copyInto(chunk, 8)
        val crc = crc32(chunk, 4, 4 + payload.size)
        chunk.writeIntBE(8 + payload.size, crc)
        return chunk
    }

    private fun crc32(bytes: ByteArray, start: Int, length: Int): Int {
        var c = 0xFFFFFFFF.toInt()
        for (i in start until start + length) {
            val idx = (c xor (bytes[i].toInt() and 0xFF)) and 0xFF
            c = crcTable[idx] xor (c ushr 8)
        }
        return c xor 0xFFFFFFFF.toInt()
    }

    private fun ByteArray.writeIntBE(offset: Int, value: Int) {
        this[offset] = ((value ushr 24) and 0xFF).toByte()
        this[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        this[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        this[offset + 3] = (value and 0xFF).toByte()
    }
}
