package io.tripventory.shared.art

import kotlin.math.roundToInt

class PlaceArtPackException(message: String) : IllegalArgumentException(message)

data class PlaceArtIndexEntry(
    val artKey: String,
    val chunkIndex: Int,
    val offset: Int,
    val length: Int
)

data class PlaceArtPackChunk(
    val chunkIndex: Int,
    val fileName: String,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean =
        other is PlaceArtPackChunk && chunkIndex == other.chunkIndex && fileName == other.fileName && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * (31 * chunkIndex + fileName.hashCode()) + bytes.contentHashCode()
}

data class PlaceArtCompiledPack(
    val indexBytes: ByteArray,
    val chunks: List<PlaceArtPackChunk>
) {
    override fun equals(other: Any?): Boolean =
        other is PlaceArtCompiledPack && indexBytes.contentEquals(other.indexBytes) && chunks == other.chunks

    override fun hashCode(): Int = 31 * indexBytes.contentHashCode() + chunks.hashCode()
}

/**
 * Sorted index (`places-index.bin`) mapping each canonical `artKey` to its chunk file, byte offset, and byte length.
 */
class PlaceArtPackIndex private constructor(
    val chunkCount: Int,
    private val entries: List<PlaceArtIndexEntry>
) {
    val size: Int get() = entries.size
    fun allEntries(): List<PlaceArtIndexEntry> = entries
    fun artKeys(): List<String> = entries.map { it.artKey }

    /** O(log N) lookup by canonical `artKey`. */
    fun entryFor(artKey: String): PlaceArtIndexEntry? {
        var lo = 0
        var hi = entries.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = entries[mid].artKey.compareTo(artKey)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid - 1
                else -> return entries[mid]
            }
        }
        return null
    }

    companion object {
        const val INDEX_FILE_NAME: String = "places-index.bin"
        private val MAGIC = byteArrayOf('T'.code.toByte(), 'V'.code.toByte(), 'A'.code.toByte(), 'I'.code.toByte())
        private const val VERSION: Int = 1

        fun chunkFileName(chunkIndex: Int): String {
            require(chunkIndex >= 0) { "chunkIndex must be non-negative: $chunkIndex" }
            val padded = if (chunkIndex < 10) "0$chunkIndex" else chunkIndex.toString()
            return "places-$padded.bin"
        }

        internal fun encode(chunkCount: Int, entries: List<PlaceArtIndexEntry>): ByteArray {
            val out = ByteWriter()
            out.writeBytes(MAGIC)
            out.writeU16(VERSION)
            out.writeU16(chunkCount)
            out.writeI32(entries.size)
            for (entry in entries) {
                out.writeUtf8(entry.artKey)
                out.writeU16(entry.chunkIndex)
                out.writeI32(entry.offset)
                out.writeI32(entry.length)
            }
            return out.toByteArray()
        }

        fun decode(bytes: ByteArray): PlaceArtPackIndex {
            val reader = ByteReader(bytes, "index")
            reader.expectMagic(MAGIC)
            val version = reader.readU16()
            if (version != VERSION) throw PlaceArtPackException("Unsupported place-art index version $version")
            val chunkCount = reader.readU16()
            val entryCount = reader.readI32()
            if (entryCount < 0) throw PlaceArtPackException("Negative entry count in place-art index")
            val entries = ArrayList<PlaceArtIndexEntry>(entryCount)
            var previousKey: String? = null
            for (i in 0 until entryCount) {
                val key = reader.readUtf8()
                if (previousKey != null && key <= previousKey) {
                    throw PlaceArtPackException("Place-art index keys are not strictly sorted at '$key'")
                }
                previousKey = key
                val chunkIndex = reader.readU16()
                val offset = reader.readI32()
                val length = reader.readI32()
                if (chunkIndex >= chunkCount) {
                    throw PlaceArtPackException("Index entry '$key' references chunk $chunkIndex >= $chunkCount")
                }
                if (offset < 0 || length <= 0) {
                    throw PlaceArtPackException("Invalid slice ($offset, $length) for '$key'")
                }
                entries += PlaceArtIndexEntry(key, chunkIndex, offset, length)
            }
            if (reader.remaining() != 0) {
                throw PlaceArtPackException("Trailing ${reader.remaining()} bytes in place-art index")
            }
            return PlaceArtPackIndex(chunkCount, entries)
        }
    }
}

/**
 * Deterministic binary compiler and reader for Tripventory place-art packs (`TVAP` v1).
 * Chunks stay strictly below 512 KB to satisfy `verifyStaticDataPolicy`.
 */
