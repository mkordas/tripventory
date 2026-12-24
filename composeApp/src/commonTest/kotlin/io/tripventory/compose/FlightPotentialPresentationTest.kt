package io.tripventory.compose

import io.tripventory.shared.domain.RarityTier

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightPotentialAirportDto
import io.tripventory.shared.api.FlightPotentialBriefingDto
import io.tripventory.shared.api.FlightPotentialBriefingValueDto
import io.tripventory.shared.api.FlightPotentialCountryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightPotentialSetProgressDto
import io.tripventory.shared.api.FlightPotentialVariantDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightPotentialPresentationTest {
    @Test
    fun `rows keep the pinned country airport and set order`() {
        val variant = FlightPotentialVariantDto(
            assumption = "CALCULATED",
            countries = listOf(
                FlightPotentialCountryDto("country", beforeCounted = false, afterCounted = true),
                FlightPotentialCountryDto("old-country", beforeCounted = true, afterCounted = false),
            ),
            airports = listOf(
                FlightPotentialAirportDto(
                    airportId = "airport",
                    iataCode = "KRK",
                    name = "Krakow Airport",
                    beforeStates = listOf("GROUND_VISITED"),
                    afterStates = listOf("GROUND_VISITED", "FLOWN_GATEWAY"),
                )
            ),
            setProgress = listOf(
                FlightPotentialSetProgressDto(
                    collectionId = "set",
                    systemCode = "TEST_SET",
                    editionToken = 1,
                    beforeCollected = 0,
                    afterCollected = 1,
                    total = 2,
                    state = "AVAILABLE",
                )
            ),
        )

        val rows = flightPotentialRows(variant)

        assertEquals(
            listOf(FlightPotentialRowKind.COUNTRY, FlightPotentialRowKind.AIRPORT, FlightPotentialRowKind.SET_PROGRESS),
            rows.map { it.kind }
        )
        assertEquals(1, rows[0].gainedCountries)
        assertEquals(1, rows[0].lostCountries)
        val airport = rows[1].airports.single()
        assertEquals("airport", airport.airportId)
        assertEquals("KRK", airport.iataCode)
        assertEquals("Krakow Airport", airport.name)
        assertEquals(listOf("GROUND_VISITED"), airport.beforeStates)
        assertEquals(listOf("GROUND_VISITED", "FLOWN_GATEWAY"), airport.afterStates)
        assertEquals(0, rows[2].setProgress.single().beforeCollected)
        assertEquals(1, rows[2].setProgress.single().afterCollected)
    }

    @Test
    fun `unchanged countries earn no row and equal count set outlines remain visible`() {
        val variant = FlightPotentialVariantDto(
            assumption = "TRANSIT_ASSUMED",
            countries = listOf(FlightPotentialCountryDto("country", beforeCounted = false, afterCounted = false)),
            setProgress = listOf(
                FlightPotentialSetProgressDto(
                    collectionId = "set",
                    systemCode = "TEST_SET",
                    editionToken = 1,
                    beforeCollected = 2,
                    afterCollected = 2,
                    total = 4,
                    state = "AVAILABLE",
                )
            ),
        )

        val rows = flightPotentialRows(variant)

        assertEquals(listOf(FlightPotentialRowKind.SET_PROGRESS), rows.map { it.kind })
        assertEquals(2, rows.single().setProgress.single().beforeCollected)
        assertEquals(2, rows.single().setProgress.single().afterCollected)
    }

    @Test
    fun `potential requests wait for authoritative planned history`() {
        for (availability in FlightHistoryAvailability.entries) {
            assertEquals(availability == FlightHistoryAvailability.READY, shouldLoadFlightPotential("PLANNED", availability))
            for (status in listOf("COMPLETED", "DIVERTED", "CANCELLED")) {
                assertFalse(shouldLoadFlightPotential(status, availability))
            }
        }
    }

    @Test
    fun `stale flight or row version replies are discarded`() {
        val response = FlightPotentialDto(flightId = "flight", version = 2, variants = emptyList())

        assertTrue(isCurrentFlightPotential(response, "flight", 2))
        assertFalse(isCurrentFlightPotential(response, "other-flight", 2))
        assertFalse(isCurrentFlightPotential(response, "flight", 3))
    }

    @Test
    fun `briefing rows keep the pinned order and explicit provenance`() {
        val strings = UiStrings(UiLanguages.supported.first { it.code == "en" })
        val briefing = briefing(
            clockChange = FlightPotentialBriefingValueDto("NOT_APPLICABLE"),
            destinationRarity = FlightPotentialBriefingValueDto("KNOWN", "EPIC"),
            passengers = FlightPotentialBriefingValueDto("KNOWN", 300_000L),
            specialApproach = FlightPotentialBriefingValueDto("KNOWN", "STEEP_MOUNTAIN_STRIP"),
            firstAircraft = FlightPotentialBriefingValueDto("KNOWN", true),
            firstCountry = FlightPotentialBriefingValueDto("CONDITIONAL", true),
            firstAirport = FlightPotentialBriefingValueDto("KNOWN", true),
        )

        val rows = flightPotentialBriefingRows(briefing, strings, "a388")

        assertEquals(
            listOf(
                FlightPotentialBriefingRowKind.DISTANCE,
                FlightPotentialBriefingRowKind.DURATION,
                FlightPotentialBriefingRowKind.CLOCK_CHANGE,
                FlightPotentialBriefingRowKind.CROSSING,
                FlightPotentialBriefingRowKind.DESTINATION_RARITY,
                FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS,
                FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH,
                FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE,
                FlightPotentialBriefingRowKind.FIRST_COUNTRY,
                FlightPotentialBriefingRowKind.FIRST_AIRPORT,
            ),
            rows.map { it.kind },
        )
        assertEquals("No clock change", rows.single { it.kind == FlightPotentialBriefingRowKind.CLOCK_CHANGE }.text)
        assertEquals("Destination rarity", rows.single { it.kind == FlightPotentialBriefingRowKind.DESTINATION_RARITY }.text)
        assertEquals(RarityTier.EPIC, rows.single { it.kind == FlightPotentialBriefingRowKind.DESTINATION_RARITY }.rarity)
        assertEquals("Annual passengers: 300,000", rows.single { it.kind == FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS }.text)
        assertEquals("Steep mountain strip", rows.single { it.kind == FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH }.text)
        assertEquals("First flight on A388: Yes", rows.single { it.kind == FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE }.text)
        assertEquals("First visit to this country: If you stay", rows.single { it.kind == FlightPotentialBriefingRowKind.FIRST_COUNTRY }.text)
        assertEquals("Last briefing loaded December 24, 2026 · 12:00 UTC", flightBriefingLoadedAtText(briefing, strings))
    }

    @Test
    fun `date-only clock changes are absent and unknown facts stay explicit`() {
        val strings = UiStrings(UiLanguages.supported.first { it.code == "en" })
        val briefing = briefing(
            clockChange = FlightPotentialBriefingValueDto("NOT_APPLICABLE"),
            distance = FlightPotentialBriefingValueDto("UNKNOWN"),
            passengers = FlightPotentialBriefingValueDto("UNKNOWN"),
            specialApproach = FlightPotentialBriefingValueDto("UNKNOWN"),
            firstAircraft = FlightPotentialBriefingValueDto("UNKNOWN"),
        )

        val rows = flightPotentialBriefingRows(briefing, strings, null)

        assertEquals("Great-circle distance: Unknown", rows.single { it.kind == FlightPotentialBriefingRowKind.DISTANCE }.text)
        assertEquals("No clock change", rows.single { it.kind == FlightPotentialBriefingRowKind.CLOCK_CHANGE }.text)
        assertEquals("Annual passengers: Unknown", rows.single { it.kind == FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS }.text)
        assertEquals("Special approach: Unknown", rows.single { it.kind == FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH }.text)
        assertTrue(rows.none { it.text == "Unknown" })
        assertEquals("Aircraft type unknown", rows.single { it.kind == FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE }.text)
    }

    @Test
    fun `briefing metrics separate primary values and never invent an earth share`() {
        val strings = UiStrings(UiLanguages.supported.first { it.code == "en" })
        val known = briefing()
        val metrics = flightBriefingMetrics(known, strings)
        assertEquals(2, metrics.size)
        assertEquals("Great-circle distance", metrics.first().label)
        assertTrue(metrics.first().value.endsWith(" km"))
        assertTrue(metrics.first().detail.orEmpty().contains("25"))
        val missing = known.copy(distanceEarthSharePercent = FlightPotentialBriefingValueDto("UNKNOWN"))
        assertEquals(null, flightBriefingMetrics(missing, strings).first().detail)
        assertFalse(flightPotentialBriefingRows(missing, strings, null).first().text.contains("%"))
        val noDistance = known.copy(distanceKilometers = FlightPotentialBriefingValueDto("UNKNOWN"))
        assertEquals("Unknown", flightBriefingMetrics(noDistance, strings).first().value)
        assertEquals(null, flightBriefingMetrics(noDistance, strings).first().detail)
    }

    @Test
    fun `airport labels use exact identities never raw ids and empty state is explicit`() {
        val strings = UiStrings(UiLanguages.supported.first { it.code == "en" })
        val change = FlightPotentialAirportChange("uuid-a", "KRK", "Krakow Airport", emptyList(), listOf("FLOWN_GATEWAY"))
        assertEquals("KRK · Krakow Airport", flightPotentialAirportLabel(change, null, strings))
        val fallback = AirportSnapshotEntryDto("uuid-a", "KRK", name = "Krakow Airport", lifecycleStatus = "OPEN")
        val legacy = change.copy(iataCode = null, name = null)
        assertEquals("KRK · Krakow Airport", flightPotentialAirportLabel(legacy, fallback, strings))
        assertEquals("Airport name unavailable", flightPotentialAirportLabel(legacy, fallback.copy(geoEntityId = "uuid-b"), strings))
        assertEquals("Airport name unavailable", flightPotentialAirportLabel(legacy, null, strings))
        assertEquals("Not recorded", airportStates(emptyList(), strings))
        assertEquals("Visited by air", airportStates(change.afterStates, strings))
        val pl = UiStrings(UiLanguages.supported.first { it.code == "pl" })
        assertEquals("Odwiedzone samolotem", airportStates(listOf("FLOWN_GATEWAY"), pl))
        assertEquals("Tylko przesiadka", airportStates(listOf("FLOWN_TRANSIT"), pl))
        assertEquals("New countries: 1", strings.text(UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_NEW, "1"))
    }

    @Test
    fun `potential copy exists in all seven locales`() {
        val keys = listOf(
            UiTextAviation.FLIGHTD_POTENTIAL_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_NOTE,
            UiTextAviation.FLIGHTD_POTENTIAL_UNAVAILABLE,
            UiTextAviation.FLIGHTD_POTENTIAL_STALE,
            UiTextAviation.FLIGHTD_POTENTIAL_NONE,
            UiTextAviation.FLIGHTD_POTENTIAL_TRUNCATED,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_CALCULATED,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_TRANSIT,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_STAY,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_OVERRIDE,
            UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_NEW,
            UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_LOSE,
            UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_LINE,
            UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_UNKNOWN,
            UiTextAviation.FLIGHTD_POTENTIAL_STATE_NOT_RECORDED,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_UNNAMED,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_LINE,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_LINE_UNKNOWN_TOTAL,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_UNAVAILABLE,
            UiTextAviation.FLIGHTD_BRIEFING_DISTANCE,
            UiTextAviation.FLIGHTD_BRIEFING_DISTANCE_ONLY,
            UiTextAviation.FLIGHTD_BRIEFING_EARTH_SHARE,
            UiTextAviation.FLIGHTD_BRIEFING_DESTINATION_SECTION,
            UiTextAviation.FLIGHTD_BRIEFING_MILESTONES_SECTION,
            UiTextAviation.FLIGHTD_BRIEFING_DURATION,
            UiTextAviation.FLIGHTD_BRIEFING_CLOCK_AHEAD,
            UiTextAviation.FLIGHTD_BRIEFING_CLOCK_BEHIND,
            UiTextAviation.FLIGHTD_BRIEFING_CLOCK_NONE,
            UiTextAviation.FLIGHTD_BRIEFING_EQUATOR,
            UiTextAviation.FLIGHTD_BRIEFING_DATE_LINE,
            UiTextAviation.FLIGHTD_BRIEFING_NO_CROSSING,
            UiTextAviation.FLIGHTD_BRIEFING_NO_RARITY,
            UiTextAviation.FLIGHTD_BRIEFING_PASSENGERS,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_RUNWAY_CROSSES_ROAD,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_BEACH,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_SHORTEST_RUNWAY,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_STEEP_MOUNTAIN_STRIP,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_NARROW_VALLEY,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_ALTIPORT,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_TIDAL_BEACH,
            UiTextAviation.FLIGHTD_BRIEFING_APPROACH_ELEVATED_RUNWAY,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRCRAFT,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRCRAFT_UNKNOWN,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_COUNTRY,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRPORT,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_YES,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_NO,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_CONDITIONAL,
            UiTextAviation.FLIGHTD_BRIEFING_FIRST_UNKNOWN,
            UiTextAviation.FLIGHTD_BRIEFING_UNKNOWN,
            UiTextAviation.FLIGHTD_BRIEFING_LOADED_AT,
            UiTextAviation.AIRPORT_COLLECTOR_GATEWAY,
            UiTextAviation.AIRPORT_COLLECTOR_TRANSIT,
            UiTextAviation.AIRPORT_COLLECTOR_GROUND,
        )

        for (language in UiLanguages.supported) {
            val strings = UiStrings(language)
            for (key in keys) {
                val value = strings.text(key, "1", "2", "3", "4")
                assertTrue(value.isNotBlank() && value != key, "Missing $key for ${language.code}")
            }
        }
    }

    private fun briefing(
        clockChange: FlightPotentialBriefingValueDto<Long> = FlightPotentialBriefingValueDto("KNOWN", 0L),
        distance: FlightPotentialBriefingValueDto<Double> = FlightPotentialBriefingValueDto("KNOWN", 10_000.0),
        destinationRarity: FlightPotentialBriefingValueDto<String> = FlightPotentialBriefingValueDto("KNOWN", "EPIC"),
        passengers: FlightPotentialBriefingValueDto<Long> = FlightPotentialBriefingValueDto("NOT_APPLICABLE"),
        specialApproach: FlightPotentialBriefingValueDto<String> = FlightPotentialBriefingValueDto("KNOWN", null),
        firstAircraft: FlightPotentialBriefingValueDto<Boolean> = FlightPotentialBriefingValueDto("KNOWN", true),
        firstCountry: FlightPotentialBriefingValueDto<Boolean> = FlightPotentialBriefingValueDto("KNOWN", true),
        firstAirport: FlightPotentialBriefingValueDto<Boolean> = FlightPotentialBriefingValueDto("KNOWN", true),
    ) = FlightPotentialBriefingDto(
        loadedAt = "2026-12-24T12:00:00Z",
        distanceKilometers = distance,
        distanceEarthSharePercent = FlightPotentialBriefingValueDto("KNOWN", 25.0),
        scheduledDurationMinutes = FlightPotentialBriefingValueDto("KNOWN", 720L),
        clockChangeMinutes = clockChange,
        crossesEquator = FlightPotentialBriefingValueDto("KNOWN", true),
        crossesDateLine = FlightPotentialBriefingValueDto("KNOWN", false),
        destinationRarityTier = destinationRarity,
        destinationAnnualPassengers = passengers,
        destinationSpecialApproach = specialApproach,
        firstAircraftType = firstAircraft,
        firstCountry = firstCountry,
        firstAirport = firstAirport,
    )
}
