package io.tripventory.explore

import io.tripventory.explore.application.fulfilment
import io.tripventory.explore.application.normalizeEpisodes
import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.WantEpisodeDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ExploreProjectionTest {
    private val intent = WantEpisodeDto("first", "source", "2026-03-15T12:00:00Z")

    @Test
    fun `automatic fulfilment requires the full known interval inside the episode`() {
        val historical = visit("historical", "2026-02-01", "2026-02-28")
        val ambiguous = visit("ambiguous", "2026-03-01", "2026-03-31")
        val undated = visit("unknown", null, null)
        val sameDay = visit("today", "2026-03-15", "2026-03-15")
        val confirmed = visit("after", "2026-03-20", "2026-03-21")
        val achievement = confirmed.copy(kind = ExploreEvidenceKind.ATTRACTION_ACHIEVEMENT)
        assertNull(fulfilment(intent, listOf(historical, ambiguous, undated, sameDay, achievement)))
        assertEquals(confirmed, fulfilment(intent, listOf(historical, sameDay, confirmed)))
        assertEquals(undated, fulfilment(intent.copy(linkedEvidenceId = undated.evidenceId), listOf(undated)))
        assertNull(fulfilment(intent.copy(linkedEvidenceId = historical.evidenceId), listOf(historical)))
        assertNull(fulfilment(intent.copy(linkedEvidenceId = undated.evidenceId), emptyList()))

        val closed = intent.copy(closedAt = "2026-03-21T12:00:00Z")
        assertNull(fulfilment(closed, listOf(confirmed)))
    }

    @Test
    fun `merge clips overlapping episodes and keeps the selected evidence reference`() {
        val later = WantEpisodeDto("second", "canonical", "2026-06-02T12:00:00Z", wantedTimeUncertain = true)
        val older = intent.copy(linkedEvidenceId = "visit")
        val (closed, current) = normalizeEpisodes("canonical", listOf(later, older))
        assertEquals(later, current)
        assertEquals(older.copy(geoEntityId = "canonical", closedAt = later.wantedAt, closedTimeUncertain = true), closed)
        val disjoint = older.copy(closedAt = "2026-05-01T12:00:00Z")
        assertEquals(disjoint.copy(geoEntityId = "canonical"), normalizeEpisodes("canonical", listOf(later, disjoint)).first())
    }

    private fun visit(id: String, start: String?, end: String?) = ExploreEvidenceDto(
        "source", id, ExploreEvidenceKind.VISIT,
        when {
            start == null -> "UNKNOWN"
            start == end -> "EXACT_DAY"
            else -> "DATE_RANGE"
        },
        start, end,
    )
}
