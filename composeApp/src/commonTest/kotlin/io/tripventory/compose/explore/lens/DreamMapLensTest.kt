package io.tripventory.compose.explore.lens

import io.tripventory.compose.explore.ExploreViewModel
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.explore.WantEpisode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DreamMapLensTest {

    private fun place(
        id: String,
        lat: Double? = 0.0,
        lon: Double? = 0.0,
        countries: List<String> = listOf("FRA"),
        prominence: Int = 1,
    ) = ExplorePlace(
        id = id,
        name = id,
        lat = lat,
        lon = lon,
        categoryCode = "LANDMARK",
        unescoKind = null,
        rarity = null,
        prominence = prominence,
        countryIso3 = countries,
        setCodes = emptyList(),
        artKey = null,
        componentCount = 1,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF,
    )

    private fun want(id: String, date: LocalDate) = WantEpisode(
        episodeId = "want-$id",
        placeId = id,
        wantedOn = date,
    )

    @Test
    fun `ordinary Want filter does not open the lens and can be restored`() {
        val model = ExploreViewModel("owner")
        model.setStatus(ExploreStatusFilter.WANT)
        assertFalse(model.uiState.value.dreamMapActive)
        model.toggleDreamMapLens()
        assertTrue(model.uiState.value.dreamMapActive)
        model.toggleDreamMapLens()
        assertFalse(model.uiState.value.dreamMapActive)
        assertEquals(ExploreStatusFilter.WANT, model.uiState.value.query.filter.status)
    }

    @Test
    fun `leaving the lens restores Been and explicit filter changes close it`() {
        val model = ExploreViewModel("owner")
        model.setStatus(ExploreStatusFilter.BEEN)
        model.toggleDreamMapLens()
        assertEquals(ExploreStatusFilter.WANT, model.uiState.value.query.filter.status)
        model.toggleDreamMapLens()
        assertEquals(ExploreStatusFilter.BEEN, model.uiState.value.query.filter.status)
        model.toggleDreamMapLens()
        model.setStatus(ExploreStatusFilter.NOT_BEEN)
        assertFalse(model.uiState.value.dreamMapActive)
        assertEquals(ExploreStatusFilter.NOT_BEEN, model.uiState.value.query.filter.status)
        model.toggleDreamMapLens()
        model.clearFilters()
        assertFalse(model.uiState.value.dreamMapActive)
        assertEquals(ExploreStatusFilter.ALL, model.uiState.value.query.filter.status)
    }

    @Test
    fun `known empty history renders an empty Dream Map`() {
        assertTrue(dreamMapModel(emptyList(), ExploreState.EMPTY, stateKnown = true, origin = null).isEmpty)
    }

    @Test
    fun `one and five hundred Wants count once each`() {
        val one = listOf(place("one"))
        val oneState = ExploreState(wantEpisodesByPlace = mapOf("one" to listOf(want("one", LocalDate(2026, 1, 1)))))
        assertEquals(1, dreamMapModel(one, oneState, true, null).openCount)

        val places = (0 until 500).map { index ->
            place("place-$index", countries = listOf("C${index % 3}"), prominence = index)
        }
        val episodes = places.associate { place ->
            place.id to listOf(want(place.id, LocalDate(2026, 1, 1).plus(place.prominence, DateTimeUnit.DAY)))
        }
        val state = ExploreState(wantEpisodesByPlace = episodes)
        val model = dreamMapModel(places, state, true, null)

        assertEquals(500, model.openCount)
        assertEquals(places.map { it.id }.toSet(), model.groups.flatMap { it.wants.map { row -> row.place.id } }.toSet())
    }

    @Test
    fun `a transboundary place is listed once under its combined country sides`() {
        val places = listOf(place("alps", countries = listOf("CHE", "ITA")))
        val state = ExploreState(wantEpisodesByPlace = mapOf("alps" to listOf(want("alps", LocalDate(2026, 2, 2)))))
        val model = dreamMapModel(places, state, true, null)

        assertEquals(1, model.groups.size)
        assertEquals(listOf("CHE", "ITA"), model.groups.single().countryCodes)
        assertEquals(1, model.openCount)
    }

    @Test
    fun `longest waiting sorts first while the nearest place is marked`() {
        val places = listOf(
            place("newest", lat = 50.04, lon = 10.0, prominence = 1),
            place("oldest", lat = 51.0, lon = 11.0, prominence = 2),
            place("nearest", lat = 49.99, lon = 9.99, prominence = 3),
        )
        val state = ExploreState(
            wantEpisodesByPlace = mapOf(
                "newest" to listOf(want("newest", LocalDate(2026, 3, 3))),
                "oldest" to listOf(want("oldest", LocalDate(2026, 1, 1))),
                "nearest" to listOf(want("nearest", LocalDate(2026, 2, 2))),
            ),
        )
        val model = dreamMapModel(places, state, true, GeoPoint(50.0, 10.0))

        assertEquals(listOf("oldest", "nearest", "newest"), model.groups.single().wants.map { it.place.id })
        assertEquals("nearest", model.groups.single().wants.single { it.isNearest }.place.id)
        val atNewest = dreamMapModel(places, state, true, GeoPoint(50.04, 10.0))
        assertEquals("newest", atNewest.groups.single().wants.single { it.isNearest }.place.id)
    }

    @Test
    fun `nearest uses valid component points and breaks exact ties by stable ID`() {
        val places = listOf(
            place("unmapped", lat = null, lon = null),
            place("z-direct", lat = 50.0, lon = 10.0),
            place("a-components", lat = null, lon = null).copy(
                componentCount = 2,
                componentPoints = listOf(GeoPoint(95.0, 10.0), GeoPoint(50.0, 10.0)),
            ),
        )
        val episodes = places.associate { it.id to listOf(want(it.id, LocalDate(2026, 1, 1))) }
        val model = dreamMapModel(places, ExploreState(wantEpisodesByPlace = episodes), true, GeoPoint(50.0, 10.0))

        assertEquals(3, model.openCount)
        assertEquals("a-components", model.groups.single().wants.single { it.isNearest }.place.id)
    }

    @Test
    fun `Go again is separated from a first Want`() {
        val places = listOf(place("again"))
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "again" to listOf(
                    PlaceEvidence(
                        evidenceId = "visit",
                        placeId = "again",
                        precision = EvidencePrecision.EXACT_DAY,
                        startDate = LocalDate(2026, 1, 1),
                        endDate = LocalDate(2026, 1, 1),
                    ),
                ),
            ),
            wantEpisodesByPlace = mapOf("again" to listOf(want("again", LocalDate(2026, 2, 1)))),
        )
        val model = dreamMapModel(places, state, true, null)

        assertEquals(0, model.groups.single().wants.size)
        assertEquals(1, model.groups.single().goAgain.size)
        assertEquals(InkState.GO_AGAIN, model.groups.single().goAgain.single().projection.inkState)
    }

    @Test
    fun `fulfilled dreams expose supported durations and never invent unknown ones`() {
        val exact = place("exact")
        val unknown = place("unknown")
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "exact" to listOf(
                    PlaceEvidence(
                        evidenceId = "exact-visit",
                        placeId = "exact",
                        precision = EvidencePrecision.EXACT_DAY,
                        startDate = LocalDate(2026, 2, 1),
                        endDate = LocalDate(2026, 2, 1),
                    ),
                ),
                "unknown" to listOf(
                    PlaceEvidence(
                        evidenceId = "unknown-visit",
                        placeId = "unknown",
                        precision = EvidencePrecision.UNKNOWN,
                    ),
                ),
            ),
            wantEpisodesByPlace = mapOf(
                "exact" to listOf(
                    WantEpisode(
                        episodeId = "want-exact",
                        placeId = "exact",
                        wantedOn = LocalDate(2026, 1, 1),
                    ),
                ),
                "unknown" to listOf(
                    WantEpisode(
                        episodeId = "want-unknown",
                        placeId = "unknown",
                        wantedOn = LocalDate(2026, 1, 1),
                        explicitFulfilmentEvidenceId = "unknown-visit",
                    ),
                ),
            ),
        )
        val model = dreamMapModel(listOf(exact, unknown), state, true, null)

        assertEquals(2, model.fulfilled.size)
        assertEquals(31, model.fulfilled.single { it.place.id == "exact" }.durationDays)
        assertEquals(null, model.fulfilled.single { it.place.id == "unknown" }.durationDays)
        assertEquals(null, model.fulfilled.single { it.place.id == "unknown" }.fulfilledOn)
    }
}
