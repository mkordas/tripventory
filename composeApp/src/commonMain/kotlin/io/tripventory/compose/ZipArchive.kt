package io.tripventory.compose

/** One file to hand to the user: a (flat, already sanitised) [name] and its [bytes]. */
class BinaryFile(val name: String, val bytes: ByteArray)

/**
 * Minimal ZIP writer (method 0 / stored, UTF-8 names, no zip64): PNG slides are already compressed, so storing them keeps the code
 * tiny and dependency-free in pure common Kotlin. Duplicate names (case-insensitively, as on macOS/Windows/iOS) get a numeric suffix so no entry shadows another.
 */
object ZipArchive {
    private val crcTable = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun crc32(bytes: ByteArray): Int {
        var c = -1
        for (b in bytes) c = crcTable[(c xor b.toInt()) and 0xFF] xor (c ushr 8)
        return c.inv()
    }

    fun uniqueNames(names: List<String>): List<String> {
        val seen = HashSet<String>()
        return names.map { raw ->
            var candidate = raw
            var n = 2
            while (!seen.add(candidate.lowercase())) {
                val dot = raw.lastIndexOf('.')
                candidate = if (dot > 0) raw.substring(0, dot) + "-" + n + raw.substring(dot) else "$raw-$n"
                n++
            }
            candidate
        }
    }

    fun build(files: List<BinaryFile>): ByteArray {
        require(files.size < 0xFFFF) { "too many files" }
        val names = uniqueNames(files.map { it.name })
        val out = ByteSink()
        val central = ByteSink()
        files.forEachIndexed { i, file ->
            val name = names[i].encodeToByteArray()
            val crc = crc32(file.bytes)
            val offset = out.size
            out.u32(0x04034b50); out.u16(20); out.u16(0x0800); out.u16(0); out.u16(0); out.u16(0x21)
            out.u32(crc); out.u32(file.bytes.size); out.u32(file.bytes.size); out.u16(name.size); out.u16(0)
            out.bytes(name); out.bytes(file.bytes)
            central.u32(0x02014b50); central.u16(20); central.u16(20); central.u16(0x0800); central.u16(0); central.u16(0); central.u16(0x21)
            central.u32(crc); central.u32(file.bytes.size); central.u32(file.bytes.size); central.u16(name.size)
            central.u16(0); central.u16(0); central.u16(0); central.u16(0); central.u32(0); central.u32(offset)
            central.bytes(name)
        }
        val centralOffset = out.size
        out.bytes(central.toByteArray())
        out.u32(0x06054b50); out.u16(0); out.u16(0); out.u16(files.size); out.u16(files.size)
        out.u32(central.size); out.u32(centralOffset); out.u16(0)
        return out.toByteArray()
    }

    private class ByteSink {
        private var buf = ByteArray(1024)
        var size = 0
            private set

        private fun ensure(extra: Int) {
            if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
        }

        fun u16(v: Int) { ensure(2); buf[size++] = v.toByte(); buf[size++] = (v shr 8).toByte() }
        fun u32(v: Int) { u16(v and 0xFFFF); u16(v ushr 16) }
        fun bytes(b: ByteArray) { ensure(b.size); b.copyInto(buf, size); size += b.size }
        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
