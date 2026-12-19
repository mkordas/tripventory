package io.tripventory.compose.explore

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.SightScoreStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PrivateSightScorePilotTest {
    private val header = "id\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
    private val row = "example-pin\t991\t953\t944\t891\t899\thttps://example.invalid/place\tFixture."
    private val pin = CandidatePreviewPlaceDto("example-pin", "Test pin", listOf("POL"), "PEAK", 49.0, 20.0)

    @Test
    fun `file works offline and matches only the exact existing research id`() {
        val scores = PrivateSightScorePilot.parse("\uFEFF$header\r\n$row\r\n")
        val unrelated = pin.copy(id = "another-pin", aliases = listOf("example-pin"))
        val geometry = CandidatePreviewSnapshotDto("geometry", listOf(pin, unrelated))
        val displayed = PrivateSightScorePilot.apply(geometry, scores)
        assertEquals(991, displayed.places.first().score?.wow)
        assertNull(displayed.places.last().score)
        assertNull(geometry.places.first().score)
        assertEquals(geometry, PrivateSightScorePilot.apply(displayed, emptyMap()))
    }

    @Test
    fun `reviewed overlay displays without persisting any score in geometry`() {
        val reviewed = PrivateSightScorePilot.parse("$header\n$row").getValue(pin.id)
            .copy(status = SightScoreStatus.REVIEWED)
        val geometry = CandidatePreviewSnapshotDto("geometry", listOf(pin))

        val displayed = PrivateSightScorePilot.apply(geometry, mapOf(pin.id to reviewed))

        assertEquals(reviewed, displayed.places.single().score)
        assertEquals(geometry, displayed.withoutPilotScores())
    }

    @Test
    fun `reject duplicates missing columns invalid scores and executable URL schemes`() {
        for (invalid in listOf(
            "$row\n$row", row.substringBeforeLast('\t'), row.replace("991", "1001"),
            row.replace("https://example.invalid/place", "javascript:alert(1)"),
        )) assertFailsWith<IllegalArgumentException> { PrivateSightScorePilot.parse("$header\n$invalid") }
    }
}
