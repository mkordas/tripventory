package io.tripventory.story

import io.tripventory.backend.abuse.AiParseQuotaService
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.application.ResolvedAirport
import io.tripventory.geography.domain.Airport
import io.tripventory.identity.application.UserProfileService
import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository.AirportOption
import io.tripventory.shared.api.ProfileDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.story.application.JdbcPlaceCandidateResolver
import io.tripventory.story.application.StoryDraftValidationPort
import io.tripventory.story.application.StoryReconstructionService
import io.tripventory.story.application.StorySignaturePlacesPort
import io.tripventory.story.application.StoryTravelContextPort
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryReconstructionServiceTest {
    private val user = UUID.randomUUID()
    private val date = "2024-06-03"
    private val flight = ExtractedFlight(originIata = "LHR", destinationIata = "KRK", departureDate = date)
    private var extracted = ExtractedStory()
    private val catalogue = mock(JdbcStagedProposalRepository::class.java)
    private val airports = mock(HistoricalAirportResolver::class.java)
    private val profiles = mock(UserProfileService::class.java)
    private val beans = DefaultListableBeanFactory().apply {
        registerSingleton("extractor", object : StoryExtractor {
            override fun extractStory(text: String, booking: Boolean, todayIso: String) = extracted
        })
    }
    private val service = StoryReconstructionService(
        beans.getBeanProvider(StoryExtractor::class.java), mock(JdbcPlaceCandidateResolver::class.java),
        airports, catalogue, profiles, mock(AiParseQuotaService::class.java), mock(JdbcTemplate::class.java),
        beans.getBeanProvider(StoryTravelContextPort::class.java),
        beans.getBeanProvider(StorySignaturePlacesPort::class.java),
        beans.getBeanProvider(StoryDraftValidationPort::class.java)
    )

    init {
        `when`(profiles.get(user)).thenReturn(ProfileDto())
        fun option(code: String): AirportOption {
            val airport = Airport(UUID.randomUUID(), code, null, code, null, null, null, null, "ACTIVE")
            `when`(airports.resolve(code, LocalDate.parse(date), "Airport")).thenReturn(ResolvedAirport(airport, code))
            `when`(airports.resolve(code, LocalDate.now(java.time.ZoneOffset.UTC), "Airport")).thenReturn(ResolvedAirport(airport, code))
            return AirportOption(airport.geoEntityId, code, code)
        }
        val london = listOf(option("LHR"), option("LGW"))
        val krakow = listOf(option("KRK"))
        for (name in listOf("London", "london")) `when`(catalogue.airportsForPlace(name)).thenReturn(london)
        for (name in listOf("Krakow", "krakow")) `when`(catalogue.airportsForPlace(name)).thenReturn(krakow)
    }

    private fun parse(text: String, booking: Boolean = false) =
        service.parse(user, StoryParseRequestDto(text = text, booking = booking))

    @Test
    fun fourConnectedFlightsStayEditableWhenAHubHasTwoPossibleAirports() {
        val hub = listOf("DXB", "DWC").map { AirportOption(UUID.randomUUID(), it, it) }
        val destination = listOf(AirportOption(UUID.randomUUID(), "CMB", "Airport"))
        val origin = listOf(AirportOption(UUID.randomUUID(), "KRK", "Airport"))
        for (alias in listOf("dubaj", "Dubaj", "dubai", "Dubai")) `when`(catalogue.airportsForPlace(alias)).thenReturn(hub)
        for (alias in listOf("colombo", "Colombo")) `when`(catalogue.airportsForPlace(alias)).thenReturn(destination)
        for (alias in listOf("kraków", "Kraków")) `when`(catalogue.airportsForPlace(alias)).thenReturn(origin)
        extracted = ExtractedStory(
            journeys = listOf(ExtractedJourney(flights = listOf(
                ExtractedFlight(originPlace = "Krakow", destinationPlace = "Dubai"),
                ExtractedFlight(originIata = "DXB", destinationPlace = "Colombo"),
                ExtractedFlight(originPlace = "Colombo", destinationIata = "DXB"),
                ExtractedFlight(originPlace = "Dubai", destinationPlace = "Krakow")
            )))
        )
        val result = parse("No-daj mój lot z Krakowa do Dubaju, który wylot do Colombo 12 stycznia 2018 " +
            "oraz powrotny z Colombo do Dubaju i z Dubaju do Krakowa 6 lutego 2018.")
        assertTrue(result.journeys.isEmpty() && result.standaloneVisits.isEmpty())
        assertEquals(emptyList(), result.missingFlights)
        assertEquals(4, result.totalFlightsCount)
        assertEquals(listOf("2018-01-12", "2018-01-12", "2018-02-06", "2018-02-06"),
            result.standaloneFlights.map { it.departureDate })
        assertEquals(listOf("KRK", null, "CMB", null), result.standaloneFlights.map { it.originIata })
        assertEquals(listOf(null, "CMB", null, "KRK"), result.standaloneFlights.map { it.destinationIata })
        assertTrue(result.standaloneFlights.all { it.originOptions.size + it.destinationOptions.size == 2 })
    }

    @Test
    fun repeatedMissingFlightsSurviveRecompute() {
        val pending = flight.copy(requiresConfirmation = true)
        extracted = ExtractedStory(
            journeys = listOf(ExtractedJourney(flights = listOf(pending))),
            standaloneFlights = listOf(pending, pending)
        )
        val result = parse("I flew LHR to KRK three times.")
        assertEquals(0, result.totalFlightsCount)
        assertTrue(result.unresolvedMentions.isEmpty())
        assertEquals(listOf("journey-1-f-1", "sf-1", "sf-2"), result.missingFlights.map { it.clientKey })
        assertTrue(result.missingFlights.all { it.origin == "LHR" && it.destination == "KRK" && it.departureDate == date })
        val request = StoryRecomputeRequestDto(journeys = result.journeys, missingFlights = result.missingFlights)
        assertEquals(result.missingFlights, service.recompute(user, request).missingFlights)
    }

    @Test
    fun commandMentionsGuardGuessedCodesAtEitherEndpoint() {
        extracted = ExtractedStory(standaloneFlights = listOf(
            flight.copy(originMention = "London", destinationMention = "Krakow")
        ))
        val result = parse("Flight from London to Krakow $date")
        val draft = result.standaloneFlights.single()
        assertEquals(date, draft.departureDate)
        assertNull(draft.originAirportId)
        assertEquals("London", draft.originLabel)
        assertEquals(listOf("LHR", "LGW"), draft.originOptions.map { it.code })
        assertEquals("LHR", parse("London (LHR) to Krakow in June.").standaloneFlights.single().originIata)
        assertEquals("LHR", parse("Flight from London to Krakow $date", booking = true).standaloneFlights.single().originIata)
        extracted = ExtractedStory(standaloneFlights = listOf(
            flight.copy(originIata = "KRK", destinationIata = "LHR", destinationMention = "London")
        ))
        assertNull(parse("Krakow to London, ref XLHRY").standaloneFlights.single().destinationAirportId)
    }

    @Test
    fun onlyNarrativesReconstructCommandsAfterExtraction() {
        val text = "Flight from LHR to KRK $date"
        assertEquals(date, parse(text).standaloneFlights.single().departureDate)
        assertTrue(parse(text, booking = true).standaloneFlights.isEmpty())
    }

    @Test
    fun invalidCodesAndAmbiguousPlacesNeverSelectAnAirport() {
        `when`(airports.resolve("ZZZ", LocalDate.parse(date), "Airport")).thenThrow(IllegalArgumentException())
        extracted = ExtractedStory(standaloneFlights = listOf(
            flight.copy(destinationIata = "ZZZ", destinationPlace = "Krakow"),
            flight.copy(originIata = null, originPlace = "London"),
            flight.copy(destinationIata = null, destinationPlace = "Krakow")
        ))
        val result = parse("LHR to ZZZ and London to Krakow.")
        assertEquals(listOf("sf-1"), result.missingFlights.map { it.clientKey })
        assertNull(result.standaloneFlights.first().originAirportId)
        assertEquals("KRK", result.standaloneFlights.last().destinationIata)
    }

    @Test
    fun invalidFlightDatesStayUnknown() {
        `when`(catalogue.airportsForPlace("Paris Orly")).thenReturn(listOf(AirportOption(UUID.randomUUID(), "ORY", "Orly")))
        val byPlace = ExtractedFlight(originPlace = "Krakow", destinationPlace = "Paris Orly", arrivalDate = "2024-02-31")
        extracted = ExtractedStory(standaloneFlights = listOf("2023-02-29", "2024-13", "02-30").map {
            byPlace.copy(departureDate = it)
        })
        val result = parse("My travel notes")
        assertEquals(3, result.standaloneFlights.size)
        assertTrue(result.standaloneFlights.all { it.dateUnknown && it.departureDate == null && it.arrivalDate == null })
    }

    @Test
    fun anExplicitCodeDoesNotSelectAnAirportOnAnotherSegment() {
        extracted = ExtractedStory(standaloneFlights = listOf(
            flight.copy(originIata = "KRK", destinationIata = "LHR", destinationPlace = "London"),
            flight.copy(originPlace = "London")
        ))
        val result = parse("Flight from KRK to LHR then from London to KRK on $date")
        assertEquals("LHR", result.standaloneFlights.first().destinationIata)
        val onward = result.standaloneFlights.last()
        assertNull(onward.originAirportId)
        assertEquals(listOf("LHR", "LGW"), onward.originOptions.map { it.code })
    }

    @Test
    fun spokenRoundTripWithAnAirportChangeReachesReviewWithoutExtraTransfers() {
        val result = parse("Pamiętam, że trzeciego czerwca 2024 poleciałam z KRK do LHR. " +
            "Potem z LGW poleciałam do KRK.")
        assertTrue(result.journeys.isEmpty() && result.standaloneVisits.isEmpty() && result.missingFlights.isEmpty())
        assertEquals(listOf("KRK-LHR", "LGW-KRK"), result.standaloneFlights.map { "${it.originIata}-${it.destinationIata}" })
        assertEquals(listOf(date, date), result.standaloneFlights.map { it.departureDate })
    }

    @Test
    fun codeInFreeNarrativeOnlySelectsTheEndpointThatMentionsIt() {
        extracted = ExtractedStory(standaloneFlights = listOf(
            flight.copy(originIata = "KRK", destinationIata = "LHR", destinationPlace = "London", destinationMention = "LHR"),
            flight.copy(originPlace = "London", originMention = "Londynu")
        ))
        val result = parse("Do Londynu przyleciałam na LHR. Z Londynu wróciłam do Krakowa, nie pamiętam z którego lotniska.")
        assertEquals("LHR", result.standaloneFlights.first().destinationIata)
        val home = result.standaloneFlights.last()
        assertNull(home.originAirportId)
        assertEquals(listOf("LHR", "LGW"), home.originOptions.map { it.code })
    }

    @Test
    fun lowerCaseCodesCanBeResolvedWithoutProviderFlights() {
        for (code in listOf("LHR", "KRK")) `when`(catalogue.hasAirportCode(code)).thenReturn(true)
        val result = parse("On $date I flew from lhr to krk.")
        assertEquals("LHR", result.standaloneFlights.single().originIata)
        assertEquals("KRK", result.standaloneFlights.single().destinationIata)
        assertTrue(result.missingFlights.isEmpty())
    }

    @Test
    fun monthAndDaySurviveReviewWithoutAnInventedYear() {
        val result = parse("I flew from Krakow to London on May 1 and flew back on May 3.")
        assertEquals(listOf("05-01", "05-03"), result.standaloneFlights.map { it.knownMonthDay })
        assertTrue(result.standaloneFlights.all { it.yearUnknown && it.departureDate == null })
    }

    @Test
    fun missingFlightHasItsOriginalParentAndPosition() {
        extracted = ExtractedStory(journeys = listOf(ExtractedJourney(flights = listOf(
            flight, flight.copy(requiresConfirmation = true), flight
        ))))
        val result = parse("LHR to KRK and back, then LHR to KRK.")
        val missing = result.missingFlights.single()
        assertEquals(result.journeys.single().clientKey, missing.journeyClientKey)
        assertEquals(1, missing.sourceIndex)
        assertEquals(listOf(0, 2), result.journeys.single().flights.map { it.sourceIndex })
    }

    @Test
    fun providerOnlyAirportCodeDoesNotOverrideAnUnknownCity() {
        extracted = ExtractedStory(standaloneFlights = listOf(flight.copy(originPlace = "Unknown city")))
        assertEquals(1, parse("We left an unknown city for KRK.").missingFlights.size)
    }

    @Test
    fun modelCodeWithoutEndpointEvidenceIsOnlyASuggestion() {
        extracted = ExtractedStory(standaloneFlights = listOf(flight))
        val draft = parse("I flew to Krakow.").standaloneFlights.single()
        assertNull(draft.originAirportId)
        assertEquals("LHR", draft.originOptions.single().code)
    }

    @Test
    fun contradictoryExplicitCodeAndCityRequireReview() {
        extracted = ExtractedStory(standaloneFlights = listOf(
            flight.copy(originPlace = "London", originIata = "KRK", destinationIata = "LHR")
        ))
        val result = parse("London (KRK) to LHR in June.")
        assertTrue(result.standaloneFlights.isEmpty())
        assertEquals("London", result.missingFlights.single().origin)
    }
}
