package io.tripventory.intelligence

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.backend.TripventoryApplication
import io.tripventory.backend.abuse.AiParseQuotaService
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.UserProfileService
import io.tripventory.intelligence.api.TravelProposalController
import io.tripventory.intelligence.application.AudioClip
import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedSailing
import io.tripventory.intelligence.application.ExtractedGroundTrip
import io.tripventory.intelligence.application.ExtractedStop
import io.tripventory.intelligence.application.ExtractedTravel
import io.tripventory.intelligence.application.ExtractedVisit
import io.tripventory.intelligence.application.FlightProposal
import io.tripventory.intelligence.application.PassengerNameConfirmation
import io.tripventory.intelligence.application.ProposalConfirmationService
import io.tripventory.intelligence.application.ProposalFlightLookupService
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.ProposalVerificationService
import io.tripventory.shared.domain.NameMatchVerdict
import io.tripventory.intelligence.application.TripProposal
import io.tripventory.intelligence.application.TravelTextExtractionException
import io.tripventory.intelligence.application.TravelTextExtractor
import io.tripventory.intelligence.application.TravelTextParsingService
import io.tripventory.intelligence.application.VisitProposal
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.shared.api.ParseTravelTextRequestDto
import io.tripventory.shared.api.ConfirmProposalRequestDto
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class ProposalVerificationIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var service: ProposalVerificationService
    @Autowired private lateinit var transaction: TransactionTemplate
    @Autowired private lateinit var airports: HistoricalAirportResolver
    @Autowired private lateinit var catalogue: JdbcStagedProposalRepository
    @Autowired private lateinit var profiles: UserProfileService
    @Autowired private lateinit var aiParseQuota: AiParseQuotaService
    @Autowired private lateinit var confirmation: ProposalConfirmationService
    @Autowired private lateinit var flightLookup: ProposalFlightLookupService

    private val user = UUID.randomUUID()
    private val otherUser = UUID.randomUUID()
    private val origin = UUID.randomUUID()
    private val destination = UUID.randomUUID()
    private val city = UUID.randomUUID()
    private val date = LocalDate.parse("2025-03-10")

    @BeforeEach
    fun setUp() {
        for (id in listOf(user, otherUser)) jdbc.update("INSERT INTO app_user(id) VALUES (?)", id)
        entity(origin, "AIRPORT")
        entity(destination, "AIRPORT")
        entity(city, "CITY")
    }

    @AfterEach
    fun cleanUp() {
        for (id in listOf(user, otherUser)) {
            jdbc.update("DELETE FROM activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM app_user WHERE id = ?", id)
        }
        for (id in listOf(destination, origin, city)) jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
    }

    @Test
    fun `all types round trip as owner-only staging and account deletion removes them`() {
        val flight = FlightProposal(origin, destination, date, date)
        val trip = TripProposal(listOf(city), TravelMode.TRAIN, date, date)
        val visit = VisitProposal(city, VisitDatePrecision.UNKNOWN)
        val staged = listOf(flight, trip, visit).map {
            service.stage(user, it, ProposalSource.TRAVEL_NOTE, 0.7).proposal
        }
        assertEquals(staged.toSet(), service.listForReview(user).map { it.proposal }.toSet())
        assertEquals(setOf(flight, trip, visit), staged.map { it.details }.toSet())
        assertEquals(listOf(0.7, 0.7, 0.7), staged.map { it.confidence })
        assertTrue(service.listForReview(otherUser).isEmpty())
        service.dismiss(otherUser, staged.first().id)
        assertEquals(3, service.listForReview(user).size)
        assertEquals(0, activityCount(user))
        jdbc.update("DELETE FROM app_user WHERE id = ?", user)
        assertTrue(service.listForReview(user).isEmpty())
    }

    @Test
    fun `unknown ids, wrong entity types and noncanonical matches cannot be staged`() {
        val visit = VisitProposal(UUID.randomUUID(), VisitDatePrecision.UNKNOWN)
        assertFailsWith<IllegalArgumentException> { service.stage(user, visit, ProposalSource.TRAVEL_NOTE) }
        assertFailsWith<IllegalArgumentException> {
            service.stage(user, FlightProposal(origin, city, date, date), ProposalSource.BOOKING)
        }
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'MERGED', canonical_entity_id = ? WHERE id = ?", origin, destination)
        assertFailsWith<IllegalArgumentException> {
            service.stage(user, FlightProposal(origin, destination, date, date), ProposalSource.BOOKING)
        }
        assertFailsWith<IllegalArgumentException> {
            service.stage(user, visit.copy(geoEntityId = city), ProposalSource.TRAVEL_NOTE, Double.NaN)
        }
        assertTrue(service.listForReview(user).isEmpty())
    }

    @Test
    fun `booking confirmation requires the owner and an explicit matching passenger name`() {
        val visit = VisitProposal(city, VisitDatePrecision.EXACT_DAY, date, date)
        val id = service.stage(user, visit, ProposalSource.BOOKING, 1.0, NameMatchVerdict.NO_NAME).proposal.id
        assertFailsWith<IllegalTransactionStateException> {
            service.takeForConfirmation(user, id, PassengerNameConfirmation.MATCHES)
        }
        assertFailsWith<NotFoundException> {
            transaction.execute { service.takeForConfirmation(otherUser, id, PassengerNameConfirmation.MATCHES) }
        }
        assertFailsWith<ConflictException> {
            transaction.execute { service.takeForConfirmation(user, id) }
        }
        assertFailsWith<ConflictException> {
            transaction.execute { service.takeForConfirmation(user, id, PassengerNameConfirmation.DOES_NOT_MATCH) }
        }
        transaction.execute { tx ->
            assertEquals(visit, service.takeForConfirmation(user, id, PassengerNameConfirmation.MATCHES).details)
            tx.setRollbackOnly()
        }
        assertEquals(id, service.listForReview(user).single().proposal.id)
        transaction.execute { service.takeForConfirmation(user, id, PassengerNameConfirmation.MATCHES) }
        assertTrue(service.listForReview(user).isEmpty())
        assertEquals(0, activityCount(user))
    }

    @Test
    fun `matched passenger verdict confirms without an explicit yes`() {
        val flight = FlightProposal(origin, destination, date, date)
        val id = service.stage(user, flight, ProposalSource.BOOKING, 0.8, NameMatchVerdict.MATCH).proposal.id
        transaction.execute { tx ->
            assertEquals(flight, service.takeForConfirmation(user, id).details)
            tx.setRollbackOnly()
        }
        assertEquals(id, service.listForReview(user).single().proposal.id)
    }

    @Test
    fun `explicit passenger refusal is preserved despite a matching inferred name`() {
        val flight = FlightProposal(origin, destination, date, date)
        val id = service.stage(user, flight, ProposalSource.BOOKING, 0.8, NameMatchVerdict.MATCH).proposal.id
        assertFailsWith<ConflictException> {
            transaction.execute {
                service.takeForConfirmation(user, id, PassengerNameConfirmation.DOES_NOT_MATCH)
            }
        }
        assertEquals(id, service.listForReview(user).single().proposal.id)
        assertEquals(0, activityCount(user))
    }

    @Test
    fun `a legacy match on a travel note cannot waive manual confirmation`() {
        val flight = FlightProposal(origin, destination, date, date)
        val id = service.stage(user, flight, ProposalSource.TRAVEL_NOTE, 0.8, NameMatchVerdict.MATCH).proposal.id
        assertTrue(service.listForReview(user).single().proposal.needsPassengerNameConfirmation)
        assertFailsWith<ConflictException> {
            transaction.execute { service.takeForConfirmation(user, id) }
        }
        assertEquals(0, activityCount(user))
    }

    @Test
    fun `staging persists only the passenger verdict not traveller names`() {
        jdbc.update("UPDATE app_user SET first_name = ?, first_name_source = 'USER' WHERE id = ?", "Łukasz", user)
        val flight = FlightProposal(origin, destination, date, date)
        val id = service.stage(user, flight, ProposalSource.BOOKING, 0.8, NameMatchVerdict.OTHER_NAME).proposal.id
        val row = jdbc.queryForMap(
            "SELECT details::text AS details, passenger_name_verdict FROM import_staging_proposal WHERE id = ?",
            id
        )
        assertEquals("OTHER_NAME", row["passenger_name_verdict"])
        val blob = row["details"].toString()
        assertTrue("Łukasz" !in blob)
        assertTrue("Łucja" !in blob)
    }

    private fun controllerFor(extracted: ExtractedTravel): TravelProposalController {
        val extractor = object : TravelTextExtractor {
            override fun extract(text: String, audio: AudioClip?) = extracted
        }
        val factory = StaticListableBeanFactory().apply { addBean("testExtractor", extractor) }
        val parsing = TravelTextParsingService(
            factory.getBeanProvider(TravelTextExtractor::class.java), airports, service, catalogue, profiles, aiParseQuota
        )
        return TravelProposalController(parsing, service, confirmation, flightLookup, catalogue, object : CurrentUserProvider {
            override fun requireUserId() = user
        })
    }

    @Test
    fun `mixed travel keeps ordered road stops and refuses broken routes`() {
        transaction.executeWithoutResult { status ->
            status.setRollbackOnly()
            val krk = ExtractedStop("Kraków", "Poland")
            val fra = ExtractedStop("Frankfurt", "Germany")
            val paris = ExtractedStop("Paris", "France")
            val controller = controllerFor(ExtractedTravel(
                groundTrips = listOf(
                    ExtractedGroundTrip("TRAIN", listOf(krk, fra)),
                    ExtractedGroundTrip("CAR", listOf(fra, paris, krk, fra), "2024-01-03", "2024-01-06"),
                    ExtractedGroundTrip("BUS", listOf(krk, ExtractedStop("Unknown Synthetic Stop"), paris)),
                    ExtractedGroundTrip("OTHER", listOf(krk, paris)),
                    ExtractedGroundTrip("BUS", listOf(krk, paris), "2024-01-03", "2024-01-01")
                ),
                visits = listOf(ExtractedVisit(placeName = "Frankfurt"))
            ))
            val response = controller.parse(ParseTravelTextRequestDto("Synthetic rail and road journey", true))
            assertEquals(3, response.skipped)
            assertEquals(listOf("TRAIN", "CAR"), response.proposals.map { it.travelMode })
            val car = response.proposals.last()
            assertEquals(listOf("Frankfurt", "Paris", "Kraków", "Frankfurt").map { catalogue.uniquePlaceByName(it).toString() }, car.placeIds)
            controller.confirm(UUID.fromString(car.id), ConfirmProposalRequestDto())
            assertEquals("CAR", jdbc.queryForObject("SELECT travel_mode FROM road_trip_entry WHERE user_id = ?", String::class.java, user))
        }
    }

    @Test
    fun `a missing departure must be supplied before confirmation and unknown named airports stay unmatched`() {
        transaction.executeWithoutResult { status ->
            status.setRollbackOnly()
            val controller = controllerFor(ExtractedTravel(flights = listOf(
                ExtractedFlight(missingOrigin = true, destinationIata = "FRA", departureDate = "2024-01-03"),
                ExtractedFlight(originPlace = "Unknown Synthetic Airport", destinationIata = "FRA")
            )))
            val response = controller.parse(ParseTravelTextRequestDto("Leciałem do Frankfurtu", true))
            assertEquals(1, response.skipped)
            val flight = response.proposals.single()
            assertTrue(flight.searchOrigin && flight.chooseOrigin && flight.originOptions.isEmpty())
            assertEquals("FRA", flight.destinationOptions.first().code)
            val id = UUID.fromString(flight.id)
            assertFailsWith<IllegalArgumentException> { flightLookup.lookup(user, id, null, null, null, false) }
            val krk = airports.resolve("KRK", date, "Origin").airport.geoEntityId
            controller.confirm(id, ConfirmProposalRequestDto(passengerNameMatches = true, originAirportId = krk.toString()))
            assertEquals(1, activityCount(user))
        }
    }

    @Test
    fun `undated sailing keeps both cities in order and saves only after confirmation`() {
        transaction.executeWithoutResult { status ->
            status.setRollbackOnly()
            val stockholm = UUID.randomUUID()
            entity(stockholm, "CITY")
            jdbc.update("UPDATE geo_entity SET canonical_name = 'Gdańsk' WHERE id = ?", city)
            jdbc.update("UPDATE geo_entity SET canonical_name = 'Stockholm' WHERE id = ?", stockholm)
            val extractor = object : TravelTextExtractor {
                override fun extract(text: String, audio: AudioClip?) = ExtractedTravel(
                    sailings = listOf(ExtractedSailing("Gdańsk", "Stockholm", "Poland", "Sweden"))
                )
            }
            val factory = StaticListableBeanFactory().apply { addBean("testExtractor", extractor) }
            val parsing = TravelTextParsingService(
                factory.getBeanProvider(TravelTextExtractor::class.java), airports, service, catalogue, profiles, aiParseQuota
            )
            val controller = TravelProposalController(parsing, service, confirmation, flightLookup, catalogue, object : CurrentUserProvider {
                override fun requireUserId() = user
            })
            val request = ParseTravelTextRequestDto(text = "płynąłem z Gdańska do Sztokholmu", optedIn = true)
            val proposal = controller.parse(request).proposals.single()
            assertEquals("TRIP_PROPOSAL", proposal.type)
            assertEquals("FERRY", proposal.travelMode)
            assertEquals(listOf(city.toString(), stockholm.toString()), proposal.placeIds)
            assertEquals(null, proposal.startsOn)
            assertTrue(controller.parse(request).proposals.isEmpty())
            fun saved() = jdbc.queryForList(
                "SELECT travel_mode FROM road_trip_entry WHERE user_id = ? AND starts_on IS NULL AND ends_on IS NULL",
                String::class.java, user
            )
            assertTrue(saved().isEmpty())
            controller.confirm(UUID.fromString(proposal.id), ConfirmProposalRequestDto())
            assertEquals(listOf("FERRY"), saved())
        }
    }

    @Test
    fun `Rome to Poland without a date offers every scheduled airport and requires a Polish choice`() {
        transaction.executeWithoutResult { status ->
            status.setRollbackOnly()
            val poland = requireNotNull(catalogue.uniquePlaceByName("Poland"))
            jdbc.update("UPDATE geo_entity SET canonical_name = 'Rome' WHERE id = ?", city)
            fun airport(code: String, country: UUID?, servedCity: UUID? = null, scheduled: Boolean = true) {
                val id = UUID.randomUUID()
                entity(id, "AIRPORT")
                jdbc.update(
                    """INSERT INTO airport_detail(geo_entity_id, current_iata_code, country_geo_entity_id,
                       city_geo_entity_id, scheduled_service, latitude, longitude, timezone_id)
                       VALUES (?, ?, ?, ?, ?, 41.8, 12.2, 'Europe/Rome')""",
                    id, code, country, servedCity, scheduled
                )
            }
            airport("FCO", null, city)
            val codes = ('A'..'J').map { "QZ$it" }
            codes.forEach { airport(it, poland) }
            airport("QZZ", poland, scheduled = false)
            val extractor = object : TravelTextExtractor {
                override fun extract(text: String, audio: AudioClip?) = ExtractedTravel(
                    flights = listOf(ExtractedFlight(originPlace = "Rome", destinationPlace = "Poland"))
                )
            }
            val factory = StaticListableBeanFactory().apply { addBean("testExtractor", extractor) }
            val parsing = TravelTextParsingService(
                factory.getBeanProvider(TravelTextExtractor::class.java), airports, service, catalogue, profiles, aiParseQuota
            )
            val controller = TravelProposalController(parsing, service, confirmation, flightLookup, catalogue, object : CurrentUserProvider {
                override fun requireUserId() = user
            })
            val response = controller.parse(ParseTravelTextRequestDto(text = "lecialem z rzymu do polski", optedIn = true))
            assertEquals(0, response.skipped)
            val proposal = response.proposals.single()
            assertTrue(proposal.dateUnknown && proposal.chooseDestination && !proposal.chooseOrigin)
            assertEquals("FCO", proposal.originOptions.first().code)
            val offered = proposal.destinationOptions.map { it.code }
            assertTrue(offered.containsAll(codes + "KRK"))
            assertTrue("QZZ" !in offered && "FCO" !in offered)
            val id = UUID.fromString(proposal.id)
            assertFailsWith<IllegalArgumentException> { flightLookup.lookup(user, id, null, null, date, false) }
            val foreign = UUID.fromString(proposal.originOptions.first().id)
            assertFailsWith<IllegalArgumentException> { catalogue.selectedAirport(null, poland, foreign) }
            val last = UUID.fromString(proposal.destinationOptions.last().id)
            assertEquals(last, catalogue.selectedAirport(null, poland, last))
        }
    }

    @Test
    fun `pasted booking returns only skipped count and keeps synthetic names out of API logs and staging`() {
        val passenger = "FictitiousBookingName"
        jdbc.update("UPDATE app_user SET first_name = ?, first_name_source = 'USER' WHERE id = ?", "Ada", user)
        var extractionUnavailable = false
        val extractor = object : TravelTextExtractor {
            override fun extract(text: String, audio: AudioClip?): ExtractedTravel = error("Expected explicit booking opt-in")

            override fun extractBooking(text: String): ExtractedTravel {
                if (extractionUnavailable) throw TravelTextExtractionException("Provider detail for $passenger")
                return ExtractedTravel(
                    flights = listOf(
                        ExtractedFlight(
                            originIata = "KRK", destinationIata = "FRA", departureDate = "2025-03-10",
                            passengerNames = listOf(passenger),
                        ),
                        ExtractedFlight(originPlace = passenger, destinationIata = "FRA", departureDate = "2025-03-10"),
                    ),
                    visits = listOf(ExtractedVisit(placeName = passenger)),
                    transcript = passenger,
                )
            }
        }
        val factory = StaticListableBeanFactory().apply { addBean("testBookingExtractor", extractor) }
        val parsing = TravelTextParsingService(
            factory.getBeanProvider(TravelTextExtractor::class.java), airports, service, catalogue, profiles, aiParseQuota,
        )
        val controller = TravelProposalController(parsing, service, confirmation, flightLookup, catalogue, object : CurrentUserProvider {
            override fun requireUserId(): UUID = user
        })
        val logger = LoggerFactory.getLogger(TravelTextParsingService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val previousLevel = logger.level
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        try {
            val request = ParseTravelTextRequestDto(text = "Synthetic booking for $passenger", optedIn = true, booking = true)
            val response = controller.parse(request)
            assertEquals(2, response.skipped)
            assertEquals(emptyList(), response.skippedItems)
            assertTrue(passenger !in jacksonObjectMapper().writeValueAsString(response))

            val row = jdbc.queryForMap(
                "SELECT details::text AS details, passenger_name_verdict FROM import_staging_proposal WHERE id = ?",
                UUID.fromString(response.proposals.single().id),
            )
            assertEquals("OTHER_NAME", row["passenger_name_verdict"])
            assertTrue(passenger !in row["details"].toString())

            extractionUnavailable = true
            val error = assertFailsWith<ServiceUnavailableException> { controller.parse(request) }
            assertEquals("The travel text parser is unavailable", error.message)
            assertTrue(appender.list.any { it.formattedMessage.startsWith("Proposal skipped") }, "Debug capture must see the parse path")
            assertTrue(appender.list.none { passenger in it.formattedMessage })
        } finally {
            logger.detachAppender(appender)
            logger.level = previousLevel
            appender.stop()
        }
    }

    @Test
    fun `date precision stays honest and trip and flight intervals use UTC overlap checks`() {
        val otherActivity = activity(otherUser)
        val activity = activity(user)
        val departure = FlightTime.resolve(LocalDateTime.parse("2025-03-10T10:00"), ZoneId.of("Europe/Paris"))
        val arrival = FlightTime.resolve(LocalDateTime.parse("2025-03-10T10:30"), ZoneId.of("Europe/London"))
        val exact = FlightProposal(origin, destination, date, date, departure, arrival, "LO123")
        val timed = service.stage(user, exact, ProposalSource.BOOKING)
        assertEquals(exact, timed.proposal.details)
        assertEquals(listOf(activity), timed.overlappingActivityIds)
        val datesOnly = service.stage(user, exact.copy(departure = null, arrival = null), ProposalSource.BOOKING)
        assertTrue(datesOnly.overlappingActivityIds.isEmpty())
        val trip = TripProposal(listOf(city), TravelMode.TRAIN, date, date, LocalTime.of(9, 0), LocalTime.of(9, 45), ZoneId.of("UTC"))
        assertEquals(listOf(activity), service.stage(user, trip, ProposalSource.TRAVEL_NOTE).overlappingActivityIds)
        assertTrue(service.listForReview(user).none { otherActivity in it.overlappingActivityIds })
        assertEquals(1, activityCount(user))
    }

    @Test
    fun `confirmation rechecks timeline and canonical ids after staging`() {
        val trip = TripProposal(listOf(city), TravelMode.TRAIN, date, date, LocalTime.of(9, 0), LocalTime.of(9, 45), ZoneId.of("UTC"))
        val pending = service.stage(user, trip, ProposalSource.TRAVEL_NOTE)
        assertTrue(pending.overlappingActivityIds.isEmpty())
        val activity = activity(user)
        assertEquals(listOf(activity), service.listForReview(user).single().overlappingActivityIds)
        assertFailsWith<ConflictException> {
            transaction.execute { service.takeForConfirmation(user, pending.proposal.id) }
        }
        jdbc.update("UPDATE activity SET status = 'CANCELLED' WHERE id = ?", activity)
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'DEPRECATED' WHERE id = ?", city)
        assertFailsWith<IllegalArgumentException> {
            transaction.execute { service.takeForConfirmation(user, pending.proposal.id) }
        }
        service.dismiss(user, pending.proposal.id)
        assertTrue(service.listForReview(user).isEmpty())
    }

    private fun entity(id: UUID, type: String) {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", id, type, "Test entity $id")
    }

    private fun activity(owner: UUID): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               VALUES (?, ?, 'FLIGHT', 'PLANNED', ?, ?)""".trimIndent(),
            id, owner, Timestamp.from(Instant.parse("2025-03-10T09:30:00Z")), Timestamp.from(Instant.parse("2025-03-10T10:00:00Z"))
        )
        return id
    }

    private fun activityCount(owner: UUID): Int =
        assertNotNull(jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, owner))

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_proposal_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
