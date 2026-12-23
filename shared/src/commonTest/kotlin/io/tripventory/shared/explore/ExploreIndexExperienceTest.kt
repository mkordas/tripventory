package io.tripventory.shared.explore

import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.places.PlaceSnapshotCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreIndexExperienceTest {
    private fun mask(vararg months: Int) = months.fold(0) { bits, month -> bits or (1 shl (month - 1)) }

    private fun place(id: String, experience: ExperienceSummaryDto?) = ExplorePlace(
        id = id, name = id, lat = 10.0, lon = 20.0, categoryCode = null,
        unescoKind = null, rarity = null, prominence = 1, countryIso3 = listOf("POL"),
        setCodes = emptyList(), artKey = null, componentCount = 0, componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF, experience = experience,
    )

    private val index = ExploreIndex(
        listOf(
            place(
                "winter",
                ExperienceSummaryDto(
                    bestMonthsMask = mask(11, 12, 1, 2),
                    detourWorthiness = DetourWorthiness.WORLD_JOURNEY,
                    highCrowdRisk = false,
                    stepFreeAccessible = true,
                ),
            ),
            place(
                "crowded",
                ExperienceSummaryDto(
                    bestMonthsMask = mask(6),
                    detourWorthiness = DetourWorthiness.IF_PASSING_BY,
                    highCrowdRisk = true,
                    stepFreeAccessible = false,
                ),
            ),
            place("sparse", ExperienceSummaryDto()),
            place("unknown", null),
        )
    )

    private fun ids(filter: ExploreFilter): Set<String> =
        index.query(ExploreQuery(filter = filter), ExploreState()).ids.toSet()

    @Test
    fun bestInMonthWrapsAcrossNewYearAndSkipsUnknown() {
        for (month in listOf(11, 12, 1, 2)) assertEquals(setOf("winter"), ids(ExploreFilter(bestInMonth = month)))
        assertEquals(emptySet(), ids(ExploreFilter(bestInMonth = 3)))
    }

    @Test
    fun positiveFiltersNeverMatchUnknownOrFalse() {
        assertEquals(setOf("winter"), ids(ExploreFilter(stepFreeOnly = true)))
        assertEquals(
            setOf("winter"),
            ids(ExploreFilter(detourLevels = setOf(DetourWorthiness.WORLD_JOURNEY, DetourWorthiness.MAJOR_DETOUR))),
        )
    }

    @Test
    fun crowdExclusionDropsOnlyConfirmedHighRisk() {
        assertEquals(setOf("winter", "sparse", "unknown"), ids(ExploreFilter(excludeHighCrowdRisk = true)))
    }

    @Test
    fun mapNodesAgreeWithListForExperienceFilters() {
        val query = ExploreQuery(filter = ExploreFilter(excludeHighCrowdRisk = true))
        val covered = index.nodes(query, ExploreState(), 10).flatMap {
            when (it) {
                is MapNode.Place -> listOf(it.id)
                is MapNode.Cluster -> it.memberIds
            }
        }
        assertEquals(index.query(query, ExploreState()).ids.toSet(), covered.toSet())
    }

    @Test
    fun offlineRoundTripKeepsNullsAndOlderRowsDecodeToNull() {
        val summary = ExperienceSummaryDto(bestMonthsMask = 3, highCrowdRisk = false)
        val row = PlaceSnapshotEntryDto(
            "site", "ATTRACTION", "Site",
            explore = ExploreMetadata(prominence = 1, experience = summary),
        )
        val old = row.copy(geoEntityId = "old", explore = ExploreMetadata(prominence = 2))
        val encoded = PlaceSnapshotCodec.encode(PlaceSnapshotDto("v", listOf(row, old), ExploreEdition(2, mapOf("1" to "CULTURAL"))))
        val places = PlaceSnapshotCodec.decode(encoded)!!.places
        val decoded = places[0].explore!!.experience!!
        assertEquals(summary, decoded)
        assertNull(decoded.stepFreeAccessible)
        assertNull(decoded.advanceBookingRequired)
        assertNull(places[1].explore!!.experience)
        assertTrue("experience" !in ExploreMetadata(prominence = 2).encoded())
    }
}
