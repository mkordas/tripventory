package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit

/**
 * Splits long Travel Story transcripts (≥ 20,000–100,000 chars) into deterministic
 * overlapping segments on paragraph/sentence boundaries and merges extraction results
 * without duplicating bridge mentions while preserving deliberate repeat visits elsewhere.
 */
object StoryTextSegmenter {
    const val SEGMENT_CHAR_LIMIT = 14_000
    const val OVERLAP_CHARS = 350

    fun segment(text: String, maxChars: Int = SEGMENT_CHAR_LIMIT, overlapChars: Int = OVERLAP_CHARS): List<String> {
        val trimmed = text.trim()
        if (trimmed.length <= maxChars) return listOf(trimmed)
        val out = mutableListOf<String>()
        var start = 0
        while (start < trimmed.length) {
            var end = (start + maxChars).coerceAtMost(trimmed.length)
            if (end < trimmed.length) {
                val paraBreak = trimmed.lastIndexOf("\n\n", end)
                val sentenceBreak = listOf(
                    trimmed.lastIndexOf(". ", end),
                    trimmed.lastIndexOf("! ", end),
                    trimmed.lastIndexOf("? ", end)
                ).maxOrNull() ?: -1
                val minAcceptable = start + (maxChars / 2)
                end = when {
                    paraBreak >= minAcceptable -> paraBreak + 2
                    sentenceBreak >= minAcceptable -> sentenceBreak + 2
                    else -> end
                }
            }
            val slice = trimmed.substring(start, end).trim()
            if (slice.isNotEmpty()) out += slice
            if (end >= trimmed.length) break
            // Include a small trailing overlap bridge so context carries across segment boundaries.
            val nextStart = (end - overlapChars).coerceAtLeast(start + 1)
            val safeStart = trimmed.indexOf(' ', nextStart).takeIf { it in nextStart until end }?.plus(1) ?: nextStart
            start = safeStart
        }
        return out
    }

    /**
     * Merges sequential [ExtractedStory] results from adjacent segments.
     * Only collapses an exact duplicate at the immediate boundary between segment N and N+1
     * (same title/year and identical visit signature); deliberate repeat visits inside the story
     * or in non-adjacent journeys are ALWAYS preserved.
     */
    fun merge(parts: List<ExtractedStory>): ExtractedStory {
        if (parts.isEmpty()) return ExtractedStory()
        if (parts.size == 1) return parts.first()

        val journeys = mutableListOf<ExtractedJourney>()
        val standaloneVisits = mutableListOf<ExtractedStoryVisit>()
        val standaloneFlights = mutableListOf<io.tripventory.intelligence.application.ExtractedFlight>()
        val contextCues = mutableListOf<io.tripventory.intelligence.application.ExtractedContextCue>()
        val suppressed = mutableListOf<io.tripventory.intelligence.application.ExtractedSuppressed>()
        val unresolved = mutableListOf<String>()

        parts.forEachIndexed { idx, part ->
            part.journeys.forEachIndexed { jIdx, j ->
                val isBoundaryDuplicate = idx > 0 && jIdx == 0 && journeys.isNotEmpty() &&
                    sameJourneySignature(journeys.last(), j)
                if (!isBoundaryDuplicate) journeys += j
            }
            part.standaloneVisits.forEachIndexed { vIdx, v ->
                val isBoundaryDup = idx > 0 && vIdx == 0 && standaloneVisits.isNotEmpty() &&
                    standaloneVisits.last().rawMention.equals(v.rawMention, ignoreCase = true) &&
                    standaloneVisits.last().time?.rawDate == v.time?.rawDate
                if (!isBoundaryDup) standaloneVisits += v
            }
            // Only collapse an exact resolved overlap at a chunk boundary. Missing
            // occurrences have independent review identities even on identical routes.
            val first = part.standaloneFlights.firstOrNull()
            val overlap = first != null && !first.requiresConfirmation &&
                first.originIata != null && first.destinationIata != null && first.departureDate != null &&
                first == parts.getOrNull(idx - 1)?.standaloneFlights?.lastOrNull()
            standaloneFlights += if (overlap) part.standaloneFlights.drop(1) else part.standaloneFlights
            contextCues += part.contextCues
            suppressed += part.suppressed
            unresolved += part.unresolvedMentions
        }

        return ExtractedStory(
            journeys = journeys,
            standaloneVisits = standaloneVisits,
            standaloneFlights = standaloneFlights,
            contextCues = contextCues.distinct(),
            suppressed = suppressed.distinctBy { it.rawMention.lowercase() to it.reason },
            unresolvedMentions = unresolved.distinct(),
            truncated = parts.any { it.truncated }
        )
    }

    private fun sameJourneySignature(a: ExtractedJourney, b: ExtractedJourney): Boolean {
        val titleMatch = !a.title.isNullOrBlank() && a.title.equals(b.title, ignoreCase = true)
        val dateMatch = a.time?.rawDate == b.time?.rawDate && a.time?.ageYears == b.time?.ageYears
        val visitNamesA = a.visits.map { (it.canonicalNameHint ?: it.rawMention).lowercase() }.toSet()
        val visitNamesB = b.visits.map { (it.canonicalNameHint ?: it.rawMention).lowercase() }.toSet()
        return titleMatch && dateMatch && visitNamesA.isNotEmpty() && visitNamesA == visitNamesB
    }
}
