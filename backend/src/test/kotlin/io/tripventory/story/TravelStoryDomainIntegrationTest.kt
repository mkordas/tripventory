package io.tripventory.story

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.api.RoadTripDistanceMethodology
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryOrderEdgeDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.domain.TravelMode
import io.tripventory.story.application.JourneyService
import io.tripventory.story.application.StoryCommitService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.VisitSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class TravelStoryDomainIntegrationTest {

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var candidates: io.tripventory.story.application.JdbcPlaceCandidateResolver
    @Autowired private lateinit var nearby: io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
    @Autowired private lateinit var exchange: io.tripventory.exchange.ExchangeExport
    @Autowired private lateinit var airportCatalog: io.tripventory.geography.application.AirportCatalogService
    @Autowired private lateinit var historicalAirports: io.tripventory.geography.application.HistoricalAirportResolver
    @Autowired private lateinit var airportLineage: io.tripventory.geography.application.AirportCodeLineage
    @Autowired private lateinit var objectMapper: tools.jackson.databind.ObjectMapper
    @Autowired private lateinit var commits: StoryCommitService
    @Autowired private lateinit var journeys: JourneyService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var flightRepo: FlightActivityRepository
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var archive: PersonalArchiveService

    private val userId = UUID.randomUUID()
    private lateinit var italyId: UUID
    private lateinit var polandId: UUID
    private val sienaId = UUID.randomUUID()
    private val assisiId = UUID.randomUUID()
    private val romeId = UUID.randomUUID()
    private lateinit var wawId: UUID
    private lateinit var fcoId: UUID
    private val ownedEntityIds = mutableListOf<UUID>()

    @BeforeEach
    fun setUp() {
        ownedEntityIds.clear()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", userId)
        italyId = findOrInsertCountry("Italy", "IT", "ITA")
        polandId = findOrInsertCountry("Poland", "PL", "POL")
        insertEntity(sienaId, "CITY", "Siena").also { ownedEntityIds += sienaId }
        link(italyId, sienaId)
        insertEntity(assisiId, "CITY", "Assisi").also { ownedEntityIds += assisiId }
        link(italyId, assisiId)
        insertEntity(romeId, "CITY", "Rome").also { ownedEntityIds += romeId }
        link(italyId, romeId)
        wawId = findOrInsertAirport("EPWA", "WAW", "Warsaw Chopin", polandId, "Europe/Warsaw")
        fcoId = findOrInsertAirport("LIRF", "FCO", "Rome Fiumicino", italyId, "Europe/Rome")
    }

    @AfterEach
    fun cleanUp() {
        archive.eraseAccount(userId)
        ownedEntityIds.forEach { id ->
            jdbc.update("DELETE FROM geo_entity_relationship WHERE parent_geo_entity_id = ? OR child_geo_entity_id = ?", id, id)
            jdbc.update("DELETE FROM airport_detail WHERE geo_entity_id = ?", id)
            jdbc.update("DELETE FROM territorial_unit_detail WHERE geo_entity_id = ?", id)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
        }
    }

    private fun findOrInsertCountry(name: String, alpha2: String, alpha3: String): UUID {
        jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, alpha3
        ).firstOrNull()?.let { return it }
        val id = UUID.randomUUID()
        insertEntity(id, "TERRITORIAL_UNIT", name)
        jdbc.update(
            "INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', ?, ?)",
            id, alpha2, alpha3
        )
        ownedEntityIds += id
        return id
    }

    private fun findOrInsertAirport(ident: String, iata: String, name: String, countryId: UUID, tz: String): UUID {
        jdbc.query(
            "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ? OR source_ident = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, iata, ident
        ).firstOrNull()?.let { return it }
        val id = UUID.randomUUID()
        insertEntity(id, "AIRPORT", name)
        jdbc.update(
            "INSERT INTO airport_detail(geo_entity_id, source_ident, current_iata_code, country_geo_entity_id, timezone_id) VALUES (?, ?, ?, ?, ?)",
            id, ident, iata, countryId, tz
        )
        ownedEntityIds += id
        return id
    }

    @Test
    fun `exchange preview is read only and resolves codes on the destination server`() {
        val controller = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange,candidates,nearby,jdbc,historicalAirports,airportLineage,objectMapper
        )
        val input = "Date,From,To,Flight_Number\n2021-08,WAW,FCO,LO123"
        val file = io.tripventory.shared.api.ExchangeFile("flights.csv", java.util.Base64.getEncoder().encodeToString(input.toByteArray()))
        val preview = controller.previewFile(file)
        assertEquals(preview,controller.previewFile(file))
        val f = preview.journeys.single().flights.single()
        assertTrue(f.needsPassengerConfirmation)
        assertEquals("MONTH",f.timePrecision)
        assertEquals(wawId.toString(),f.originAirportId)
        assertEquals(fcoId.toString(),f.destinationAirportId)
        val data = requireNotNull(javaClass.getResource("/exchange/italy.tvx.json")).readBytes()
        val italy = controller.previewFile(io.tripventory.shared.api.ExchangeFile("italy.json",java.util.Base64.getEncoder().encodeToString(data)))
        val trip = italy.journeys.single()
        assertEquals(6,trip.orderEdges.size)
        // The national catalogue's GeoNames city supersedes our same-name test fixture.
        val siena = trip.visits.single { it.rawMention == "Siena" }
        val canonical = jdbc.queryForObject(
            """SELECT g.id FROM geo_entity g
                JOIN geo_entity_external_id e ON e.geo_entity_id = g.id AND e.source_code = 'GEONAMES'
                JOIN geo_entity_relationship r ON r.child_geo_entity_id = g.id
                WHERE g.entity_type = 'CITY' AND g.canonical_name = 'Siena'
                  AND r.parent_geo_entity_id = ? AND g.canonical_entity_id IS NULL LIMIT 1""",
            UUID::class.java,italyId)
        assertEquals(canonical.toString(),siena.geoEntityId)
        assertFalse(siena.needsResolution)
        assertTrue(journeys.list(userId).isEmpty())

        // Unsupported export format returns IllegalArgumentException (HTTP 400), never 500.
        kotlin.test.assertFailsWith<IllegalArgumentException> { controller.export("bogus") }

        // Oversized preview requests return HTTP 413 before JSON deserialization.
        val oversizedHeader = object : org.springframework.mock.web.MockHttpServletRequest("POST", "/api/v1/stories/exchange/preview") {
            override fun getContentLengthLong(): Long = io.tripventory.exchange.ExchangeController.MAX_PREVIEW_BODY_BYTES + 1L
        }.apply {
            setContent("{}".toByteArray())
        }
        assertEquals(413, controller.preview(oversizedHeader).statusCode.value())
        val oversizedStream = object : org.springframework.mock.web.MockHttpServletRequest("POST", "/api/v1/stories/exchange/preview") {
            override fun getContentLengthLong(): Long = -1L
        }.apply {
            setContent(ByteArray(io.tripventory.exchange.ExchangeController.MAX_PREVIEW_BODY_BYTES + 1) { 'a'.code.toByte() })
        }
        assertEquals(413, controller.preview(oversizedStream).statusCode.value())

        // Historical/reused IATA ambiguity surfaces candidate airports for review instead of guessing.
        val ambiguousLineage = object : io.tripventory.geography.application.AirportCodeLineage {
            override fun holdings(iata: String) = if (iata == "OLD") listOf(
                io.tripventory.geography.application.IataHolding(wawId, "OLD", "EPWA", "Old Airport A", java.time.LocalDate.of(1980, 1, 1), java.time.LocalDate.of(1999, 12, 31), "test"),
                io.tripventory.geography.application.IataHolding(fcoId, "OLD", "LIRF", "Old Airport B", java.time.LocalDate.of(1990, 1, 1), java.time.LocalDate.of(2010, 12, 31), "test")
            ) else emptyList()
            override fun closure(airportId: UUID) = null
            override fun iataOn(airportId: UUID, date: java.time.LocalDate) = null
        }
        val ambiguousController = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange, candidates, nearby, jdbc,
            io.tripventory.geography.application.HistoricalAirportResolver(airportCatalog, ambiguousLineage),
            ambiguousLineage, objectMapper
        )
        val ambiguousInput = "Date,From,To,Flight_Number\n1995-08,OLD,FCO,LO999"
        val ambiguousPreview = ambiguousController.previewFile(
            io.tripventory.shared.api.ExchangeFile("ambiguous.csv", java.util.Base64.getEncoder().encodeToString(ambiguousInput.toByteArray()))
        )
        val ambiguousFlight = ambiguousPreview.journeys.single().flights.single()
        assertEquals(null, ambiguousFlight.originAirportId)
        assertEquals(2, ambiguousFlight.originOptions.size)
        assertEquals(fcoId.toString(), ambiguousFlight.destinationAirportId)
    }

    @Test
    fun `exchange retains unknown year and partial order through database and export`() {
        val month = StoryTimeDto(rawExpression = "--08", semantics = "WINDOW")
        val request = StoryCommitRequestDto(operationId = UUID.randomUUID().toString(), journeys = listOf(
            StoryJourneyDraftDto("j","Italy",orderMode = "PARTIAL",
                visits = listOf(StoryVisitDraftDto("v","Siena",geoEntityId = sienaId.toString(),time = month)),
                legs = listOf(StoryLegDraftDto("l","BUS","OUTBOUND",time = month.copy(rawExpression = "--07"))),
                orderEdges = listOf(io.tripventory.shared.api.StoryOrderEdgeDto("l","v")))
        ), standaloneVisits = listOf(
            StoryVisitDraftDto("sv", "Rome", geoEntityId = romeId.toString(),
                time = StoryTimeDto(rawExpression = "--08", semantics = "WINDOW", approximate = true))
        ))
        commits.commit(userId,request)
        assertTrue(commits.commit(userId,request).replayed)
        val file = exchange.export(userId,"tvx")
        val exportedTrips = io.tripventory.exchange.readExchange(file.name,java.util.Base64.getDecoder().decode(file.base64))
        val trip = exportedTrips.single { !it.clientKey.startsWith("standalone-") }
        assertEquals("--07",trip.legs.single().time?.rawExpression)
        assertEquals("--08",trip.visits.single().time.rawExpression)
        assertEquals(trip.legs.single().clientKey,trip.orderEdges.single().beforeKey)
        assertEquals(trip.visits.single().clientKey,trip.orderEdges.single().afterKey)
        val standaloneVisit = exportedTrips.single { it.clientKey.startsWith("standalone-") }.visits.single()
        assertEquals("--08", standaloneVisit.time.rawExpression)
        assertTrue(standaloneVisit.time.approximate)
        assertEquals("IT", standaloneVisit.countryCode)

        val dateOnlyFlight = exchange.flightDraft(
            io.tripventory.shared.api.ArchiveFlightDto(
                activityId = "a1", activityStatus = "COMPLETED", flightStatus = "COMPLETED",
                timePrecision = "DATE_ONLY", providerCode = "MANUAL", providerCandidateId = "synth-1",
                originAirportId = wawId.toString(), originAirportIata = "WAW",
                destinationAirportId = fcoId.toString(), destinationAirportIata = "FCO",
                scheduledDepartureLocal = "2023-08-02", scheduledArrivalLocal = "2023-08-02",
                createdAt = "2023-08-02T00:00:00Z"
            ), "f1"
        )
        assertEquals(null, dateOnlyFlight.departureTime)
        assertEquals(null, dateOnlyFlight.arrivalTime)
    }

    @Test
    fun `atomic story commit supports repeats, honest time, partial order, idempotency, and zero extra TP on repeats`() {
        val opId = UUID.randomUUID().toString()
        val request = StoryCommitRequestDto(
            operationId = opId,
            journeys = listOf(
                StoryJourneyDraftDto(
                    clientKey = "j1",
                    title = "Italy 1994",
                    time = StoryTimeDto(precision = "MONTH_RANGE", semantics = "WINDOW", startsOn = "1994-07-01", endsOn = "1994-09-30"),
                    orderMode = "UNORDERED",
                    originGeoEntityId = polandId.toString(),
                    originLabel = "Poland",
                    originSource = "EXPLICIT",
                    returnGeoEntityId = polandId.toString(),
                    returnLabel = "Poland",
                    returnSource = "EXPLICIT",
                    visits = listOf(
                        StoryVisitDraftDto(
                            clientKey = "v-siena",
                            rawMention = "Sienę",
                            geoEntityId = sienaId.toString(),
                            displayName = "Siena",
                            time = StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED")
                        ),
                        StoryVisitDraftDto(
                            clientKey = "v-assisi-1",
                            rawMention = "Asyż",
                            geoEntityId = assisiId.toString(),
                            displayName = "Assisi",
                            time = StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED")
                        )
                    ),
                    legs = listOf(
                        StoryLegDraftDto(clientKey = "l-j1", travelMode = "UNKNOWN", direction = "OUTBOUND", originGeoEntityId = polandId.toString(), originLabel = "Poland", originSource = "EXPLICIT")
                    )
                ),
                StoryJourneyDraftDto(
                    clientKey = "j2",
                    title = "Cycling to Italy",
                    time = StoryTimeDto(precision = "YEAR_RANGE", semantics = "WINDOW", startsOn = "2002-01-01", endsOn = "2003-12-31", ageYears = 18),
                    orderMode = "PARTIAL",
                    visits = listOf(
                        StoryVisitDraftDto(
                            clientKey = "v-assisi-2",
                            rawMention = "Asyżu",
                            occurrenceIndex = 1,
                            isRepeatInStory = true,
                            geoEntityId = assisiId.toString(),
                            displayName = "Assisi",
                            groupLabel = "visits"
                        )
                    ),
                    legs = listOf(
                        StoryLegDraftDto(clientKey = "l-bike", travelMode = "BICYCLE", direction = "OUTBOUND", originGeoEntityId = polandId.toString(), originLabel = "Poland", originInferred = true, originSource = "INFERRED_BASE", originReason = "Most trips start in Poland"),
                        StoryLegDraftDto(clientKey = "l-coach", travelMode = "BUS", direction = "RETURN", destinationGeoEntityId = polandId.toString(), destinationLabel = "Poland", destinationSource = "EXPLICIT", afterMemberGroup = "visits")
                    ),
                    orderEdges = listOf(StoryOrderEdgeDto("v-assisi-2", "l-coach"))
                )
            )
        )

        val first = commits.commit(userId, request)
        assertFalse(first.replayed)
        assertEquals(2, first.journeysAdded)
        assertEquals(3, first.totalVisitsAdded)
        assertEquals(1, first.repeatVisitsAdded)
        assertNotNull(first.reveal)

        // Exact retry with same operationId returns cached response without duplicating rows.
        val replay = commits.commit(userId, request)
        assertTrue(replay.replayed)
        assertEquals(first.createdVisitIds, replay.createdVisitIds)
        assertEquals(first.createdJourneyIds, replay.createdJourneyIds)
        val visitCount = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, userId)
        assertEquals(3, visitCount)

        // Different payload under same operationId throws ConflictException.
        assertFailsWith<ConflictException> {
            commits.commit(userId, request.copy(journeys = request.journeys.take(1)))
        }

        // Adding another repeat visit to Assisi gives ZERO extra TP.
        val repeatCommit = commits.commit(
            userId,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                standaloneVisits = listOf(
                    StoryVisitDraftDto(
                        clientKey = "v-assisi-3",
                        rawMention = "Assisi again",
                        geoEntityId = assisiId.toString(),
                        displayName = "Assisi"
                    )
                )
            )
        )
        assertEquals(1, repeatCommit.repeatVisitsAdded)
        assertEquals(0, repeatCommit.reveal?.tpDelta)

        // Verify archive export includes journeys and visit semantics/journeyId.
        val exported = archive.exportArchive(userId)
        assertEquals(2, exported.journeys.size)
        assertTrue(exported.visits.any { it.journeyId != null && it.dateSemantics != null })
    }

    @Test
    fun `unordered road trip never fabricates straight-line distance`() {
        val trip = roadTrips.createHistorical(
            userId = userId,
            title = "Italy memory",
            startsOn = java.time.LocalDate.of(1994, 7, 1),
            endsOn = java.time.LocalDate.of(1994, 9, 30),
            cityStops = listOf(HistoricalCityStopInput(sienaId), HistoricalCityStopInput(romeId)),
            notes = null,
            travelMode = TravelMode.UNKNOWN
        )
        jdbc.update("UPDATE road_trip_entry SET order_mode = 'UNORDERED' WHERE id = ?", trip.id)
        val reloaded = roadTrips.get(userId, trip.id)
        assertEquals("UNKNOWN", reloaded.travelMode)
        assertEquals("UNORDERED", reloaded.orderMode)
        assertNull(reloaded.distanceKm)
        assertEquals(RoadTripDistanceMethodology.UNAVAILABLE, reloaded.distanceMethodology)
    }

    @Test
    fun `story flight uses reviewed canonical airports and rejects unknown precision or status atomically`() {
        val reviewed = StoryFlightDraftDto(
            clientKey = "flight-reviewed",
            originAirportId = wawId.toString(),
            destinationAirportId = fcoId.toString(),
            // These are merely display hints; deliberately stale values cannot override the selected IDs.
            originIata = "FCO",
            destinationIata = "WAW",
            departureDate = "2015-07-14",
            timePrecision = "DATE_ONLY",
        )
        for (invalid in listOf(reviewed.copy(timePrecision = "UNKNOWN"), reviewed.copy(status = "UNKNOWN"))) {
            assertFailsWith<IllegalArgumentException> {
                commits.commit(userId, StoryCommitRequestDto(
                    operationId = UUID.randomUUID().toString(),
                    standaloneFlights = listOf(invalid),
                ))
            }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_commit_operation WHERE user_id = ?", Int::class.java, userId))
        }
        val saved = commits.commit(userId, StoryCommitRequestDto(
            operationId = UUID.randomUUID().toString(),
            standaloneFlights = listOf(reviewed),
        ))
        val id = UUID.fromString(saved.createdFlightIds.single())
        assertEquals(wawId to fcoId, flightRepo.scheduledAirportIds(userId, id))
    }

    @Test
    fun `story month and year flights use canonical spans without invented days and replay safely`() {
        val request = StoryCommitRequestDto(
            operationId = UUID.randomUUID().toString(),
            standaloneFlights = listOf(
                StoryFlightDraftDto(clientKey = "month-flight", originAirportId = wawId.toString(),
                    destinationAirportId = fcoId.toString(), departureDate = "2015-07-14", timePrecision = "MONTH"),
                StoryFlightDraftDto(clientKey = "year-flight", originAirportId = fcoId.toString(),
                    destinationAirportId = wawId.toString(), departureDate = "2016-01-01", timePrecision = "YEAR"),
            ),
        )
        val saved = commits.commit(userId, request)
        assertEquals(2, saved.createdFlightIds.size)
        assertEquals(saved.createdFlightIds, commits.commit(userId, request).createdFlightIds)
        val rows = flightRepo.findDateOnlyForUser(userId).associateBy { it.timePrecision }
        val month = assertNotNull(rows[FlightTimePrecision.MONTH])
        val year = assertNotNull(rows[FlightTimePrecision.YEAR])
        assertEquals(java.time.LocalDate.of(2015, 7, 1), month.departureSpanStart)
        assertEquals(java.time.LocalDate.of(2015, 7, 31), month.departureSpanEnd)
        assertEquals(java.time.LocalDate.of(2016, 1, 1), year.departureSpanStart)
        assertEquals(java.time.LocalDate.of(2016, 12, 31), year.departureSpanEnd)
        assertEquals(wawId to fcoId, flightRepo.scheduledAirportIds(userId, month.id))
        assertEquals(fcoId to wawId, flightRepo.scheduledAirportIds(userId, year.id))
        for (flight in listOf(month, year)) {
            assertNull(flight.departureDate)
            assertNull(flight.arrivalDate)
        }
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
        val occupied = jdbc.queryForObject(
            "SELECT count(*) FROM activity WHERE id IN (?, ?) AND (occupied_start_at IS NOT NULL OR occupied_end_at IS NOT NULL)",
            Int::class.java, month.id, year.id
        )
        assertEquals(0, occupied)
    }

    @Test
    fun `journey soft-delete respects pre-existing linked activities and rejects contradictory order cycles`() {
        // Pre-existing standalone visit
        val preExisting = visits.create(
            userId,
            CreateVisitCommand(romeId, VisitDatePrecision.YEAR, java.time.LocalDate.of(1990, 1, 1), java.time.LocalDate.of(1990, 12, 31))
        )
        val res = commits.commit(
            userId,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j",
                        title = "Cycle test",
                        visits = listOf(
                            StoryVisitDraftDto(clientKey = "a", rawMention = "Siena", geoEntityId = sienaId.toString()),
                            StoryVisitDraftDto(clientKey = "b", rawMention = "Assisi", geoEntityId = assisiId.toString())
                        )
                    )
                )
            )
        )
        val journeyId = UUID.fromString(res.createdJourneyIds.single())
        // Link pre-existing visit with created_by_journey = FALSE
        jdbc.update(
            "INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, created_by_journey) VALUES (?, ?, ?, ?, 'VISIT', FALSE)",
            UUID.randomUUID(), journeyId, userId, preExisting.activityId
        )
        val loaded = journeys.get(userId, journeyId)
        val m1 = loaded.members[0].memberId
        val m2 = loaded.members[1].memberId
        assertFailsWith<IllegalArgumentException> {
            journeys.update(
                userId, journeyId,
                UpdateJourneyRequestDto(
                    rowVersion = loaded.rowVersion,
                    orderMode = "PARTIAL",
                    orderEdges = listOf(StoryOrderEdgeDto(m1, m2), StoryOrderEdgeDto(m2, m1))
                )
            )
        }
        // Soft-delete with deleteCreatedActivities = true must delete created visits but NEVER the pre-existing one.
        journeys.softDelete(userId, journeyId, deleteCreatedActivities = true)
        val livePre = jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, preExisting.activityId)
        assertEquals("COMPLETED", livePre)
        val liveCreated = jdbc.queryForObject(
            """SELECT count(*) FROM activity a JOIN travel_journey_member m ON m.activity_id = a.id
                WHERE m.journey_id = ? AND m.created_by_journey = TRUE AND a.deleted_at IS NULL""".trimIndent(),
            Int::class.java, journeyId
        )
        assertEquals(0, liveCreated)

        // Restore brings journey and its created visits back.
        val restored = journeys.restore(userId, journeyId, restoreCreatedActivities = true)
        assertEquals(3, restored.members.size)
    }

    @Test
    fun `country-only visit from Travel Story still requires manual country marking opt-in`() {
        assertFailsWith<ConflictException> {
            visits.create(
                userId,
                CreateVisitCommand(
                    geoEntityId = italyId,
                    precision = VisitDatePrecision.YEAR,
                    startsOn = java.time.LocalDate.of(1994, 1, 1),
                    endsOn = java.time.LocalDate.of(1994, 12, 31),
                    source = VisitSource.TRAVEL_STORY,
                    dateSemantics = VisitDateSemantics.WINDOW
                )
            )
        }
    }

    @Test
    fun `journey update persists legs, ORDERED ranks, explicit clears, stale geo ID clearing, and rowVersion conflict`() {
        val committed = commits.commit(
            userId,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j-edit",
                        title = "Initial title",
                        orderMode = "UNORDERED",
                        originGeoEntityId = polandId.toString(),
                        originLabel = "Poland",
                        originSource = "EXPLICIT",
                        returnGeoEntityId = polandId.toString(),
                        returnLabel = "Poland",
                        returnSource = "EXPLICIT",
                        notes = "Original note",
                        visits = listOf(
                            StoryVisitDraftDto(clientKey = "a", rawMention = "Siena", geoEntityId = sienaId.toString()),
                            StoryVisitDraftDto(clientKey = "b", rawMention = "Assisi", geoEntityId = assisiId.toString())
                        ),
                        legs = listOf(StoryLegDraftDto(clientKey = "l1", travelMode = "TRAIN", direction = "OUTBOUND"))
                    )
                )
            )
        )
        val journeyId = UUID.fromString(committed.createdJourneyIds.single())
        val initial = journeys.get(userId, journeyId)
        val m1 = initial.members[0].memberId
        val m2 = initial.members[1].memberId

        // Reorder to ORDERED [m2, m1], change leg mode to BICYCLE, clear notes & return, change origin label to unmatched text (clears stale ID).
        val updated = journeys.update(
            userId,
            journeyId,
            UpdateJourneyRequestDto(
                rowVersion = initial.rowVersion,
                title = "Edited Journey",
                orderMode = "ORDERED",
                originLabel = "Nowhere Mystery Town",
                clearReturn = true,
                clearNotes = true,
                legs = listOf(StoryLegDraftDto(clientKey = "l1", travelMode = "BICYCLE", direction = "OUTBOUND")),
                orderedMemberIds = listOf(m2, m1)
            )
        )
        assertEquals("Edited Journey", updated.title)
        assertEquals("ORDERED", updated.orderMode)
        assertNull(updated.returnLabel)
        assertNull(updated.returnGeoEntityId)
        assertNull(updated.notes)
        assertNull(updated.originGeoEntityId, "Changing originLabel must never keep a stale originGeoEntityId")
        assertEquals("BICYCLE", updated.legs.single().travelMode)
        assertEquals(1, updated.members.first { it.memberId == m2 }.orderRank)
        assertEquals(2, updated.members.first { it.memberId == m1 }.orderRank)

        // Switching back to UNORDERED clears order_rank values.
        val unordered = journeys.update(
            userId,
            journeyId,
            UpdateJourneyRequestDto(rowVersion = updated.rowVersion, orderMode = "UNORDERED", clearOrigin = true)
        )
        assertEquals("UNORDERED", unordered.orderMode)
        assertNull(unordered.originLabel)
        assertTrue(unordered.members.all { it.orderRank == null })

        // Stale rowVersion is rejected with 409 ConflictException.
        assertFailsWith<ConflictException> {
            journeys.update(userId, journeyId, UpdateJourneyRequestDto(rowVersion = initial.rowVersion, title = "Stale"))
        }

        // Removing a journey-created visit member removes it cleanly from the journey.
        val afterRemove = journeys.update(
            userId,
            journeyId,
            UpdateJourneyRequestDto(rowVersion = unordered.rowVersion, removeMemberIds = listOf(m1))
        )
        assertEquals(1, afterRemove.members.size)
        assertEquals(m2, afterRemove.members.single().memberId)
    }

    private fun insertEntity(id: UUID, type: String, name: String) {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, ?, ?, 'ACTIVE')", id, type, name)
    }

    private fun link(parent: UUID, child: UUID) {
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')",
            UUID.randomUUID(), parent, child
        )
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_travel_story_domain_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
