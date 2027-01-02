package io.tripventory.shared.domain.timeline

/** Why a Google Timeline file could not be read at all. Carries no part of the file. */
enum class TimelineProblem { NOT_TIMELINE, DAMAGED, TOO_LARGE, EMPTY }

class TimelineReadException(val problem: TimelineProblem) : Exception(problem.name)

/** Where a record was found. The on-device list of iOS is a bare array. */
enum class TimelineSection(val key: String?) {
    SEMANTIC("semanticSegments"), OBJECTS("timelineObjects"), LOCATIONS("locations"), RAW("rawSignals"), LIST(null)
}

/**
 * Cuts a Timeline export into single records while its bytes arrive, in any chunks and with the sections in any order.
 * Only one record is ever held in memory, so the size of the file does not matter. The rest (Wi-Fi scans, the frequent
 * places of the persona) is passed over and never becomes text.
 */
class TimelineStream(private val onRecord: (TimelineSection, String) -> Unit, private val onOversized: () -> Unit = {}) {
    private var depth = 0
    /** One bit per level: set for an array. */
    private var arrays = 0L
    private var inString = false
    private var escaped = false
    private var root: TimelineSection? = null
    private var section: TimelineSection? = null
    private var started = false
    private var done = false
    private var key = ByteArray(32)
    private var keyLength = 0
    private var lastString = ""
    private var pending: String? = null
    private var record = ByteArray(4096)
    private var length = 0
    private var capturing = false
    private var oversized = false
    private var bom = 0
    /** Sections seen, also empty ones: an export without records is still an export. */
    val sections = linkedSetOf<TimelineSection>()
    var bytes = 0L; private set

    private val recordDepth get() = if (root == TimelineSection.LIST) 1 else 2

    fun feed(chunk: ByteArray, size: Int = chunk.size) {
        bytes += size
        if (bytes > MAX_BYTES) throw TimelineReadException(TimelineProblem.TOO_LARGE)
        for (i in 0 until size) step(chunk[i])
    }

    private fun fail(problem: TimelineProblem = TimelineProblem.DAMAGED): Nothing = throw TimelineReadException(problem)

    private fun step(b: Byte) {
        val c = b.toInt()
        if (capturing) put(b)
        if (inString) {
            if (!capturing && depth == 1 && (c != QUOTE || escaped)) { if (keyLength < key.size) key[keyLength] = b; keyLength++ }
            when {
                escaped -> escaped = false
                c == BACKSLASH -> escaped = true
                c == QUOTE -> {
                    inString = false
                    if (!capturing && depth == 1) lastString = if (keyLength > key.size) "" else key.decodeToString(0, keyLength)
                }
            }
            return
        }
        when (c) {
            SPACE, TAB, CR, LF -> {}
            QUOTE -> { if (!started || done) fail(TimelineProblem.NOT_TIMELINE); inString = true; keyLength = 0 }
            COLON -> if (depth == 1 && root == null) pending = lastString
            COMMA -> if (depth == 1) pending = null
            OPEN_OBJECT, OPEN_ARRAY -> open(b, c == OPEN_ARRAY)
            CLOSE_OBJECT, CLOSE_ARRAY -> close(c == CLOSE_ARRAY)
            else -> if (!started) { if (b == BOM[bom.coerceAtMost(2)] && bom < 3) bom++ else fail(TimelineProblem.NOT_TIMELINE) } else if (done) fail()
        }
    }

    private fun open(b: Byte, array: Boolean) {
        if (done) fail()
        if (!started) {
            started = true
            if (array) { root = TimelineSection.LIST; section = root; sections += TimelineSection.LIST }
        } else if (depth == 1 && root == null && array) {
            section = TimelineSection.entries.firstOrNull { it.key != null && it.key == pending }?.also { sections += it }
        } else if (!capturing && !array && section != null && depth == recordDepth) {
            capturing = true; oversized = false; length = 0
            put(b)
        }
        if (depth >= MAX_DEPTH) fail()
        arrays = if (array) arrays or (1L shl depth) else arrays and (1L shl depth).inv()
        depth++
    }

    private fun close(array: Boolean) {
        if (depth == 0 || ((arrays shr (depth - 1)) and 1L == 1L) != array) fail()
        depth--
        if (capturing && depth == recordDepth) {
            capturing = false
            val at = section
            if (oversized) onOversized() else if (at != null && (at != TimelineSection.RAW || mentionsPosition())) onRecord(at, record.decodeToString(0, length))
            if (record.size > KEEP_BYTES) record = ByteArray(4096)
        }
        if (depth == 1 && root == null) section = null
        if (depth == 0) done = true
    }

    private fun put(b: Byte) {
        if (oversized) return
        if (length == record.size) {
            if (length >= MAX_RECORD) { oversized = true; return }
            record = record.copyOf(length * 2)
        }
        record[length++] = b
    }

    /** Raw signals are mostly Wi-Fi scans; the name of the first field tells without reading further. */
    private fun mentionsPosition(): Boolean {
        val first = (0 until length).firstOrNull { record[it].toInt() == QUOTE } ?: return false
        if (first + POSITION.size > length) return false
        return POSITION.indices.all { record[first + it] == POSITION[it] } || record.decodeToString(0, minOf(length, 4096)).contains("\"position\"")
    }

    fun end() {
        if (!started) fail(TimelineProblem.NOT_TIMELINE)
        if (!done || inString) fail()
        if (sections.isEmpty()) fail(TimelineProblem.NOT_TIMELINE)
    }

    companion object {
        /** Far above any export seen; a guard against a wrong file, and the reader says so instead of cutting it. */
        const val MAX_BYTES = 2L * 1024 * 1024 * 1024
        private const val MAX_RECORD = 8 * 1024 * 1024
        private const val KEEP_BYTES = 256 * 1024
        private const val MAX_DEPTH = 60
        private const val QUOTE = 34; private const val BACKSLASH = 92; private const val COLON = 58; private const val COMMA = 44
        private const val OPEN_OBJECT = 123; private const val CLOSE_OBJECT = 125; private const val OPEN_ARRAY = 91; private const val CLOSE_ARRAY = 93
        private const val SPACE = 32; private const val TAB = 9; private const val CR = 13; private const val LF = 10
        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        private val POSITION = "\"position\"".encodeToByteArray()

        /**
         * Whether the first bytes of a file look like a Timeline export, so the general picker of Travel files can route it
         * here before its own size limit applies. Null when the beginning does not tell.
         */
        fun recognises(head: ByteArray): Boolean? {
            val text = head.decodeToString().trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (!text.startsWith("{") && !text.startsWith("[")) return false
            if (Regex("\"(semanticSegments|timelineObjects|rawSignals|userLocationProfile)\"\\s*:").containsMatchIn(text)) return true
            if (text.startsWith("{") && Regex("^\\{\\s*\"locations\"\\s*:\\s*\\[").containsMatchIn(text)) return true
            if (text.startsWith("[") && Regex("\"(startTime|endTime)\"\\s*:").containsMatchIn(text) &&
                Regex("\"(visit|activity|timelinePath|timelineMemory)\"\\s*:").containsMatchIn(text)) return true
            return null
        }
    }
}
