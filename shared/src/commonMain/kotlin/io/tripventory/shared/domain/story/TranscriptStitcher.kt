package io.tripventory.shared.domain.story

/**
 * Deterministic chunk-boundary transcript stitcher (§7).
 *
 * When audio chunks overlap by ~1.5 s so no words are lost at boundaries, the trailing words of [existing]
 * may repeat as the leading words of [incoming]. This removes only genuine cross-boundary overlap
 * (normalized lowercase/punctuation match, up to [maxOverlapWords]) while preserving deliberate repeats
 * inside a chunk or across non-overlapping speech.
 */
object TranscriptStitcher {
    fun stitch(existing: String, incoming: String, maxOverlapWords: Int = 12): String {
        val left = existing.trim()
        val right = incoming.trim()
        if (left.isEmpty()) return right
        if (right.isEmpty()) return left

        val leftWords = left.split(WHITESPACE).filter { it.isNotEmpty() }
        val rightWords = right.split(WHITESPACE).filter { it.isNotEmpty() }
        val maxCheck = minOf(leftWords.size, rightWords.size, maxOverlapWords)

        var overlap = 0
        for (len in maxCheck downTo 1) {
            val tail = leftWords.subList(leftWords.size - len, leftWords.size).map(::normalize)
            val head = rightWords.subList(0, len).map(::normalize)
            if (tail == head && tail.any { it.isNotEmpty() }) {
                overlap = len
                break
            }
        }
        return if (overlap == 0) {
            "$left $right"
        } else {
            val remaining = rightWords.subList(overlap, rightWords.size)
            if (remaining.isEmpty()) left else "$left ${remaining.joinToString(" ")}"
        }
    }

    private fun normalize(word: String): String =
        word.lowercase().trim { !it.isLetterOrDigit() }

    private val WHITESPACE = Regex("\\s+")
}
