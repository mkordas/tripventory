package io.tripventory.compose.achievements

import io.tripventory.compose.PlaceActionTarget
import io.tripventory.shared.api.AchievementMemberDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class AchievementMemberActionTest {
    private val jpn = CountryItemDto(
        geoEntityId = "00000000-0000-0000-0000-000000000001",
        name = "Japan",
        isoAlpha2 = "JP",
        isoAlpha3 = "JPN",
        mapKey = "JPN",
        annualVisitors = 25_000_000,
    )
    private val waw = AirportSnapshotEntryDto(
        geoEntityId = "00000000-0000-0000-0000-000000000010",
        iataCode = "WAW",
        icaoCode = "EPWA",
        name = "Warsaw Chopin Airport",
        cityName = "Warsaw",
        countryName = "Poland",
        lifecycleStatus = "OPEN",
    )
    private val sightId = "11111111-1111-1111-1111-111111111111"

    @Test
    fun countrySetVisitedOpensProfileAndUnvisitedShowsPopup() {
        val countries = mapOf("JPN" to jpn)
        val visited = resolveAchievementMemberAction(
            "UN_CONTINENT_AS", AchievementMemberDto("JPN", "Japan", collected = true), countries, emptyMap(), "Japan"
        )
        assertEquals(ResolvedChecklistAction.OpenCountry("JPN"), visited)

        val unvisited = resolveAchievementMemberAction(
            "UN_193_COUNTRIES", AchievementMemberDto("JPN", "Japan", collected = false), countries, emptyMap(), "Japan"
        )
        val popup = assertIs<ResolvedChecklistAction.ShowPopup>(unvisited)
        val target = assertIs<PlaceActionTarget.Country>(popup.target)
        assertEquals("JPN", target.mapKey)
        assertEquals(jpn, target.countryItem)
    }

    @Test
    fun territorySetMatchesCountryActionRules() {
        val res = resolveAchievementMemberAction(
            "ISO_249_TERRITORIES", AchievementMemberDto("JPN", "Japan", collected = false), emptyMap(), emptyMap(), "Japan"
        )
        val popup = assertIs<ResolvedChecklistAction.ShowPopup>(res)
        assertIs<PlaceActionTarget.Country>(popup.target)
    }

    @Test
    fun airportEditionResolvesByIcaoIataAndIata() {
        val airports = mapOf("EPWA:WAW" to waw, "WAW" to waw)
        val visited = resolveAchievementMemberAction(
            "AIRPORT_COMPLETION_PL", AchievementMemberDto("EPWA:WAW", "WAW", collected = true), emptyMap(), airports, "WAW"
        )
        assertEquals(ResolvedChecklistAction.OpenEntity(waw.geoEntityId), visited)

        val unvisited = resolveAchievementMemberAction(
            "AIRPORT_COMPLETION_PL", AchievementMemberDto("EPWA:WAW", "WAW", collected = false), emptyMap(), airports, "WAW"
        )
        val popup = assertIs<ResolvedChecklistAction.ShowPopup>(unvisited)
        val target = assertIs<PlaceActionTarget.Airport>(popup.target)
        assertEquals("WAW", target.iata)
        assertEquals(waw, target.airport)
    }

    @Test
    fun sightAndJourneyExperienceSetsUseEntityIdOrUuidCode() {
        val unvisitedSight = resolveAchievementMemberAction(
            "WORLD_ICONS_250", AchievementMemberDto(sightId, "Taj Mahal", collected = false), emptyMap(), emptyMap(), "Taj Mahal"
        )
        val sightPopup = assertIs<ResolvedChecklistAction.ShowPopup>(unvisitedSight)
        assertEquals(sightId, assertIs<PlaceActionTarget.Sight>(sightPopup.target).entityId)

        val visitedPhenomenon = resolveAchievementMemberAction(
            "CONFIRMED_NATURAL_PHENOMENA",
            AchievementMemberDto("aurora", "Northern Lights", collected = true, entityId = sightId),
            emptyMap(), emptyMap(), "Northern Lights"
        )
        assertEquals(ResolvedChecklistAction.OpenEntity(sightId), visitedPhenomenon)

        val missingPhenomenon = resolveAchievementMemberAction(
            "CONFIRMED_NATURAL_PHENOMENA",
            AchievementMemberDto("aurora", "Northern Lights", collected = false, entityId = null),
            emptyMap(), emptyMap(), "Northern Lights"
        )
        assertNull(missingPhenomenon)
    }

    @Test
    fun flightGoalsShowPopupWhenMissingAndNullWhenDone() {
        val missing = resolveAchievementMemberAction(
            "FLOWN_M49_CONTINENT_PAIRS",
            AchievementMemberDto("EU:AS", "EU ↔ AS", collected = false),
            emptyMap(), emptyMap(), "Europe ↔ Asia"
        )
        assertIs<PlaceActionTarget.FlightGoal>(assertIs<ResolvedChecklistAction.ShowPopup>(missing).target)

        val done = resolveAchievementMemberAction(
            "MULTI_AIRPORT_METROS",
            AchievementMemberDto("lon", "LHR · LGW", collected = true),
            emptyMap(), emptyMap(), "LHR · LGW"
        )
        assertNull(done)
    }
}