object PlaceArtPack {
    const val MAX_ALLOWED_CHUNK_BYTES: Int = 512 * 1024
    const val DEFAULT_MAX_CHUNK_BYTES: Int = 480 * 1024
    private val CHUNK_MAGIC = byteArrayOf('T'.code.toByte(), 'V'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte())
    private const val CHUNK_VERSION: Int = 1
    private const val CHUNK_HEADER_BYTES: Int = 10 // 4 magic + 2 version + 4 recordCount
    private const val COORD_SCALE: Float = 128f

    private const val OP_MOVE: Int = 0
    private const val OP_LINE: Int = 1
    private const val OP_QUAD: Int = 2
    private const val OP_CUBIC: Int = 3
    private const val OP_CLOSE: Int = 4

    fun write(
        drawings: List<PlaceArtDrawing>,
        maxChunkBytes: Int = DEFAULT_MAX_CHUNK_BYTES
    ): PlaceArtCompiledPack {
        if (maxChunkBytes <= CHUNK_HEADER_BYTES || maxChunkBytes > MAX_ALLOWED_CHUNK_BYTES) {
            throw PlaceArtPackException(
                "maxChunkBytes must be in ${CHUNK_HEADER_BYTES + 1}..$MAX_ALLOWED_CHUNK_BYTES, got $maxChunkBytes"
            )
        }
        val sorted = drawings.sortedBy { it.artKey }
        for (i in 1 until sorted.size) {
            if (sorted[i].artKey == sorted[i - 1].artKey) {
                throw PlaceArtPackException("Duplicate artKey '${sorted[i].artKey}' in place-art pack")
            }
        }

        val chunks = mutableListOf<PlaceArtPackChunk>()
        val indexEntries = mutableListOf<PlaceArtIndexEntry>()

        var currentRecords = mutableListOf<Pair<String, ByteArray>>()
        var currentSize = CHUNK_HEADER_BYTES

        fun flushChunk() {
            if (currentRecords.isEmpty()) return
            val chunkIndex = chunks.size
            val writer = ByteWriter(currentSize)
            writer.writeBytes(CHUNK_MAGIC)
            writer.writeU16(CHUNK_VERSION)
            writer.writeI32(currentRecords.size)
            for ((key, recordBytes) in currentRecords) {
                val offset = writer.size
                writer.writeBytes(recordBytes)
                indexEntries += PlaceArtIndexEntry(key, chunkIndex, offset, recordBytes.size)
            }
            val bytes = writer.toByteArray()
            if (bytes.size >= MAX_ALLOWED_CHUNK_BYTES) {
                throw PlaceArtPackException("Compiled chunk $chunkIndex is ${bytes.size} bytes (must be < $MAX_ALLOWED_CHUNK_BYTES)")
            }
            chunks += PlaceArtPackChunk(chunkIndex, PlaceArtPackIndex.chunkFileName(chunkIndex), bytes)
            currentRecords = mutableListOf()
            currentSize = CHUNK_HEADER_BYTES
        }

        for (drawing in sorted) {
            val encoded = encodeDrawing(drawing)
            if (CHUNK_HEADER_BYTES + encoded.size > maxChunkBytes) {
                throw PlaceArtPackException(
                    "Drawing '${drawing.artKey}' (${encoded.size} bytes) exceeds chunk limit $maxChunkBytes bytes"
                )
            }
            if (currentRecords.isNotEmpty() && currentSize + encoded.size > maxChunkBytes) {
                flushChunk()
            }
            currentRecords += drawing.artKey to encoded
            currentSize += encoded.size
        }
        flushChunk()

        val indexBytes = PlaceArtPackIndex.encode(chunks.size, indexEntries)
        return PlaceArtCompiledPack(indexBytes, chunks)
    }

    /** Decodes a single drawing from a chunk using its index entry. */
    fun decodeEntry(chunkBytes: ByteArray, entry: PlaceArtIndexEntry): PlaceArtDrawing {
        validateChunkHeader(chunkBytes)
        if (entry.offset < CHUNK_HEADER_BYTES || entry.offset + entry.length > chunkBytes.size) {
            throw PlaceArtPackException("Index entry '${entry.artKey}' slice [${entry.offset}, ${entry.offset + entry.length}) out of chunk bounds (${chunkBytes.size})")
        }
        val slice = ByteReader(chunkBytes, "chunk:${entry.artKey}", entry.offset, entry.offset + entry.length)
        val drawing = decodeDrawing(slice)
        if (drawing.artKey != entry.artKey) {
            throw PlaceArtPackException("Chunk entry key '${drawing.artKey}' does not match index key '${entry.artKey}'")
        }
        if (slice.remaining() != 0) {
            throw PlaceArtPackException("Trailing ${slice.remaining()} bytes in entry '${entry.artKey}'")
        }
        return drawing
    }

