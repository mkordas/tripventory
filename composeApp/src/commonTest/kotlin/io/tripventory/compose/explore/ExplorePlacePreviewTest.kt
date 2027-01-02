package io.tripventory.compose.explore

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.api.PlaceImpactPlaceDto
import io.tripventory.shared.api.PlaceImpactTravelPointsDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.EntitySetDto
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExplorePlacePreviewTest {
    @Test
    fun `serial preview uses real components and never navigates the stand-in`() {
        val west = GeoPoint(46.0, 6.0)
        val east = GeoPoint(47.0, 15.0)
        val serial = place(componentPoints = listOf(west, east)).copy(lat = 46.5, lon = 10.0)
        val fallback = assertNotNull(previewSerialNavigationGeometry(serial, null))
        assertEquals(listOf(west, east), sightNavigationPoints(fallback))
        assertTrue(previewNavigationAvailable(serial, fallback))
        val richer = EntityGeometryDto(
            components = listOf(GeoPointDto(45.0, 5.0), GeoPointDto(47.0, 15.0)),
        )
        assertEquals(richer, previewSerialNavigationGeometry(serial, richer))
        val incomplete = serial.copy(componentPoints = listOf(west))
        assertEquals(null, previewSerialNavigationGeometry(incomplete, null))
        assertTrue(!previewNavigationAvailable(incomplete, null))
        assertTrue(previewNavigationAvailable(serial.copy(componentCount = 0, componentPoints = emptyList()), null))
    }

    @Test
    fun `component marker remains centred at high pixel density`() {
        val centre = Offset(124f, 260f)
        assertEquals(IntOffset(110, 246), componentMarkerOffset(centre, radiusPx = 14f))
        assertEquals(IntOffset(82, 218), componentMarkerOffset(centre, radiusPx = 42f))
    }

    @Test
    fun `transboundary country sides are explicit and primary collection considers the full membership`() {
        val detail = EntityDetailDto(
            id = "p-carpathians",
            entityType = "ATTRACTION",
            name = "Carpathian Beech Forests",
            lifecycleStatus = "ACTIVE",
            ancestors = listOf(EntityRefDto("c-sk", "COUNTRY", "Slovakia")),
            sets = listOf(
                EntitySetDto("WORLD_UNESCO"),
                EntitySetDto("ALPHA"),
                EntitySetDto("BETA"),
                EntitySetDto("GAMMA"),
                EntitySetDto("DELTA"),
            ),
            countrySides = listOf(
                EntityRefDto("c-sk", "COUNTRY", "Slovakia"),
                EntityRefDto("c-ua", "COUNTRY", "Ukraine"),
            ),
        )
        val place = place(setCodes = listOf("WORLD_UNESCO", "ALPHA", "BETA", "GAMMA", "DELTA"))

        assertEquals(listOf("Slovakia", "Ukraine"), previewCountryNames(detail))
        assertEquals("ALPHA", primaryPreviewSet(place, detail))
        assertEquals("ALPHA", primaryPreviewSet(place, detail.copy(sets = emptyList())))
        val icons = detail.copy(sets = detail.sets.orEmpty() + EntitySetDto("WORLD_ICONS_250"))
        assertEquals("WORLD_ICONS_250", primaryPreviewSet(place, icons))
        assertEquals("WORLD_ICONS_250", primaryPreviewSet(this.place(setCodes = place.setCodes + "WORLD_ICONS_250"), null))
        assertEquals(null, primaryPreviewSet(this.place(setCodes = listOf("WORLD_UNESCO", "UNESCO_SITES")), null))
    }

    @Test
    fun `preview uses localized country names and never falls back to raw ISO codes`() {
        val detail = EntityDetailDto(
            id = "postojna", entityType = "ATTRACTION", name = "Jaskinia Postojna",
            lifecycleStatus = "ACTIVE", ancestors = listOf(
                EntityRefDto("city", "CITY", "Postojna"),
                EntityRefDto("country", "TERRITORIAL_UNIT", "Słowenia"),
            ),
        )
        assertEquals(listOf("Słowenia"), previewCountryNames(detail, listOf("SVN")))
        assertEquals(listOf("Słowenia"), previewCountryNames(null, listOf("SVN"), mapOf("SVN" to "Słowenia")))
        assertEquals(emptyList(), previewCountryNames(null, listOf("SVN")))
    }

    @Test
    fun `distance uses a verified component point only when the catalogue location is known`() {
        val bounds = GeoBounds(south = 49.0, west = 19.0, north = 51.0, east = 21.0)
        val place = place(
            componentPoints = listOf(
                GeoPoint(48.0, 18.0),
                GeoPoint(50.1, 20.1),
            ),
        )

        val distance = assertNotNull(previewDistanceKm(GeoPoint(50.0, 20.0), place, bounds))
        assertTrue(distance > 10.0 && distance < 20.0)
    }

    @Test
    fun `experience preview pills hide when null or empty and cap at two prioritized pills`() {
        assertEquals(emptyList(), resolveExploreExperiencePills(null, currentUtcMonth = 12))
        assertEquals(emptyList(), resolveExploreExperiencePills(ExperienceSummaryDto(), currentUtcMonth = 12))
        assertEquals(
            emptyList(),
            resolveExploreExperiencePills(
                ExperienceSummaryDto(
                    detourWorthiness = DetourWorthiness.IF_PASSING_BY,
                    advanceBookingRequired = false,
                    highCrowdRisk = false,
                    bestMonthsMask = 1 shl 5,
                ),
                currentUtcMonth = 12,
            ),
        )
        assertEquals(
            listOf(ExploreExperiencePillKind.WORLD_JOURNEY, ExploreExperiencePillKind.BOOK_AHEAD),
            resolveExploreExperiencePills(
                ExperienceSummaryDto(
                    detourWorthiness = DetourWorthiness.WORLD_JOURNEY,
                    advanceBookingRequired = true,
                    highCrowdRisk = true,
                    bestMonthsMask = 1 shl 11,
                ),
                currentUtcMonth = 12,
            ),
        )
        assertEquals(
            listOf(ExploreExperiencePillKind.MAJOR_DETOUR, ExploreExperiencePillKind.BEST_NOW),
            resolveExploreExperiencePills(
                ExperienceSummaryDto(
                    detourWorthiness = DetourWorthiness.MAJOR_DETOUR,
                    bestMonthsMask = 1 shl 11,
                ),
                currentUtcMonth = 12,
            ),
        )
        assertEquals(
            listOf(ExploreExperiencePillKind.CROWDED_PEAK, ExploreExperiencePillKind.BEST_NOW),
            resolveExploreExperiencePills(
                ExperienceSummaryDto(
                    detourWorthiness = DetourWorthiness.WORTH_A_STOP,
                    highCrowdRisk = true,
                    bestMonthsMask = 1 shl 11,
                ),
                currentUtcMonth = 12,
            ),
        )
    }

    @Test
    fun `place impact states require explicit sides and never claim unavailable totals`() {
        val placeId = "p-preview"
        val unresolved = impact(
            places = listOf(PlaceImpactPlaceDto(placeId, false, listOf("c1", "c2"), emptyList(), true)),
            resolved = false,
        )
        val resolved = impact(
            places = listOf(PlaceImpactPlaceDto(placeId, false, listOf("c1", "c2"), listOf("c1"), false)),
            resolved = true,
        )
        val alreadyBeen = impact(
            places = listOf(PlaceImpactPlaceDto(placeId, true, listOf("c1"), emptyList(), false)),
            resolved = true,
        )

        assertEquals(true, placeImpactAllowsCountrySides(unresolved, placeId))
        assertEquals(true, placeImpactAllowsCountrySides(resolved, placeId))
        assertEquals(false, placeImpactAllowsCountrySides(alreadyBeen, placeId))
        assertEquals(true, placeImpactMatchesSelection(resolved, placeId, setOf("c1")))
        assertEquals(false, placeImpactMatchesSelection(resolved, placeId, setOf("c1", "c2")))
        assertEquals(false, placeImpactMatchesSelection(resolved, placeId, emptySet()))
        assertEquals(false, placeImpactMatchesSelection(resolved, "other", setOf("c1")))
        assertEquals(true, placeImpactRequiresCountrySide(unresolved, placeId))
        assertEquals(false, placeImpactShowsUnavailableFamilies(unresolved, placeId))
        assertEquals(false, placeImpactRequiresCountrySide(resolved, placeId))
        assertEquals(true, placeImpactShowsUnavailableFamilies(impact(places = resolved.places, resolved = false), placeId))
        assertEquals(true, placeImpactAlreadyBeen(alreadyBeen, placeId))
        assertEquals(false, placeImpactRequiresCountrySide(alreadyBeen, placeId))
    }

    private fun impact(
        places: List<PlaceImpactPlaceDto> = emptyList(),
        resolved: Boolean,
    ) = PlaceImpactDto(
        places = places,
        travelPoints = PlaceImpactTravelPointsDto(
            beforeTotal = 0,
            afterTotal = if (resolved) 1 else 0,
            entityDelta = if (resolved) 1 else null,
            trophyDelta = if (resolved) 0 else null,
            totalDelta = if (resolved) 1 else null,
            resolved = resolved,
        ),
        setProgress = emptyList(),
        newlyUnlockedTrophyTiers = emptyList(),
        unavailableFamilyIds = if (resolved) emptyList() else listOf("missing-family"),
    )

    private fun place(
        setCodes: List<String> = emptyList(),
        componentPoints: List<GeoPoint> = emptyList(),
    ) = ExplorePlace(
        id = "p-preview",
        name = "Preview Place",
        lat = null,
        lon = null,
        categoryCode = "PARK",
        unescoKind = null,
        rarity = null,
        prominence = 1,
        countryIso3 = emptyList(),
        setCodes = setCodes,
        artKey = null,
        componentCount = componentPoints.size,
        componentPoints = componentPoints,
        autoVisit = AutoVisitMode.OFF,
    )
}
