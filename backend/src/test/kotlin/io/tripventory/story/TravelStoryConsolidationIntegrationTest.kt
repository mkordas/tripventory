package io.tripventory.story

import io.tripventory.backend.TripventoryApplication
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.imports.application.TravelRevealEvaluator
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.shared.api.SignaturePlaceSuggestionDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.story.application.JdbcPlaceCandidateResolver
import io.tripventory.story.application.JourneyService
import io.tripventory.story.application.StoryCommitService
import io.tripventory.story.application.StoryReconstructionService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.VisitSource
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import io.tripventory.common.ConflictException
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pass 3 consolidation integration tests verifying:
 * 1. Reveal parity across Story Commit and direct visits via shared [TravelRevealEvaluator].
 * 2. [JdbcPlaceCandidateResolver] `countryHint` priority before SQL `LIMIT` and ambiguity picker flag.
 * 3. [StoryCommitService] Signature Place temporal inheritance from parent visit + unlinked target rejection.
 * 4. [StoryReconstructionService] automatic segment splitting on `truncated = true`.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@Import(TravelStoryConsolidationIntegrationTest.TruncatingExtractorConfig::class)
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class TravelStoryConsolidationIntegrationTest {

    @TestConfiguration
    class TruncatingExtractorConfig {
        val calls = AtomicInteger(0)

        @Bean
        @Primary
        fun truncatingStoryExtractor(): StoryExtractor = object : StoryExtractor {
            override fun extractStory(text: String, booking: Boolean, todayIso: String): ExtractedStory {
                val n = calls.incrementAndGet()
                // First long call signals MAX_TOKENS truncation; split halves succeed cleanly.
                return if (n == 1 && text.length > 40) {
                    ExtractedStory(
                        journeys = listOf(
                            ExtractedJourney(
                                title = "Part 1",
                                visits = listOf(ExtractedStoryVisit("Siena", "Siena", "ITA"))
                            )
                        ),
                        truncated = true
                    )
                } else {
                    ExtractedStory(
                        journeys = listOf(
                            ExtractedJourney(
                                title = "Split $n",
                                visits = listOf(ExtractedStoryVisit("Siena", "Siena", "ITA"))
                            )
                        ),
                        truncated = false
                    )
                }
            }
        }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var resolver: JdbcPlaceCandidateResolver
    @Autowired private lateinit var commits: StoryCommitService
    @Autowired private lateinit var journeys: JourneyService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var footprintRepository: UserFootprintRepository
    @Autowired private lateinit var revealEvaluator: TravelRevealEvaluator
    @Autowired private lateinit var reconstruction: StoryReconstructionService
    @Autowired private lateinit var truncatingConfig: TruncatingExtractorConfig

    private lateinit var storyUser: UUID
    private lateinit var manualUser: UUID
    private lateinit var italyId: UUID
    private lateinit var franceId: UUID
    private lateinit var sienaId: UUID
    private lateinit var sienaCentreId: UUID
    private lateinit var parisAttractionId: UUID

    @BeforeEach
    fun setUp() {
        storyUser = UUID.randomUUID()
        manualUser = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", storyUser)
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", manualUser)

        italyId = ensureCountry("ITA", "IT", "Italy")
        franceId = ensureCountry("FRA", "FR", "France")
        sienaId = ensureCity(italyId, "Siena")
        sienaCentreId = ensureAttraction(italyId, sienaId, "Historic Centre of Siena", linkCity = true)
        parisAttractionId = ensureAttraction(franceId, null, "Foreign Unlinked Monument", linkCity = false)

        // Seed 6 duplicate-named cities "Riverbend" (5 in FRA, 1 in ITA) to verify countryHint applies BEFORE LIMIT.
        repeat(5) { ensureCity(franceId, "Riverbend") }
        ensureCity(italyId, "Riverbend")
    }

    private fun evalFootprint(userId: UUID) = footprintRepository.loadFacts(userId).let { facts ->
        val touched = TravelRevealEvaluator.touchedIds(facts)
        val nodes = if (touched.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touched)
        FootprintPolicy.evaluate(
            facts.flights, facts.stops, facts.visits, nodes, facts.transitThresholdMinutes, facts.achievements
        )
    }

    @Test
    fun `reveal evaluator yields identical TP, countries, and sets for Story vs manual visits`() {
        val storyRes = commits.commit(
            storyUser,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j1",
                        title = "Italy Parity",
                        visits = listOf(
                            StoryVisitDraftDto(
                                clientKey = "v1",
                                rawMention = "Siena",
                                geoEntityId = sienaCentreId.toString(),
                                time = StoryTimeDto(precision = "YEAR", semantics = "WINDOW", startsOn = "2010-01-01", endsOn = "2010-12-31")
                            )
                        )
                    )
                )
            )
        )
        val storyReveal = storyRes.reveal
        assertNotNull(storyReveal)

        val manualPre = evalFootprint(manualUser)
        visits.create(
            manualUser,
            CreateVisitCommand(
                geoEntityId = sienaCentreId,
                precision = VisitDatePrecision.YEAR,
                startsOn = LocalDate.of(2010, 1, 1),
                endsOn = LocalDate.of(2010, 12, 31),
                source = VisitSource.MANUAL_USER,
                dateSemantics = VisitDateSemantics.WINDOW
            )
        )
        val manualPost = evalFootprint(manualUser)
        val manualReveal = revealEvaluator.evaluate(
            userId = manualUser,
            operationId = UUID.randomUUID(),
            preFootprint = manualPre,
            postFootprint = manualPost,
            preAircraft = emptyList(),
            addedFlights = emptyList(),
            transitThresholdMinutes = 240
        )

        assertEquals(manualReveal.tpDelta, storyReveal.tpDelta)
        assertEquals(
            manualReveal.newlyUnlockedCountries.map { it.geoEntityId }.toSet(),
            storyReveal.newlyUnlockedCountries.map { it.geoEntityId }.toSet()
        )
        assertEquals(manualReveal.unlockedTrophies.size, storyReveal.unlockedTrophies.size)
        assertEquals(manualReveal.tpBefore, storyReveal.tpBefore)
    }

    @Test
    fun `resolver prioritizes countryHint in SQL before LIMIT and flags ambiguous duplicates`() {
        val withHint = resolver.resolve("Riverbend", countryHint = "ITA", limit = 2)
        assertTrue(withHint.candidates.isNotEmpty())
        assertEquals("IT", withHint.candidates.first().countryCode)

        val withoutHint = resolver.resolve("Riverbend", countryHint = null, limit = 4)
        assertTrue(withoutHint.needsUserPicker, "Ambiguous same-name cities without countryHint must request user picker")
    }

    @Test
    fun `accepted signature place inherits parent visit time window and rejects unlinked foreign target`() {
        val res = commits.commit(
            storyUser,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j1",
                        title = "Siena 1994",
                        time = StoryTimeDto(precision = "YEAR_RANGE", semantics = "WINDOW", startsOn = "1994-01-01", endsOn = "1995-12-31"),
                        visits = listOf(
                            StoryVisitDraftDto(
                                clientKey = "v1",
                                rawMention = "Siena",
                                geoEntityId = sienaId.toString(),
                                entityType = "CITY",
                                time = StoryTimeDto(precision = "MONTH", semantics = "WINDOW", startsOn = "1994-07-01", endsOn = "1994-07-31")
                            )
                        )
                    )
                ),
                acceptedSuggestions = listOf(
                    SignaturePlaceSuggestionDto(
                        suggestionKey = "j1:v1:717",
                        targetGeoEntityId = sienaCentreId.toString(),
                        targetName = "Historic Centre of Siena",
                        destinationGeoEntityId = sienaId.toString(),
                        destinationName = "Siena",
                        visitClientKey = "v1",
                        journeyClientKey = "j1",
                        associationClass = "DESTINATION_EQUIVALENT",
                        preselected = true,
                        selected = true,
                        rationale = "Test"
                    ),
                    SignaturePlaceSuggestionDto(
                        suggestionKey = "j1:v1:evil",
                        targetGeoEntityId = parisAttractionId.toString(),
                        targetName = "Foreign Unlinked Monument",
                        destinationGeoEntityId = sienaId.toString(),
                        destinationName = "Siena",
                        visitClientKey = "v1",
                        journeyClientKey = "j1",
                        associationClass = "LIKELY",
                        preselected = false,
                        selected = true,
                        rationale = "Should be rejected server-side"
                    )
                )
            )
        )
        val journey = journeys.get(storyUser, UUID.fromString(res.createdJourneyIds.single()))
        assertEquals(2, journey.members.size, "Unlinked foreign suggestion must be rejected server-side")
        val sugMember = journey.members.first { it.geoEntityId == sienaCentreId.toString() }
        assertEquals("MONTH", sugMember.time.precision, "Accepted suggestion must inherit parent visit time precision")
        assertEquals("1994-07-01", sugMember.time.startsOn)
        assertEquals("1994-07-31", sugMember.time.endsOn)
    }

    @Test
    fun `reconstruction splits truncated story segment and retries cleanly`() {
        truncatingConfig.calls.set(0)
        val paragraph = "In 1994 I visited Siena and explored the historic centre with friends. "
        val longText = paragraph.repeat(18) // > 1,000 chars triggers extractWithTruncationSplit
        val result = reconstruction.parse(storyUser, StoryParseRequestDto(text = longText, optedIn = true))
        assertTrue(truncatingConfig.calls.get() >= 2, "Truncated extraction must auto-split and retry sub-segments")
        assertFalse(result.truncated, "Successful split retry must clear truncated flag")
    }

    @Test
    fun `forged city equivalent rejects whole standalone story commit atomically`() {
        val countBefore = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, storyUser)
        val request = StoryCommitRequestDto(
            operationId = UUID.randomUUID().toString(),
            standaloneVisits = listOf(
                StoryVisitDraftDto(clientKey = "valid", rawMention = "Siena", geoEntityId = sienaId.toString(), entityType = "CITY"),
                StoryVisitDraftDto(clientKey = "forged", rawMention = "Siena", geoEntityId = parisAttractionId.toString(),
                    entityType = "ATTRACTION", mappedFromCityId = sienaId.toString(), mappedFromCityName = "Siena")
            )
        )
        assertFailsWith<ConflictException> { commits.commit(storyUser, request) }
        assertEquals(countBefore, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, storyUser))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM story_commit_operation WHERE user_id = ?", Int::class.java, storyUser))
    }

    @Test
    fun `journey list batch-loads sorted countryFlags, mappedFromCityId, and real flight and road-trip metadata`() {
        val austriaId = ensureCountry("AUT", "AT", "Austria")
        val mariazellId = ensureCity(austriaId, "Mariazell")
        val reviewedSiena = jdbc.query("SELECT geo_entity_id FROM place_detail WHERE unesco_ref = '717'",
            { rs, _ -> rs.getObject(1, UUID::class.java) }).singleOrNull() ?: sienaCentreId.also { id ->
            jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', '717')", id)
        }
        jdbc.update("""INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
            VALUES (?, ?, ?, 'WITHIN_CITY_BOUNDARY', 'TRIPVENTORY_SIGNATURE_PLACES') ON CONFLICT DO NOTHING""",
            UUID.randomUUID(), sienaId, reviewedSiena)


        val res = commits.commit(
            storyUser,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j-flags",
                        title = "Italy then Austria",
                        visits = listOf(
                            StoryVisitDraftDto(
                                clientKey = "v-it",
                                rawMention = "Siena",
                                geoEntityId = reviewedSiena.toString(),
                                entityType = "ATTRACTION",
                                mappedFromCityId = sienaId.toString(),
                                mappedFromCityName = "Siena"
                            ),
                            StoryVisitDraftDto(
                                clientKey = "v-at",
                                rawMention = "Mariazell",
                                geoEntityId = mariazellId.toString(),
                                entityType = "CITY"
                            )
                        )
                    )
                )
            )
        )
        val journeyId = UUID.fromString(res.createdJourneyIds.single())

        val roadTripActivityId = UUID.randomUUID()
        val roadTripId = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'CAR_TRIP', 'COMPLETED')", roadTripActivityId, storyUser)
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on, date_precision, date_semantics, journey_id)
               VALUES (?, ?, ?, 'Alpine Pass Drive', 'HISTORICAL_CITIES', 'COMPLETED', '2018-08-01', '2018-08-04', 'DATE_RANGE', 'DURATION', ?)""".trimIndent(),
            roadTripId, storyUser, roadTripActivityId, journeyId
        )
        jdbc.update(
            """INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, created_by_journey)
               VALUES (?, ?, ?, ?, 'ROAD_TRIP', FALSE)""".trimIndent(),
            UUID.randomUUID(), journeyId, storyUser, roadTripActivityId
        )

        val listed = journeys.list(storyUser)
        val loaded = listed.first { it.id == journeyId.toString() }
        assertEquals(listOf("Austria", "Italy"), loaded.countryNames)
        assertEquals(listOf("🇦🇹", "🇮🇹"), loaded.countryFlags)
        val sienaMember = loaded.members.first { it.geoEntityId == reviewedSiena.toString() }
        assertEquals(sienaId.toString(), sienaMember.mappedFromCityId)
        val tripMember = loaded.members.first { it.memberKind == "ROAD_TRIP" }
        assertEquals("Alpine Pass Drive", tripMember.displayName)
        assertEquals("2018-08-01", tripMember.time.startsOn)
        assertEquals("2018-08-04", tripMember.time.endsOn)
    }

    @Test
    fun `city origins propagate CITY entityType and parent country in recompute base inference`() {
        val recomputed = reconstruction.recompute(
            storyUser,
            io.tripventory.shared.api.StoryRecomputeRequestDto(
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j-1",
                        title = "Trip 1",
                        time = StoryTimeDto(precision = "YEAR", semantics = "WINDOW", startsOn = "2019-01-01", endsOn = "2019-12-31"),
                        originGeoEntityId = sienaId.toString(),
                        originLabel = "Siena",
                        originSource = "EXPLICIT"
                    ),
                    StoryJourneyDraftDto(
                        clientKey = "j-2",
                        title = "Trip 2",
                        time = StoryTimeDto(precision = "YEAR", semantics = "WINDOW", startsOn = "2020-01-01", endsOn = "2020-12-31"),
                        originGeoEntityId = sienaId.toString(),
                        originLabel = "Siena",
                        originSource = "EXPLICIT"
                    )
                )
            )
        )
        val suggestion = recomputed.inferredBaseSuggestion
        assertNotNull(suggestion)
        assertEquals("CITY", suggestion.entityType)
        assertEquals("IT", suggestion.countryCode)
    }

    private fun ensureCountry(alpha3: String, alpha2: String, name: String): UUID {
        jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, alpha3
        ).firstOrNull()?.let { return it }
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE')", id, name)
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', ?, ?)", id, alpha2, alpha3)
        return id
    }

    private fun ensureCity(countryId: UUID, name: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', ?, 'ACTIVE')", id, name)
        jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind) VALUES (?, 'CITY') ON CONFLICT (geo_entity_id) DO NOTHING", id)
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')",
            UUID.randomUUID(), countryId, id
        )
        return id
    }

    private fun ensureAttraction(countryId: UUID, cityId: UUID?, name: String, linkCity: Boolean): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', ?, 'ACTIVE')", id, name)
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')",
            UUID.randomUUID(), countryId, id
        )
        if (linkCity && cityId != null) {
            jdbc.update(
                "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'WITHIN_CITY_BOUNDARY', 'TEST')",
                UUID.randomUUID(), cityId, id
            )
        }
        return id
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_travel_story_consolidation_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