    /** Decodes every drawing contained in a chunk file. */
    fun decodeChunk(chunkBytes: ByteArray): Map<String, PlaceArtDrawing> {
        val count = validateChunkHeader(chunkBytes)
        val reader = ByteReader(chunkBytes, "chunk", CHUNK_HEADER_BYTES, chunkBytes.size)
        val out = LinkedHashMap<String, PlaceArtDrawing>(count)
        for (i in 0 until count) {
            val drawing = decodeDrawing(reader)
            out[drawing.artKey] = drawing
        }
        if (reader.remaining() != 0) {
            throw PlaceArtPackException("Trailing ${reader.remaining()} bytes at end of chunk")
        }
        return out
    }

    private fun validateChunkHeader(chunkBytes: ByteArray): Int {
        val header = ByteReader(chunkBytes, "chunk-header")
        header.expectMagic(CHUNK_MAGIC)
        val version = header.readU16()
        if (version != CHUNK_VERSION) throw PlaceArtPackException("Unsupported place-art chunk version $version")
        val count = header.readI32()
        if (count < 0) throw PlaceArtPackException("Negative drawing count in chunk header")
        return count
    }

    private fun encodeDrawing(drawing: PlaceArtDrawing): ByteArray {
        val w = ByteWriter()
        w.writeUtf8(drawing.artKey)
        w.writeU8(drawing.accent1.wireId)
        w.writeU8(drawing.accent2.wireId)
        w.writeU8(drawing.layers.size)
        for (layer in drawing.layers) {
            w.writeU8(layer.id.wireId)
            w.writeU16(layer.shapes.size)
            for (shape in layer.shapes) {
                val flags = (shape.fillRule.wireId and 0x01) or
                    ((shape.lineCap.wireId and 0x03) shl 1) or
                    ((shape.lineJoin.wireId and 0x03) shl 3) or
                    (((shape.strokeWidth?.wireId ?: 0) and 0x03) shl 5)
                w.writeU8(flags)
                w.writeU8(shape.fill?.wireId ?: 0)
                w.writeU8(shape.stroke?.wireId ?: 0)
                w.writeU16(shape.commands.size)
                for (cmd in shape.commands) {
                    when (cmd) {
                        is PlaceArtCommand.MoveTo -> {
                            w.writeU8(OP_MOVE); w.writeCoord(cmd.x); w.writeCoord(cmd.y)
                        }
                        is PlaceArtCommand.LineTo -> {
                            w.writeU8(OP_LINE); w.writeCoord(cmd.x); w.writeCoord(cmd.y)
                        }
                        is PlaceArtCommand.QuadTo -> {
                            w.writeU8(OP_QUAD)
                            w.writeCoord(cmd.cx); w.writeCoord(cmd.cy)
                            w.writeCoord(cmd.x); w.writeCoord(cmd.y)
                        }
                        is PlaceArtCommand.CubicTo -> {
                            w.writeU8(OP_CUBIC)
                            w.writeCoord(cmd.c1x); w.writeCoord(cmd.c1y)
                            w.writeCoord(cmd.c2x); w.writeCoord(cmd.c2y)
                            w.writeCoord(cmd.x); w.writeCoord(cmd.y)
                        }
                        PlaceArtCommand.Close -> w.writeU8(OP_CLOSE)
                    }
                }
            }
        }
        return w.toByteArray()
    }

    private fun decodeDrawing(r: ByteReader): PlaceArtDrawing {
        val artKey = r.readUtf8()
        val accent1 = PlaceArtAccentHue.fromWireId(r.readU8())
        val accent2 = PlaceArtAccentHue.fromWireId(r.readU8())
        val layerCount = r.readU8()
        if (layerCount !in 1..4) throw PlaceArtPackException("Invalid layer count $layerCount for '$artKey'")
        val layers = ArrayList<PlaceArtLayer>(layerCount)
        for (l in 0 until layerCount) {
            val layerId = PlaceArtLayerId.fromWireId(r.readU8())
                ?: throw PlaceArtPackException("Invalid layer wire id in '$artKey'")
            val shapeCount = r.readU16()
            val shapes = ArrayList<PlaceArtShape>(shapeCount)
            for (s in 0 until shapeCount) {
                val flags = r.readU8()
                val fillRule = PlaceArtFillRule.fromWireId(flags and 0x01)
                val lineCap = PlaceArtLineCap.fromWireId((flags ushr 1) and 0x03)
                val lineJoin = PlaceArtLineJoin.fromWireId((flags ushr 3) and 0x03)
                val strokeWidth = PlaceArtStrokeWidth.fromWireId((flags ushr 5) and 0x03)
                val fillWire = r.readU8()
                val strokeWire = r.readU8()
                val fill = if (fillWire == 0) null else (PlaceArtToken.fromWireId(fillWire)
                    ?: throw PlaceArtPackException("Invalid fill token $fillWire in '$artKey'"))
                val stroke = if (strokeWire == 0) null else (PlaceArtToken.fromWireId(strokeWire)
                    ?: throw PlaceArtPackException("Invalid stroke token $strokeWire in '$artKey'"))
                val cmdCount = r.readU16()
                val commands = ArrayList<PlaceArtCommand>(cmdCount)
                for (c in 0 until cmdCount) {
                    commands += when (val op = r.readU8()) {
                        OP_MOVE -> PlaceArtCommand.MoveTo(r.readCoord(), r.readCoord())
                        OP_LINE -> PlaceArtCommand.LineTo(r.readCoord(), r.readCoord())
                        OP_QUAD -> PlaceArtCommand.QuadTo(r.readCoord(), r.readCoord(), r.readCoord(), r.readCoord())
                        OP_CUBIC -> PlaceArtCommand.CubicTo(
                            r.readCoord(), r.readCoord(),
                            r.readCoord(), r.readCoord(),
                            r.readCoord(), r.readCoord()
                        )
                        OP_CLOSE -> PlaceArtCommand.Close
                        else -> throw PlaceArtPackException("Invalid path opcode $op in '$artKey'")
                    }
                }
                shapes += PlaceArtShape(fill, stroke, strokeWidth, fillRule, lineCap, lineJoin, commands)
            }
            layers += PlaceArtLayer(layerId, shapes)
        }
        return PlaceArtDrawing(artKey, accent1, accent2, layers)
    }

