package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightCountryImpactService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightPotential
import io.tripventory.aviation.application.FlightPotentialBriefing
import io.tripventory.aviation.application.FlightPotentialBriefingState
import io.tripventory.aviation.application.FlightPotentialBriefingValue
import io.tripventory.aviation.application.FlightPotentialAirport
import io.tripventory.aviation.application.FlightPotentialAssumption
import io.tripventory.aviation.application.FlightPotentialService
import io.tripventory.aviation.application.FlightPotentialVariant
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UnauthorizedException
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.domain.footprint.AirportState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Instant
import java.util.UUID

class FlightPotentialControllerTest {
    private val userId = UUID.randomUUID()
    private val flightId = UUID.randomUUID()
    private val impact = mock(FlightCountryImpactService::class.java)
    private val extras = mock(FlightExtrasService::class.java)
    private val potentialService = mock(FlightPotentialService::class.java)
    private val airportSnapshot = mock(AirportSnapshotService::class.java)
    private val currentUser = object : CurrentUserProvider {
        override fun requireUserId(): UUID = userId
    }
    private val controller = FlightExtrasController(impact, extras, potentialService, currentUser, airportSnapshot)

    @Test
    fun `potential is private non-cacheable and returns the saved plan version`() {
        val result = FlightPotential(
            flightId = flightId,
            version = 12,
            variants = listOf(
                FlightPotentialVariant(
                    assumption = FlightPotentialAssumption.CALCULATED,
                    countries = emptyList(),
                    airports = emptyList(),
                    setProgress = emptyList(),
                    trophyTiers = emptyList(),
                    truncated = false,
                )
            ),
            briefing = briefing(
                firstAircraftType = FlightPotentialBriefingValue(FlightPotentialBriefingState.KNOWN, true),
            ),
        )
        `when`(potentialService.evaluate(userId, flightId)).thenReturn(result)

        val response = controller.potential(flightId)

        assertEquals(200, response.statusCode.value())
        assertEquals("no-store", response.headers.cacheControl)
        assertEquals(flightId.toString(), response.body!!.flightId)
        assertEquals(12, response.body!!.version)
        assertEquals("CALCULATED", response.body!!.variants.single().assumption)
        assertEquals("KNOWN", response.body!!.briefing!!.firstAircraftType.state)
        assertEquals(true, response.body!!.briefing!!.firstAircraftType.value)
        val ids = listOf(flightId, UUID.randomUUID())
        val versions = ids.associateWith { 12L }
        `when`(potentialService.evaluateSelection(userId, ids, versions)).thenReturn(result)
        val combined = controller.selection(FlightPotentialRequest(ids, versions))
        assertEquals("no-store", combined.headers.cacheControl)
        assertEquals(response.body!!.copy(briefing = null), combined.body)
        verifyNoInteractions(airportSnapshot)
    }

    @Test
    fun `potential resolves touched airport identities once across variants without dropping unknowns`() {
        val knownId = UUID.randomUUID()
        val missingId = UUID.randomUUID()
        val airports = listOf(
            FlightPotentialAirport(knownId.toString(), emptySet(), setOf(AirportState.FLOWN_GATEWAY)),
            FlightPotentialAirport(missingId.toString(), emptySet(), setOf(AirportState.FLOWN_TRANSIT)),
        )
        val result = FlightPotential(flightId, 12, listOf(
            FlightPotentialVariant(FlightPotentialAssumption.TRANSIT_ASSUMED, emptyList(), airports, emptyList(), emptyList(), false),
            FlightPotentialVariant(FlightPotentialAssumption.STAY_ASSUMED, emptyList(), airports.reversed(), emptyList(), emptyList(), false),
        ), briefing())
        `when`(potentialService.evaluate(userId, flightId)).thenReturn(result)
        `when`(airportSnapshot.airportsByIds(setOf(knownId, missingId))).thenReturn(listOf(
            Airport(knownId, "KRK", "EPKK", "Krakow Airport", null, null, null, null, "OPEN")
        ))

        val response = controller.potential(flightId).body!!

        verify(airportSnapshot).airportsByIds(setOf(knownId, missingId))
        for (variant in response.variants) {
            assertEquals(2, variant.airports.size)
            val known = variant.airports.single { it.airportId == knownId.toString() }
            assertEquals("KRK", known.iataCode)
            assertEquals("Krakow Airport", known.name)
            assertEquals(listOf("FLOWN_GATEWAY"), known.afterStates)
            val missing = variant.airports.single { it.airportId == missingId.toString() }
            assertEquals(null, missing.iataCode)
            assertEquals(null, missing.name)
            assertEquals(listOf("FLOWN_TRANSIT"), missing.afterStates)
        }
    }

    @Test
    fun `unauthenticated requests use the existing authentication failure`() {
        val unauthenticated = FlightExtrasController(
            impact,
            extras,
            potentialService,
            object : CurrentUserProvider {
                override fun requireUserId(): UUID = throw UnauthorizedException("Authentication required")
            },
            airportSnapshot,
        )

        assertThrows(UnauthorizedException::class.java) { unauthenticated.potential(flightId) }
        verifyNoInteractions(potentialService, airportSnapshot)
    }

    @Test
    fun `missing and foreign flights are indistinguishable not found responses`() {
        `when`(potentialService.evaluate(userId, flightId)).thenThrow(NotFoundException("Flight was not found"))
        val foreignId = UUID.randomUUID()
        `when`(potentialService.evaluate(userId, foreignId)).thenThrow(NotFoundException("Flight was not found"))

        assertThrows(NotFoundException::class.java) { controller.potential(flightId) }
        assertThrows(NotFoundException::class.java) { controller.potential(foreignId) }
    }

    @Test
    fun `an owned non-planned flight conflicts instead of being evaluated`() {
        `when`(potentialService.evaluate(userId, flightId)).thenThrow(ConflictException("Only planned flights can be evaluated"))

        assertThrows(ConflictException::class.java) { controller.potential(flightId) }
    }

    @Test
    fun `cancelled plans conflict before any briefing is returned`() {
        `when`(potentialService.evaluate(userId, flightId)).thenThrow(ConflictException("Only planned flights can be evaluated"))

        val response = assertThrows(ConflictException::class.java) { controller.potential(flightId) }

        assertEquals("Only planned flights can be evaluated", response.message)
        verifyNoInteractions(airportSnapshot)
    }

    private fun briefing(
        firstAircraftType: FlightPotentialBriefingValue<Boolean> =
            FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
    ) = FlightPotentialBriefing(
        loadedAt = Instant.parse("2026-12-24T12:00:00Z"),
        distanceKilometers = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        distanceEarthSharePercent = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        scheduledDurationMinutes = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        clockChangeMinutes = FlightPotentialBriefingValue(FlightPotentialBriefingState.NOT_APPLICABLE),
        crossesEquator = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        crossesDateLine = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        destinationRarityTier = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        destinationAnnualPassengers = FlightPotentialBriefingValue(FlightPotentialBriefingState.NOT_APPLICABLE),
        destinationSpecialApproach = FlightPotentialBriefingValue(FlightPotentialBriefingState.UNKNOWN),
        firstAircraftType = firstAircraftType,
        firstCountry = FlightPotentialBriefingValue(FlightPotentialBriefingState.CONDITIONAL, true),
        firstAirport = FlightPotentialBriefingValue(FlightPotentialBriefingState.KNOWN, true),
    )
}
