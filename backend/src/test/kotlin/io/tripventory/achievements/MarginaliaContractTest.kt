package io.tripventory.achievements

import io.tripventory.achievements.api.MarginaliaController
import io.tripventory.achievements.application.JourneyFactsLoader
import io.tripventory.achievements.application.MarginaliaCatalogue
import io.tripventory.achievements.application.MarginaliaService
import io.tripventory.common.ApiExceptionHandler
import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.journey.JourneyFactsFixture
import io.tripventory.shared.domain.journey.JourneyPeriod
import io.tripventory.shared.marginalia.MarginaliaCatalogueValues
import io.tripventory.shared.marginalia.MarginaliaEngine
import io.tripventory.visits.domain.recordedSpan
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.UUID

class MarginaliaContractTest {
    private val user = UUID.randomUUID()
    private val journeys = mock(JourneyFactsLoader::class.java)
    private val fx = JourneyFactsFixture
    private val a = fx.airport(UUID.randomUUID().toString(), "AAA")
    private val b = fx.airport(UUID.randomUUID().toString(), "BBB", lat = 60.0)
    private val day = LocalDate(2025, 1, 1)
    private val flight = fx.flight(UUID.randomUUID().toString(), a, b, day, landing = LandingClass.TRANSIT, diverted = true)
    private val facts = fx.facts(listOf(flight))
    private var calls = 0
    private val service = MarginaliaService(journeys, object : MarginaliaCatalogue {
        override fun load(airportIds: Set<String>, aircraftCodes: Set<String>, language: String, today: LocalDate): MarginaliaCatalogueValues {
            calls++
            assertEquals(facts.flights.flatMap { listOf(it.departure.airport.airportId, it.arrival.airport.airportId) }.toSet(), airportIds)
            assertEquals(emptySet<String>(), aircraftCodes)
            assertEquals("pl", language)
            return MarginaliaCatalogueValues(today)
        }
    })

    @Test fun missingOptionalInputsDoNotInventCountryEvidenceOrReorderFacts() {
        `when`(journeys.loadPeriod(user, null)).thenReturn(JourneyPeriod(facts, 1))
        val response = service.summary(user, null, "pl")
        assertEquals(1, calls)
        assertEquals(MarginaliaAvailability.AVAILABLE, response.availability)
        assertEquals(0, response.coverage.airportsWithCountry)
        assertEquals(
            MarginaliaEngine.facts(facts, MarginaliaCatalogueValues(LocalDate.parse(response.asOf))).map { it.copy(ratio = 1.0) },
            response.facts.map { it.toFact() },
        )
    }

    @Test fun missingRequiredAirportDoesNotPublishMisleadingPartialAggregates() {
        `when`(journeys.loadPeriod(user, null)).thenReturn(JourneyPeriod(facts, 2))
        val result = service.summary(user, null, "pl")
        assertEquals(MarginaliaAvailability.UNAVAILABLE, result.availability)
        assertEquals(0, result.facts.size)
    }

    @Test fun authenticationPrecedesValidationAndNoAccountOrRepeatedBoundsAreAccepted() {
        var authenticated = false
        val identity = object : CurrentUserProvider {
            override fun requireUserId(): UUID = if (authenticated) user else throw UnauthorizedException("Sign in")
        }
        val mvc = MockMvcBuilders.standaloneSetup(MarginaliaController(identity, service))
            .setControllerAdvice(ApiExceptionHandler()).build()
        val path = "/api/v1/achievements/marginalia"
        mvc.perform(get(path).param("userId", user.toString())).andExpect(status().isUnauthorized)
        authenticated = true
        for (key in listOf("userId", "accountId", "USER_ID", "user.id", "userＩd", "evidence")) {
            mvc.perform(get(path).param(key, UUID.randomUUID().toString())).andExpect(status().isBadRequest)
        }
        mvc.perform(get(path).param("from", "2024-01-01")).andExpect(status().isBadRequest)
        mvc.perform(get(path).param("from", "2024-01-01", "2024-01-01").param("to", "2024-12-31")).andExpect(status().isBadRequest)
        for (end in listOf("", "2023-12-31", "2024-02-31")) {
            mvc.perform(get(path).param("from", "2024-01-01").param("to", end)).andExpect(status().isBadRequest)
        }
        verifyNoInteractions(journeys)
    }

    @Test fun unknownAndMalformedIntervalsNeverBecomeDays() {
        val start = java.time.LocalDate.of(2024, 2, 1)
        val end = start.withDayOfMonth(29)
        for (kind in listOf("UNKNOWN", "APPROXIMATE", "OPEN_ENDED", "UNRECOGNIZED")) assertNull(recordedSpan(kind, start, end))
        assertNull(recordedSpan("MONTH", start, start))
        assertNull(recordedSpan("DATE_RANGE", start, null))
        assertNull(recordedSpan("EXACT_DAY", start, end))
        assertEquals(29, recordedSpan("MONTH", start, end)?.end?.dayOfMonth)
        assertEquals(29, recordedSpan("EXACT_DAY", start, end, trip = true)?.end?.dayOfMonth)
    }
}