    private fun ByteWriter.writeCoord(v: Float) {
        val scaled = (v * COORD_SCALE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        writeI16(scaled)
    }

    private fun ByteReader.readCoord(): Float = readI16().toFloat() / COORD_SCALE
}

private class ByteWriter(initialCapacity: Int = 256) {
    private var buf = ByteArray(initialCapacity.coerceAtLeast(16))
    var size: Int = 0
        private set

    fun writeU8(v: Int) {
        ensure(1)
        buf[size++] = (v and 0xFF).toByte()
    }

    fun writeI16(v: Int) {
        ensure(2)
        buf[size++] = ((v ushr 8) and 0xFF).toByte()
        buf[size++] = (v and 0xFF).toByte()
    }

    fun writeU16(v: Int) {
        if (v < 0 || v > 0xFFFF) throw PlaceArtPackException("u16 out of range: $v")
        writeI16(v)
    }

    fun writeI32(v: Int) {
        ensure(4)
        buf[size++] = ((v ushr 24) and 0xFF).toByte()
        buf[size++] = ((v ushr 16) and 0xFF).toByte()
        buf[size++] = ((v ushr 8) and 0xFF).toByte()
        buf[size++] = (v and 0xFF).toByte()
    }

    fun writeBytes(bytes: ByteArray) {
        ensure(bytes.size)
        bytes.copyInto(buf, size)
        size += bytes.size
    }

    fun writeUtf8(text: String) {
        val bytes = text.encodeToByteArray()
        writeU16(bytes.size)
        writeBytes(bytes)
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)

    private fun ensure(extra: Int) {
        val required = size + extra
        if (required <= buf.size) return
        var next = buf.size * 2
        while (next < required) next *= 2
        buf = buf.copyOf(next)
    }
}

private class ByteReader(
    private val buf: ByteArray,
    private val label: String,
    start: Int = 0,
    private val end: Int = buf.size
) {
    private var pos = start

    fun remaining(): Int = end - pos

    fun expectMagic(expected: ByteArray) {
        requireRemaining(expected.size)
        for (i in expected.indices) {
            if (buf[pos + i] != expected[i]) {
                throw PlaceArtPackException("Invalid magic bytes in place-art $label")
            }
        }
        pos += expected.size
    }

    fun readU8(): Int {
        requireRemaining(1)
        return buf[pos++].toInt() and 0xFF
    }

    fun readI16(): Int {
        requireRemaining(2)
        val hi = buf[pos++].toInt()
        val lo = buf[pos++].toInt() and 0xFF
        return (hi shl 8) or lo
    }

    fun readU16(): Int = readI16() and 0xFFFF

    fun readI32(): Int {
        requireRemaining(4)
        val b0 = buf[pos++].toInt() and 0xFF
        val b1 = buf[pos++].toInt() and 0xFF
        val b2 = buf[pos++].toInt() and 0xFF
        val b3 = buf[pos++].toInt() and 0xFF
        return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }

    fun readUtf8(): String {
        val len = readU16()
        requireRemaining(len)
        val text = buf.decodeToString(pos, pos + len)
        pos += len
        return text
    }

    private fun requireRemaining(n: Int) {
        if (pos + n > end) throw PlaceArtPackException("Unexpected EOF in place-art $label (needed $n bytes, have ${remaining()})")
    }
}
