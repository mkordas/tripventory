package io.tripventory.story

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.flight.StoryFlightEdit
import io.tripventory.shared.flight.applyEdit
import io.tripventory.story.application.StoryReconstructionService
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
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
import io.tripventory.shared.api.StoryPortableFlightFactsDto
import io.tripventory.shared.api.StoryPortableFlightMomentDto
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
@Import(TravelStoryDomainIntegrationTest.FlightExtractionFixture::class)
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class TravelStoryDomainIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    class FlightExtractionFixture {
        @Bean
        @Primary
        fun emptyStoryExtractor(): StoryExtractor = object : StoryExtractor {
            override fun extractStory(text: String, booking: Boolean, todayIso: String) = ExtractedStory()
        }
    }

    @Autowired private lateinit var reconstruction: StoryReconstructionService
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var candidates: io.tripventory.story.application.JdbcPlaceCandidateResolver
    @Autowired private lateinit var nearby: io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
    @Autowired private lateinit var exchange: io.tripventory.exchange.ExchangeExport
    @Autowired private lateinit var airportCatalog: io.tripventory.geography.application.AirportCatalogService
    @Autowired private lateinit var historicalAirports: io.tripventory.geography.application.HistoricalAirportResolver
    @Autowired private lateinit var airportLineage: io.tripventory.geography.application.AirportCodeLineage
    @Autowired private lateinit var objectMapper: tools.jackson.databind.ObjectMapper
    @Autowired private lateinit var commits: StoryCommitService
    @Autowired private lateinit var timelineUndo: io.tripventory.story.application.TimelineUndoStore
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
    fun `transport endpoints retain identity across preview commit and export without creating visits or flights`() {
        val hub = UUID.randomUUID()
        insertEntity(hub, "TRANSPORT_HUB", "Sample pier")
        ownedEntityIds += hub
        link(italyId, hub)
        val controller = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange, candidates, nearby, jdbc, historicalAirports, airportLineage, objectMapper
        )
        val input = """{"format":"tripventory","schemaVersion":"1.1","journeys":[{
            "id":"j","title":"Transfer","legs":[{"id":"l","travelMode":"BUS","time":{"value":"2021-08-03"},
            "origin":{"type":"TRANSPORT_HUB","countryCode":"IT","name":"Pier","geoEntityId":"$hub"},
            "destination":{"type":"AIRPORT","countryCode":"IT","iata":"FCO"}}]}]}"""
        fun preview(raw: String) = controller.previewFile(io.tripventory.shared.api.ExchangeFile(
            "trip.tvx.json", java.util.Base64.getEncoder().encodeToString(raw.toByteArray())))
        assertFailsWith<IllegalArgumentException> { preview(input.replace("TRANSPORT_HUB", "CITY")) }
        assertFailsWith<IllegalArgumentException> { preview(input.replace("FCO", "WAW")) }
        assertFailsWith<IllegalArgumentException> { preview(input.replace("2021-08-03", "--08")) }
        val result = preview(input)
        val first = result.journeys.single().legs.single()
        assertEquals(hub.toString(), first.originGeoEntityId)
        assertEquals(fcoId.toString(), first.destinationGeoEntityId)
        assertEquals("FCO", first.destinationLabel)
        assertEquals("BUS", first.travelMode)
        commits.commit(userId, StoryCommitRequestDto(operationId = result.operationId, journeys = result.journeys))
        val restored = controller.previewFile(exchange.export(userId, "tvx")).journeys.single()
        assertTrue(restored.visits.isEmpty() && restored.flights.isEmpty())
        assertEquals(hub.toString(), restored.legs.single().originGeoEntityId)
        assertEquals(fcoId.toString(), restored.legs.single().destinationGeoEntityId)
        assertEquals("BUS", restored.legs.single().travelMode)
        assertEquals(first.time, restored.legs.single().time)

        val helicopter = input.replace("BUS", "HELICOPTER").replace("Transfer", "Helicopter transfer")
        val parsed = preview(helicopter)
        val leg = parsed.journeys.single().legs.single()
        assertEquals(TravelMode.HELICOPTER.name, leg.travelMode)
        val created = commits.commit(userId, StoryCommitRequestDto(operationId = parsed.operationId, journeys = parsed.journeys))
        val id = UUID.fromString(created.createdJourneyIds.single())
        val before = journeys.get(userId, id)
        assertEquals(TravelMode.HELICOPTER.name, before.legs.single().travelMode)
        journeys.update(userId, id, UpdateJourneyRequestDto(before.rowVersion, legs = before.legs))
        val reread = controller.previewFile(exchange.export(userId, "tvx")).journeys.single { it.title == "Helicopter transfer" }
        assertTrue(reread.visits.isEmpty() && reread.flights.isEmpty())
        assertEquals(TravelMode.HELICOPTER.name, reread.legs.single().travelMode)
        assertEquals(leg.time, reread.legs.single().time)
        assertEquals(hub.toString(), reread.legs.single().originGeoEntityId)
        assertEquals(fcoId.toString(), reread.legs.single().destinationGeoEntityId)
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
        val exportedTrips = io.tripventory.exchange.readExchange(file.name,java.util.Base64.getDecoder().decode(file.base64)) { ids ->
            ids.map { (source, id) ->
                jdbc.query("""SELECT DISTINCT coalesce(g.canonical_entity_id,g.id)
                    FROM geo_entity_external_id e JOIN geo_entity g ON g.id=e.geo_entity_id
                    WHERE e.source_code=? AND e.external_id=?""", { rs,_ -> rs.getString(1) }, source.uppercase(),id).single()
            }.distinct().single()
        }
        val trip = exportedTrips.single { !it.clientKey.startsWith("standalone-") }
        assertEquals("--07",trip.legs.single().time?.rawExpression)
        assertEquals("BUS",trip.legs.single().travelMode)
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
    fun `legacy vendor arrival is explicitly reviewed and raw flights remain independent`() {
        val controller = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange,candidates,nearby,jdbc,historicalAirports,airportLineage,objectMapper)
        val raw = "Date,From,To,Flight_Number\n2020-02-10,WAW,FCO,LO101\n2020-02-12,WAW,FCO,LO102"
        val file = io.tripventory.shared.api.ExchangeFile("flights.csv",java.util.Base64.getEncoder().encodeToString(raw.toByteArray()))
        val preview = controller.previewFile(file)
        assertEquals(2,preview.journeys.size)
        assertTrue(preview.journeys.all { it.clientKey.startsWith("standalone-") })
        val drafts = preview.journeys.map { it.flights.single() }
        assertTrue(drafts.all { it.arrivalDate == null && it.destinationAirportId == null &&
            it.portableFlight?.arrivalDateNeedsReview == true })
        assertEquals(listOf("2020-02-10","2020-02-11","2020-02-12"),drafts[0].portableFlight!!.arrivalDateOptions.map { it.date })
        assertTrue(drafts[0].portableFlight!!.arrivalDateOptions.all { it.airportId == fcoId.toString() })
        // A forged selected destination is not proof of an arrival day.
        val unreviewed = drafts[0].copy(destinationAirportId=fcoId.toString())
        assertFailsWith<IllegalArgumentException> {
            commits.commit(userId,StoryCommitRequestDto(preview.operationId,standaloneFlights=listOf(unreviewed),passengerNameMatches=true))
        }
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id=?",Int::class.java,userId))
        val priorDay = drafts[0].copy(arrivalDate="2020-02-09",destinationAirportId=fcoId.toString())
        assertFailsWith<IllegalArgumentException> {
            commits.commit(userId,StoryCommitRequestDto(preview.operationId,standaloneFlights=listOf(priorDay),passengerNameMatches=true))
        }
        val selected = drafts.mapIndexed { i,f ->
            val option = f.portableFlight!!.arrivalDateOptions[if (i == 0) 2 else 0]
            f.copy(arrivalDate=option.date,destinationAirportId=option.airportId,
                destinationIata=option.sourceDestinationCode,destinationOptions=option.airportOptions,
                portableFlight=f.portableFlight!!.copy(arrivalDateOptions=emptyList()))
        }
        val request = StoryCommitRequestDto(preview.operationId,standaloneFlights=selected,passengerNameMatches=true)
        val result = commits.commit(userId,request)
        assertEquals(2,result.createdFlightIds.size)
        assertTrue(journeys.list(userId).isEmpty())
        assertTrue(commits.commit(userId,request).replayed)
        val rows = jdbc.query("""SELECT f.scheduled_departure_date,f.scheduled_arrival_date,
            f.actual_departure_at,f.actual_arrival_at,a.occupied_start_at,a.occupied_end_at
            FROM flight_activity f JOIN activity a ON a.id=f.activity_id AND a.user_id=f.user_id
            WHERE f.user_id=? ORDER BY f.scheduled_departure_date""",
            { rs,_ -> (1..6).map { rs.getString(it) } },userId)
        assertEquals(listOf(
            listOf("2020-02-10","2020-02-12",null,null,null,null),
            listOf("2020-02-12","2020-02-12",null,null,null,null)),rows)
    }

    @Test
    fun `arrival day review uses the correct historical holder on each day`() {
        findOrInsertAirport("EPKK","KRK","Krakow Airport",polandId,"Europe/Warsaw")
        val cutover = object : io.tripventory.geography.application.AirportCodeLineage {
            override fun holdings(iata: String) = if (iata == "OLD") listOf(
                io.tripventory.geography.application.IataHolding(wawId,"OLD","EPWA","Old A",null,
                    java.time.LocalDate.of(2020,2,10),"test"),
                io.tripventory.geography.application.IataHolding(fcoId,"OLD","LIRF","Old B",
                    java.time.LocalDate.of(2020,2,11),null,"test")
            ) else emptyList()
            override fun closure(airportId: UUID) = null
            override fun iataOn(airportId: UUID, date: java.time.LocalDate) = null
        }
        val controller = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange,candidates,nearby,jdbc,io.tripventory.geography.application.HistoricalAirportResolver(airportCatalog,cutover),
            cutover,objectMapper)
        val data = "date,from,to\n2020-02-10,KRK,OLD".toByteArray()
        val f = controller.previewFile(io.tripventory.shared.api.ExchangeFile("flights.csv",
            java.util.Base64.getEncoder().encodeToString(data))).journeys.single().flights.single()
        assertNull(f.arrivalDate)
        assertNull(f.destinationAirportId)
        assertEquals(listOf("2020-02-10" to wawId.toString(),"2020-02-11" to fcoId.toString(),"2020-02-12" to fcoId.toString()),
            f.portableFlight!!.arrivalDateOptions.map { it.date to it.airportId })
    }

    @Test
    fun `portable border sides and historical name survive cross account roundtrip`() {
        val place = UUID.randomUUID()
        val name = "Exchange border ${place.toString().take(8)}"
        insertEntity(place,"CITY",name)
        ownedEntityIds += place
        link(italyId,place)
        link(polandId,place)
        val sides = listOf(italyId to "IT",polandId to "PL")
        commits.commit(userId,StoryCommitRequestDto(UUID.randomUUID().toString(),standaloneVisits=
            sides.map { (id,code) -> StoryVisitDraftDto(code,name,geoEntityId=place.toString(),entityType="CITY",
                countrySideIds=listOf(id.toString())) }))
        val target = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)",target)
        try {
            val controller = io.tripventory.exchange.ExchangeController(
                object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = target },
                exchange,candidates,nearby,jdbc,historicalAirports,airportLineage,objectMapper)
            val file = exchange.export(userId,"tvx")
            val wire = java.util.Base64.getDecoder().decode(file.base64).decodeToString()
            val renamed = file.copy(base64=java.util.Base64.getEncoder().encodeToString(
                wire.replace(name,"Historical spellings no longer in catalogue").toByteArray()))
            val preview = controller.previewFile(renamed)
            val rows = preview.journeys.flatMap { it.visits }
            assertEquals(sides.size, rows.size)
            assertEquals(sides.associate { (id,code) -> code to listOf(id.toString()) },
                rows.associate { assertNotNull(it.countryCode) to it.countrySideIds })
            assertTrue(rows.all { it.geoEntityId == place.toString() && !it.needsResolution &&
                it.rawMention == "Historical spellings no longer in catalogue" })
            commits.commit(target,StoryCommitRequestDto(preview.operationId,standaloneVisits=rows))
            val restored = controller.previewFile(exchange.export(target,"tvx")).journeys.flatMap { it.visits }
            assertEquals(rows.map { it.countryCode to it.countrySideIds }.toSet(),
                restored.map { it.countryCode to it.countrySideIds }.toSet())
        } finally { archive.eraseAccount(target) }
    }

    @Test
    fun `export projects partial order through omitted planned flight without inventing order`() {
        val trip = StoryJourneyDraftDto("j","Ordered evidence",orderMode="PARTIAL",visits=listOf(
            StoryVisitDraftDto("a","Siena",geoEntityId=sienaId.toString(),entityType="CITY"),
            StoryVisitDraftDto("c","Assisi",geoEntityId=assisiId.toString(),entityType="CITY"),
            StoryVisitDraftDto("independent","Rome",geoEntityId=romeId.toString(),entityType="CITY")),
            flights=listOf(StoryFlightDraftDto(clientKey="b",originAirportId=wawId.toString(),
                destinationAirportId=fcoId.toString(),departureDate="2020-02-10",arrivalDate="2020-02-10",
                departureTime="10:00",arrivalTime="13:00",flightNumber="LO123",
                timePrecision="EXACT_INSTANT",status="PLANNED")),
            orderEdges=listOf(StoryOrderEdgeDto("a","b"),StoryOrderEdgeDto("b","c")))
        val saved = commits.commit(userId,StoryCommitRequestDto(UUID.randomUUID().toString(),journeys=listOf(trip)))
        val planned = assertNotNull(flightRepo.findByIdForUser(userId, UUID.fromString(saved.createdFlightIds.single())))
        assertEquals(FlightStatus.PLANNED, planned.status)
        val controller = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange,candidates,nearby,jdbc,historicalAirports,airportLineage,objectMapper)
        val restored = controller.previewFile(exchange.export(userId,"tvx")).journeys.single()
        assertTrue(restored.flights.isEmpty())
        val keys = restored.visits.associate { it.geoEntityId to it.clientKey }
        assertEquals(3,keys.size)
        assertEquals(listOf(StoryOrderEdgeDto(keys.getValue(sienaId.toString()),keys.getValue(assisiId.toString()))),
            restored.orderEdges)
        assertEquals("PARTIAL",restored.orderMode)
    }

    @Test
    fun `portable explicit non ISO side retains canonical physical identity`() {
        val side = UUID.randomUUID()
        val key = "EXCHANGE_SIDE_" + side.toString().take(8).uppercase()
        insertEntity(side,"TERRITORIAL_UNIT","Exchange territory $key")
        ownedEntityIds += side
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id,unit_kind,map_key) VALUES (?,'SPECIAL_AREA',?)",side,key)
        val place = UUID.randomUUID()
        val name = "Exchange city $key"
        insertEntity(place,"CITY",name)
        ownedEntityIds += place
        link(side,place)
        link(italyId,place) // Unrelated ISO parent must not override explicit MAP side.
        val request = StoryCommitRequestDto(UUID.randomUUID().toString(),standaloneVisits=listOf(
            StoryVisitDraftDto("visit",name,geoEntityId=place.toString(),entityType="CITY",countrySideIds=listOf(side.toString()))
        ))
        commits.commit(userId,request)
        val exported = exchange.export(userId,"tvx")
        val wire = java.util.Base64.getDecoder().decode(exported.base64).decodeToString()
        assertTrue("MAP:$key" in wire)
        assertFalse(side.toString() in wire)
        val controller = io.tripventory.exchange.ExchangeController(
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId },
            exchange,candidates,nearby,jdbc,historicalAirports,airportLineage,objectMapper)
        val reviewed = controller.previewFile(exported).journeys.single().visits.single()
        assertEquals(place.toString(),reviewed.geoEntityId)
        assertEquals(listOf(side.toString()),reviewed.countrySideIds)
        assertEquals(listOf("MAP:$key"),reviewed.countrySideCodes)
        assertNull(reviewed.countryCode)
        assertFalse(reviewed.needsResolution)
        val forged = reviewed.copy(countrySideIds=listOf(italyId.toString()))
        assertFailsWith<IllegalArgumentException> {
            commits.commit(userId,StoryCommitRequestDto(UUID.randomUUID().toString(),standaloneVisits=listOf(forged)))
        }
        assertEquals(1,visits.list(userId).size)
    }

    @Test
    fun `portable flight facts round trip without inventing actual moments or airport identities`() {
        val krkId = findOrInsertAirport("EPKK","KRK","Krakow Airport",polandId,"Europe/Warsaw")
        fun moment(local: String, zone: String = "Europe/Warsaw"): StoryPortableFlightMomentDto {
            val value = java.time.LocalDateTime.parse(local)
            val zoneId = java.time.ZoneId.of(zone)
            val offset = zoneId.rules.getValidOffsets(value).single()
            return StoryPortableFlightMomentDto(value.toString(),zone,offset.id,value.toInstant(offset).toString())
        }
        fun timed(key: String, day: String, actualDep: StoryPortableFlightMomentDto? = null,
                  actualArr: StoryPortableFlightMomentDto? = null, status: String = "COMPLETED") =
            StoryFlightDraftDto(key,originAirportId=wawId.toString(),destinationAirportId=fcoId.toString(),
                originIata="EPWA",destinationIata="LIRF",flightNumber="LO"+key,
                departureDate=day,arrivalDate=day,departureTime="10:00",arrivalTime="13:00",status=status,
                portableFlight=StoryPortableFlightFactsDto(moment("${day}T10:00"),
                    moment("${day}T13:00","Europe/Rome"),actualDep,actualArr))
        val scheduledOnly = timed("1","2020-02-10")
        val depOnly = timed("2","2020-02-11",actualDep=moment("2020-02-11T11:00"))
        val arrivalOnly = timed("3","2020-02-12",actualArr=moment("2020-02-12T14:00","Europe/Rome"),status="DIVERTED")
        val diverted = StoryFlightDraftDto("4",originAirportId=wawId.toString(),destinationAirportId=fcoId.toString(),
            originIata="EPWA",destinationIata="LIRF",flightNumber="LO4",departureDate="2020-02-13",arrivalDate="2020-02-13",
            status="DIVERTED",timePrecision="DATE_ONLY",portableFlight=StoryPortableFlightFactsDto(
                actualDestinationCode="EPKK",actualDestinationAirportId=krkId.toString()))
        val coarse = StoryFlightDraftDto("5",originAirportId=wawId.toString(),destinationAirportId=fcoId.toString(),
            originIata="EPWA",destinationIata="LIRF",flightNumber="LO5",departureDate="2020-03-01",
            timePrecision="MONTH",portableFlight=StoryPortableFlightFactsDto(
                departureSpanStart="2020-03-01",departureSpanEnd="2020-03-31"))
        val historic = listOf(scheduledOnly,depOnly,arrivalOnly,diverted,coarse)
        val request = StoryCommitRequestDto(UUID.randomUUID().toString(),standaloneFlights=historic,passengerNameMatches=true)
        val original = commits.commit(userId,request)
        assertEquals(5,original.createdFlightIds.size)
        assertEquals(original.createdFlightIds,commits.commit(userId,request).createdFlightIds)
        assertTrue(commits.commit(userId,request).replayed)
        val columns = jdbc.query("""SELECT f.flight_number,f.flight_status,f.actual_departure_at,f.actual_arrival_at,
            f.actual_destination_airport_id,a.occupied_start_at,a.occupied_end_at,f.actual_departure_source,f.actual_arrival_source,
            f.actual_destination_source FROM flight_activity f JOIN activity a ON a.id=f.activity_id AND a.user_id=f.user_id
            WHERE f.user_id=? ORDER BY f.flight_number""", { rs,_ ->
                (1..10).map { rs.getString(it) }
            },userId)
        assertEquals(5,columns.size)
        assertEquals(listOf(null,null,null),columns[0].subList(2,5))
        assertNotNull(columns[1][2]); assertNull(columns[1][3])
        assertEquals("USER_AFFIRMED_FILE_TIMES",columns[1][7])
        assertNull(columns[2][2]); assertNotNull(columns[2][3]); assertNull(columns[2][4])
        assertEquals("DIVERTED",columns[2][1])
        assertEquals(krkId.toString(),columns[3][4]); assertNull(columns[3][5]); assertNull(columns[3][6])
        assertEquals("USER_AFFIRMED_FILE",columns[3][9])
        assertNull(columns[4][5]); assertNull(columns[4][6])

        val target = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)",target)
        try {
            val controller = io.tripventory.exchange.ExchangeController(
                object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = target },
                exchange,candidates,nearby,jdbc,historicalAirports,airportLineage,objectMapper)
            val exported = exchange.export(userId,"tvx")
            val reviewed = controller.previewFile(exported)
            val flights = reviewed.journeys.flatMap { it.flights }.sortedBy { it.flightNumber }
            assertEquals(5,flights.size)
            assertTrue(flights.all { it.originAirportId == wawId.toString() && it.destinationAirportId == fcoId.toString() })
            assertNull(flights[0].portableFlight!!.actualDeparture); assertNull(flights[0].portableFlight!!.actualArrival)
            assertEquals(depOnly.portableFlight!!.actualDeparture!!.instant,flights[1].portableFlight!!.actualDeparture!!.instant)
            assertNull(flights[1].portableFlight!!.actualArrival)
            assertNull(flights[2].portableFlight!!.actualDestinationAirportId)
            assertEquals("DIVERTED",flights[2].status)
            assertEquals(krkId.toString(),flights[3].portableFlight!!.actualDestinationAirportId)
            assertEquals("MONTH",flights[4].timePrecision)
            assertEquals("2020-03-31",flights[4].portableFlight!!.departureSpanEnd)
            val request2 = StoryCommitRequestDto(reviewed.operationId,standaloneFlights=flights,passengerNameMatches=true)
            val copied = commits.commit(target,request2)
            assertEquals(5,copied.createdFlightIds.size)
            assertTrue(copied.createdFlightIds.none { it in original.createdFlightIds })
            assertEquals(copied.createdFlightIds,commits.commit(target,request2).createdFlightIds)
            assertEquals(5,jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id=?",Int::class.java,target))
            val reread = controller.previewFile(exchange.export(target,"tvx")).journeys.flatMap { it.flights }.sortedBy { it.flightNumber }
            assertEquals(flights.map { it.portableFlight },reread.map { it.portableFlight })
            assertEquals(flights.map { it.status },reread.map { it.status })

            val bad = flights[1].copy(portableFlight=flights[1].portableFlight!!.copy(
                actualDeparture=flights[1].portableFlight!!.actualDeparture!!.copy(utcOffset="+03:00")))
            assertFailsWith<IllegalArgumentException> {
                commits.commit(target,StoryCommitRequestDto(UUID.randomUUID().toString(),
                    standaloneFlights=listOf(bad),passengerNameMatches=true))
            }
            assertEquals(5,jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id=?",Int::class.java,target))
        } finally { archive.eraseAccount(target) }
    }

    @Test
    fun `invalid portable leg date fails the whole story before any history can be retained`() {
        val bad = StoryJourneyDraftDto("j","Invalid leg",visits=listOf(
            StoryVisitDraftDto("v","Siena",geoEntityId=sienaId.toString())
        ),legs=listOf(StoryLegDraftDto("l","BUS",time=StoryTimeDto("EXACT_DAY","POINT","2024-02-29","2024-03-01"))))
        assertFailsWith<IllegalArgumentException> {
            commits.commit(userId,StoryCommitRequestDto(UUID.randomUUID().toString(),journeys=listOf(bad)))
        }
        assertTrue(journeys.list(userId).isEmpty())
        assertTrue(visits.list(userId).isEmpty())
        val valid = bad.copy(legs=listOf(bad.legs.single().copy(time=StoryTimeDto("EXACT_DAY","POINT","2024-02-29","2024-02-29"))))
        val created = commits.commit(userId,StoryCommitRequestDto(UUID.randomUUID().toString(),journeys=listOf(valid)))
        val id = UUID.fromString(created.createdJourneyIds.single())
        val before = journeys.get(userId,id)
        assertFailsWith<IllegalArgumentException> {
            journeys.update(userId,id,UpdateJourneyRequestDto(before.rowVersion,
                removeMemberIds=listOf(before.members.single().memberId),legs=bad.legs))
        }
        val after = journeys.get(userId,id)
        assertEquals(before.members,after.members)
        assertEquals(before.legs,after.legs)
        assertEquals(before.rowVersion,after.rowVersion)
    }

    @Test
    fun `Timeline undo is owner bound durable idempotent and keeps later edits`() {
        val day = java.time.LocalDate.parse("2026-04-18")
        val time = StoryTimeDto(precision = "EXACT_DAY", semantics = "DURATION", startsOn = day.toString(), endsOn = day.toString())
        val id = UUID.randomUUID()
        fun visit(key: String, entity: UUID) = StoryVisitDraftDto(clientKey = key, rawMention = key, geoEntityId = entity.toString(),
            displayName = key, needsResolution = false, time = time)
        val request = StoryCommitRequestDto(id.toString(), journeys = listOf(StoryJourneyDraftDto("timeline", "Timeline", time = time,
            visits = listOf(visit("Siena", sienaId), visit("Assisi", assisiId)))))
        val saved = commits.commit(userId, request, timelineV1 = true)
        assertEquals(2, saved.createdVisitIds.size)
        assertEquals(saved.createdVisitIds, commits.commit(userId, request, timelineV1 = true).createdVisitIds)
        assertFailsWith<ConflictException> { commits.commit(userId, request.copy(operationId = UUID.randomUUID().toString()), timelineV1 = true) }
        val receipt = timelineUndo.recent(userId).single()
        assertEquals(id.toString(), receipt.operationId); assertNull(receipt.undo)
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        try {
            assertTrue(timelineUndo.recent(other).isEmpty())
            assertFailsWith<io.tripventory.common.NotFoundException> { timelineUndo.undo(other, id) }
        } finally { archive.eraseAccount(other) }
        val edited = visits.list(userId).single { it.geoEntityId == sienaId }
        visits.update(userId, edited.id, io.tripventory.visits.application.UpdateVisitCommand(edited.rowVersion, VisitDatePrecision.EXACT_DAY, day, day, notes = "Keep my edit"))
        val result = timelineUndo.undo(userId, id)
        assertEquals(1, result.removedVisits); assertEquals(1, result.retainedVisits); assertEquals(0, result.removedJourneys)
        assertEquals("Keep my edit", visits.list(userId).single().notes)
        assertEquals(result, timelineUndo.undo(userId, id))
        assertEquals(result, timelineUndo.recent(userId).single().undo)
        val undoneReplay = commits.commit(userId, request, timelineV1 = true)
        assertTrue(undoneReplay.createdVisitIds.isEmpty() && undoneReplay.timelineUndone)
        assertNull(undoneReplay.reveal); assertEquals(0, undoneReplay.repeatVisitsAdded)
        assertEquals(1, visits.list(userId).size)
    }

    @Test
    fun `Timeline overlap validation treats a missing date bound as open`() {
        val start = java.time.LocalDate.parse("2026-03-01")
        val end = java.time.LocalDate.parse("2026-05-01")
        visits.create(userId, CreateVisitCommand(sienaId, VisitDatePrecision.OPEN_ENDED, startsOn = start, source = VisitSource.TRAVEL_STORY))
        visits.create(userId, CreateVisitCommand(assisiId, VisitDatePrecision.OPEN_ENDED, endsOn = end, source = VisitSource.TRAVEL_STORY))
        fun request(entity: UUID, date: String): StoryCommitRequestDto {
            val time = StoryTimeDto(precision = "EXACT_DAY", semantics = "DURATION", startsOn = date, endsOn = date)
            return StoryCommitRequestDto(UUID.randomUUID().toString(), journeys = listOf(StoryJourneyDraftDto("j", "Timeline", time = time,
                visits = listOf(StoryVisitDraftDto("v", "Place", geoEntityId = entity.toString(), displayName = "Place", needsResolution = false, time = time)))))
        }
        assertFailsWith<ConflictException> { commits.commit(userId, request(sienaId, "2026-04-18"), timelineV1 = true) }
        assertFailsWith<ConflictException> { commits.commit(userId, request(assisiId, "2026-04-18"), timelineV1 = true) }
        assertEquals(1, commits.commit(userId, request(sienaId, "2026-02-01"), timelineV1 = true).createdVisitIds.size)
        assertEquals(1, commits.commit(userId, request(assisiId, "2026-06-01"), timelineV1 = true).createdVisitIds.size)
    }

    @Test
    fun `Timeline undo leaves a journey with newly attached personal activity entirely intact`() {
        val time = StoryTimeDto(precision = "EXACT_DAY", semantics = "DURATION", startsOn = "2026-04-18", endsOn = "2026-04-18")
        val id = UUID.randomUUID()
        val request = StoryCommitRequestDto(id.toString(), journeys = listOf(StoryJourneyDraftDto("timeline", "Timeline", time = time,
            visits = listOf(StoryVisitDraftDto("v", "Siena", geoEntityId = sienaId.toString(), displayName = "Siena", needsResolution = false, time = time)))))
        val saved = commits.commit(userId, request, timelineV1 = true)
        val journeyId = UUID.fromString(saved.createdJourneyIds.single())
        val original = journeys.get(userId, journeyId)
        val changed = journeys.update(userId, journeyId, UpdateJourneyRequestDto(original.rowVersion, title = "My own edited journey", addVisitGeoEntityIds = listOf(romeId.toString())))
        val count = visits.list(userId).size
        assertTrue(count >= 2)
        val result = timelineUndo.undo(userId, id)
        assertEquals(0, result.removedVisits); assertEquals(1, result.retainedVisits); assertEquals(0, result.removedJourneys)
        assertEquals(changed.title, journeys.get(userId, journeyId).title)
        assertEquals(count, visits.list(userId).size)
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
    fun spokenRoundTripWithMissingYearSurvivesReviewAndCommit() {
        val draft = reconstruction.parse(userId, StoryParseRequestDto(
            text = "I flew from waw to fco on May 1 and flew back on May 3."
        ))
        assertEquals(listOf("05-01", "05-03"), draft.standaloneFlights.map { it.knownMonthDay })
        val reviewed = draft.standaloneFlights.map { flight ->
            flight.applyEdit(StoryFlightEdit("", flight.originAirportId, flight.originIata,
                flight.destinationAirportId, flight.destinationIata, "2019-${flight.knownMonthDay}", "", ""), "2024-01-01")
        }
        val request = StoryCommitRequestDto(UUID.randomUUID().toString(), standaloneFlights = reviewed)
        val saved = commits.commit(userId, request)
        assertEquals(listOf(wawId to fcoId, fcoId to wawId), saved.createdFlightIds.map {
            flightRepo.scheduledAirportIds(userId, UUID.fromString(it))
        })
        assertEquals(saved.createdFlightIds, commits.commit(userId, request).createdFlightIds)
        assertEquals(2, flightRepo.findDateOnlyForUser(userId).size)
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
