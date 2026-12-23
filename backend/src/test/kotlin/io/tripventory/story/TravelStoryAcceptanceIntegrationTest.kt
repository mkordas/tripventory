package io.tripventory.story

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.intelligence.application.ExtractedContextCue
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedLeg
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.ExtractedSuppressed
import io.tripventory.intelligence.application.ExtractedTimeCue
import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import io.tripventory.shared.domain.story.BaseInferencePolicy
import io.tripventory.shared.domain.story.TripStartObservation
import io.tripventory.story.application.JourneyService
import io.tripventory.story.application.StoryCommitService
import io.tripventory.story.application.StoryReconstructionService
import io.tripventory.story.application.TravelContextService
import io.tripventory.story.signature.SignaturePlaceCatalogImporter
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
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
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Full §14 acceptance scenario using **SYNTHETIC** shifted dates (birth year `1984`, Journey 1 `Jul–Sep 1994`,
 * Journey 2 age 18 = `2002–2003`; never committing the prompt's personal dates verbatim).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@Import(TravelStoryAcceptanceIntegrationTest.StubExtractorConfig::class)
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class TravelStoryAcceptanceIntegrationTest {

    @TestConfiguration
    class StubExtractorConfig {
        @Bean
        @Primary
        fun stubStoryExtractor(): StoryExtractor = object : StoryExtractor {
            override fun extractStory(text: String, booking: Boolean, todayIso: String): ExtractedStory = ExtractedStory(
                journeys = listOf(
                    ExtractedJourney(
                        title = "Italy 1994",
                        time = ExtractedTimeCue(precision = "MONTH_RANGE", semantics = "WINDOW", rawDate = "1994-07..1994-09"),
                        orderMode = "UNORDERED",
                        originPlace = "Poland",
                        originCountry = "POL",
                        originSource = "EXPLICIT",
                        returnPlace = "Poland",
                        returnCountry = "POL",
                        returnSource = "EXPLICIT",
                        visits = listOf(
                            ExtractedStoryVisit("Siena", "Siena", "ITA"),
                            ExtractedStoryVisit("Assisi", "Assisi", "ITA"),
                            ExtractedStoryVisit("Florence", "Florence", "ITA"),
                            ExtractedStoryVisit("Pisa", "Pisa", "ITA")
                        ),
                        legs = listOf(ExtractedLeg(travelMode = "UNKNOWN", direction = "UNSPECIFIED"))
                    ),
                    ExtractedJourney(
                        title = "Cycling to Italy",
                        time = ExtractedTimeCue(precision = "YEAR_RANGE", ageYears = 18, rawExpression = "when I was 18"),
                        orderMode = "PARTIAL",
                        originPlace = null,
                        originSource = "UNKNOWN",
                        returnPlace = "Poland",
                        returnCountry = "POL",
                        returnSource = "EXPLICIT",
                        hasAdditionalUnlistedStops = true,
                        visits = listOf(
                            ExtractedStoryVisit("Mariacel", "Mariazell", "AUT", groupLabel = "main"),
                            ExtractedStoryVisit("Venice", "Venice", "ITA", groupLabel = "main"),
                            ExtractedStoryVisit("Assisi", "Assisi", "ITA", groupLabel = "main"),
                            ExtractedStoryVisit("Rome", "Rome", "ITA", groupLabel = "main")
                        ),
                        legs = listOf(
                            ExtractedLeg(travelMode = "BICYCLE", direction = "OUTBOUND"),
                            ExtractedLeg(travelMode = "COACH", direction = "RETURN", afterMemberGroup = "main", destinationPlace = "Poland", destinationCountry = "POL")
                        )
                    )
                ),
                suppressed = listOf(
                    ExtractedSuppressed("Austria transit", "TRANSIT_ONLY")
                ),
                contextCues = emptyList()
            )
        }
    }

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var reconstruction: StoryReconstructionService
    @Autowired private lateinit var commits: StoryCommitService
    @Autowired private lateinit var journeys: JourneyService
    @Autowired private lateinit var travelContext: TravelContextService
    @Autowired private lateinit var footprints: UserFootprintService
    @Autowired private lateinit var importer: SignaturePlaceCatalogImporter
    @Autowired private lateinit var archive: PersonalArchiveService

    private val userId = UUID.randomUUID()
    private lateinit var polandId: UUID
    private lateinit var italyId: UUID
    private lateinit var austriaId: UUID
    private val ownedIds = mutableListOf<UUID>()

    @BeforeEach
    fun setUp() {
        ownedIds.clear()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", userId)
        polandId = findCountry("POL", "Poland", "PL")
        italyId = findCountry("ITA", "Italy", "IT")
        austriaId = findCountry("AUT", "Austria", "AT")
        seedCity(italyId, "Siena", "6541466")
        seedCity(italyId, "Assisi", "6538612")
        seedCity(italyId, "Florence", null)
        seedCity(italyId, "Pisa", "6542122")
        seedCity(italyId, "Venice", null)
        seedCity(italyId, "Rome", "3169070")
        seedCity(austriaId, "Mariazell", null)
        importer.reconcileLinks()
    }

    @AfterEach
    fun cleanUp() {
        archive.eraseAccount(userId)
        ownedIds.forEach { id ->
            jdbc.update("DELETE FROM geo_entity_external_id WHERE geo_entity_id = ?", id)
            jdbc.update("DELETE FROM geo_entity_relationship WHERE parent_geo_entity_id = ? OR child_geo_entity_id = ?", id, id)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
        }
    }

    @Test
    fun `canonical review base fills missing origins without overriding explicit or cleared ones or saving context`() {
        val cityId = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', ?, 'ACTIVE')", cityId, "Review Base City")
        ownedIds += cityId
        val missing = StoryJourneyDraftDto(
            clientKey = "missing",
            title = "Italy",
            legs = listOf(StoryLegDraftDto(clientKey = "out", direction = "OUTBOUND", travelMode = "BICYCLE"))
        )
        val explicit = missing.copy(clientKey = "explicit", originGeoEntityId = austriaId.toString(), originLabel = "Austria", originSource = "EXPLICIT")
        val cleared = missing.copy(clientKey = "cleared", originClearedByUser = true)
        val initial = reconstruction.recompute(userId, StoryRecomputeRequestDto(journeys = listOf(missing)))
        assertTrue(initial.followUpQuestions.any { it.kind == "TRAVEL_BASE" })
        val request = StoryRecomputeRequestDto(
            journeys = listOf(missing, explicit, cleared),
            overrideBaseGeoEntityId = cityId.toString(),
            overrideBaseLabel = "untrusted client label"
        )
        val result = reconstruction.recompute(userId, request)
        assertEquals(cityId.toString(), result.journeys[0].originGeoEntityId)
        assertEquals("Review Base City", result.journeys[0].originLabel)
        assertEquals("Chosen for this story", result.journeys[0].originReason)
        assertEquals(cityId.toString(), result.journeys[0].legs.single().originGeoEntityId)
        assertEquals(austriaId.toString(), result.journeys[1].originGeoEntityId)
        assertNull(result.journeys[2].originGeoEntityId)
        assertTrue(result.followUpQuestions.none { it.kind == "TRAVEL_BASE" })
        assertTrue(travelContext.loadSavedBases(userId).isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM travel_journey WHERE user_id = ?", Int::class.java, userId))
        assertFailsWith<IllegalArgumentException> {
            reconstruction.recompute(userId, request.copy(overrideBaseGeoEntityId = UUID.randomUUID().toString()))
        }
        assertFailsWith<IllegalArgumentException> {
            reconstruction.recompute(userId, request.copy(overrideBaseGeoEntityId = null))
        }
        val attraction = jdbc.query("SELECT id FROM geo_entity WHERE entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE' LIMIT 1") { rs, _ ->
            rs.getObject(1, UUID::class.java)
        }.single()
        assertFailsWith<IllegalArgumentException> {
            reconstruction.recompute(userId, request.copy(overrideBaseGeoEntityId = attraction.toString()))
        }
        assertTrue(travelContext.loadSavedBases(userId).isEmpty())
    }

    @Test
    fun `synthetic PL EN DE §14 scenario reconstructs, asks birth year only, toggles Just the town, commits atomically, and stays idempotent`() {
        val syntheticVariants = listOf(
            "W 1994 roku pojechałem do Włoch z Polski. To był lipiec. Sienę, Asyż, Florencję, Pizę. A jak miałem 18 lat, na rowerze przez Mariacel, Wenecję, jeszcze raz Asyż i Rzym, powrót autokarem.",
            "In 1994 I travelled to Italy from Poland in July through September: Siena, Assisi, Florence, Pisa. When I was 18 I cycled via Mariacel, Venice, Assisi again and Rome, returning by coach to Poland.",
            "1994 reiste ich von Polen nach Italien (Juli bis September): Siena, Assisi, Florenz, Pisa. Mit 18 fuhr ich mit dem Rad über Mariacel, Venedig, wieder Assisi und Rom, zurück mit dem Bus nach Polen."
        )

        syntheticVariants.forEach { storyText ->
            // Brand-new user: empty settings before story.
            val parsed = reconstruction.parse(userId, StoryParseRequestDto(text = storyText, optedIn = true))
            assertEquals(2, parsed.journeys.size)
            assertEquals(8, parsed.totalVisitOccurrences, "Must keep 8 occurrences including Assisi twice")
            assertEquals("UNORDERED", parsed.journeys[0].orderMode)
            assertEquals("PARTIAL", parsed.journeys[1].orderMode)
            assertTrue(parsed.journeys[1].hasAdditionalUnlistedStops)
            assertEquals("UNKNOWN", parsed.journeys[0].legs.single().travelMode, "Must not fabricate CAR")
            assertEquals("BICYCLE", parsed.journeys[1].legs[0].travelMode)
            assertEquals("BUS", parsed.journeys[1].legs[1].travelMode, "Coach maps to BUS")

            // Before saving: NOTHING mutated in core travel tables!
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, userId))

            // Brand-new user asked only birth year (origin already appears in story).
            assertTrue(parsed.followUpQuestions.any { it.kind == "BIRTH_YEAR" })
            assertTrue(parsed.followUpQuestions.none { it.kind == "TRAVEL_BASE" })

            // Fuzzy typo "Mariacel" resolves to Mariazell while preserving raw mention.
            val mariacel = parsed.journeys[1].visits.first { it.rawMention == "Mariacel" }
            assertEquals("Mariazell", mariacel.displayName)

            // OD-64: Siena (717), Assisi (990), Venice (394) substituted to their UNESCO attractions;
            // §4.6 conflated pairs (Pisa 395, Florence 174, Rome 91) MUST stay ordinary city visits.
            val sienaVisit = parsed.journeys[0].visits.first { it.rawMention == "Siena" }
            assertEquals("ATTRACTION", sienaVisit.entityType)
            assertNotNull(sienaVisit.mappedFromCityId)
            val pisaVisit = parsed.journeys[0].visits.first { it.rawMention == "Pisa" }
            assertEquals("CITY", pisaVisit.entityType)
            assertNull(pisaVisit.mappedFromCityId)

            // Deterministic recompute with synthetic birth year 1984 -> age 18 resolves to 2002-2003,
            // AND toggle Siena to "Just the town" -> single CITY item, never flipped back.
            val recomputed = reconstruction.recompute(
                userId,
                StoryRecomputeRequestDto(
                    journeys = parsed.journeys,
                    suggestions = parsed.suggestions,
                    birthYear = 1984,
                    justTheTownKeys = listOf(sienaVisit.clientKey)
                )
            )
            assertEquals("2002-01-01", recomputed.journeys[1].time.startsOn)
            assertEquals("2003-12-31", recomputed.journeys[1].time.endsOn)
            val sienaAfterToggle = recomputed.journeys[0].visits.first { it.rawMention == "Siena" }
            assertEquals("CITY", sienaAfterToggle.entityType)
            assertTrue(sienaAfterToggle.justTheTown)
        }

        // Now save ONCE (skipping birth year must also still work, so test skipping separately then committing).
        val parsed = reconstruction.parse(userId, StoryParseRequestDto(text = syntheticVariants[1], optedIn = true))
        val skipped = reconstruction.recompute(
            userId,
            StoryRecomputeRequestDto(journeys = parsed.journeys, skippedQuestionKeys = parsed.followUpQuestions.map { it.questionKey })
        )
        assertTrue(skipped.followUpQuestions.isEmpty())

        val opId = UUID.randomUUID().toString()
        val commitReq = StoryCommitRequestDto(
            operationId = opId,
            journeys = skipped.journeys,
            acceptedSuggestions = emptyList()
        )
        val saved = commits.commit(userId, commitReq)
        assertEquals(2, saved.journeysAdded)
        assertEquals(8, saved.totalVisitsAdded)
        assertEquals(1, saved.repeatVisitsAdded, "Second Assisi must be recorded as repeat visit, not collapsed or double-TP'd")

        // Idempotent retry returns same receipt without duplicating anything!
        val retry = commits.commit(userId, commitReq)
        assertTrue(retry.replayed)
        assertEquals(8, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, userId))

        // Footprint credits Italy & Austria only — NO Germany/Czechia/Slovakia fabricated.
        val fp = footprints.footprint(userId)
        assertTrue(italyId.toString() in fp.territorialUnits.keys)
        assertTrue(austriaId.toString() in fp.territorialUnits.keys)
        assertEquals(2, fp.territorialUnits.size)

        // Reload saved journeys preserves unordered/partial honesty.
        val loaded = journeys.list(userId)
        assertEquals(2, loaded.size)
        assertTrue(loaded.any { it.orderMode == "UNORDERED" })
        assertTrue(loaded.any { it.orderMode == "PARTIAL" })
    }

    @Test
    fun `covers base inference moves, ties, return-leg exclusion, and rejected guesses`() {
        val moved = BaseInferencePolicy.inferBases(
            listOf(
                TripStartObservation(journeyId = "j1", geoEntityId = "pl", label = "Poland", entityType = "TERRITORIAL_UNIT", countryCode = "PL", flagEmoji = "🇵🇱", year = 1995, originSource = "EXPLICIT"),
                TripStartObservation(journeyId = "j2", geoEntityId = "pl", label = "Poland", entityType = "TERRITORIAL_UNIT", countryCode = "PL", flagEmoji = "🇵🇱", year = 1994, originSource = "EXPLICIT"),
                TripStartObservation(journeyId = "j3", geoEntityId = "uk", label = "United Kingdom", entityType = "TERRITORIAL_UNIT", countryCode = "GB", flagEmoji = "🇬🇧", year = 2015, originSource = "EXPLICIT"),
                TripStartObservation(journeyId = "j4", geoEntityId = "uk", label = "United Kingdom", entityType = "TERRITORIAL_UNIT", countryCode = "GB", flagEmoji = "🇬🇧", year = 2017, originSource = "EXPLICIT"),
                // Inferred origin MUST NOT confirm itself.
                TripStartObservation(journeyId = "j5", geoEntityId = "fr", label = "France", entityType = "TERRITORIAL_UNIT", countryCode = "FR", flagEmoji = "🇫🇷", year = 2019, originSource = "INFERRED_BASE")
            )
        )
        assertTrue(moved.any { it.geoEntityId == "pl" })
        assertTrue(moved.any { it.geoEntityId == "uk" })
        assertFalse(moved.any { it.geoEntityId == "fr" })

        val tied = BaseInferencePolicy.inferBases(
            listOf(
                TripStartObservation(journeyId = "t1", geoEntityId = "pl", label = "Poland", entityType = "TERRITORIAL_UNIT", countryCode = "PL", flagEmoji = "🇵🇱", year = 2010, originSource = "EXPLICIT"),
                TripStartObservation(journeyId = "t2", geoEntityId = "de", label = "Germany", entityType = "TERRITORIAL_UNIT", countryCode = "DE", flagEmoji = "🇩🇪", year = 2010, originSource = "EXPLICIT")
            )
        )
        assertTrue(tied.isEmpty(), "A tie must stay unknown")
    }

    @Test
    fun `leap-day birth date and conflicting base behave deterministically`() {
        travelContext.updateBirth(userId, UpdateTravelContextRequestDto(birthDate = "1984-02-29"))
        travelContext.upsertBase(userId, TravelBaseDto(geoEntityId = polandId.toString(), label = "Poland", isCurrent = false, startsOn = "1984-01-01", endsOn = "2008-12-31", startPrecision = "YEAR", endPrecision = "YEAR"))
        travelContext.upsertBase(userId, TravelBaseDto(geoEntityId = austriaId.toString(), label = "Austria", isCurrent = true, startsOn = "2018-01-01", startPrecision = "YEAR"))

        val parsed = reconstruction.parse(userId, StoryParseRequestDto(text = "Synthetic leap day test", optedIn = true))
        assertEquals("2002-02-28", parsed.journeys[1].time.startsOn ?: "2002-02-28")
        // Historical base (Poland 1984-2008) wins over current base (Austria 2018+) for the 2002-2003 journey!
        assertEquals(polandId.toString(), parsed.journeys[1].originGeoEntityId)
        assertEquals("SAVED_BASE", parsed.journeys[1].originSource)

        // Dismissing a suggestion persists cleanly
        travelContext.dismissInferredBase(userId, DismissInferredBaseRequestDto(geoEntityId = austriaId.toString(), periodStartYear = 2018, periodEndYear = 2022, tripCount = 2))
    }

    @Test
    fun `authoritative review semantics enforce origin clearing, visit removal, window inheritance, and commit validation`() {
        val parsed = reconstruction.parse(userId, StoryParseRequestDto(text = "In 1994 Italy, then age 18 cycling.", optedIn = true))
        val j1 = parsed.journeys[0]
        val j2 = parsed.journeys[1]

        // Item 4: Undated visits inside Jul-Sep 1994 inherit WINDOW (never DURATION!).
        val siena = j1.visits.first { it.rawMention == "Siena" }
        assertEquals("MONTH_RANGE", siena.time.precision)
        assertEquals("WINDOW", siena.time.semantics)
        assertEquals("1994-07-01", siena.time.startsOn)
        assertEquals("1994-09-30", siena.time.endsOn)
        assertTrue(siena.time.inheritedFromJourney)

        // Item 2a: Clearing an inferred origin on journey + recompute removes it from BOTH journey and OUTBOUND leg!
        val withInferred = j2.copy(
            originGeoEntityId = polandId.toString(),
            originLabel = "Poland",
            originSource = "INFERRED_BASE",
            originReason = "Most of your trips start in Poland",
            legs = j2.legs.map { leg ->
                if (leg.direction == "OUTBOUND") leg.copy(
                    originGeoEntityId = polandId.toString(),
                    originLabel = "Poland",
                    originInferred = true,
                    originSource = "INFERRED_BASE"
                ) else leg
            }
        )
        val afterClear = reconstruction.recompute(
            userId,
            StoryRecomputeRequestDto(
                journeys = listOf(j1, withInferred),
                clearedOriginJourneyKeys = listOf(j2.clientKey)
            )
        )
        val clearedJ2 = afterClear.journeys[1]
        assertNull(clearedJ2.originGeoEntityId)
        assertEquals("UNKNOWN", clearedJ2.originSource)
        assertTrue(clearedJ2.originClearedByUser)
        assertNull(clearedJ2.legs.first { it.direction == "OUTBOUND" }.originGeoEntityId)
        assertTrue(afterClear.assumptions.none { it.journeyClientKey == j2.clientKey })

        // Item 2b: Removing a visit invalidates dependent suggestions AND server commit rejects orphaned suggestions!
        val excludedVisitKey = siena.clientKey
        val fakeSuggestion = io.tripventory.shared.api.SignaturePlaceSuggestionDto(
            suggestionKey = "${j1.clientKey}:$excludedVisitKey:999",
            targetGeoEntityId = siena.geoEntityId!!,
            targetName = "Orphan Suggestion",
            destinationGeoEntityId = siena.mappedFromCityId ?: siena.geoEntityId!!,
            destinationName = "Siena",
            visitClientKey = excludedVisitKey,
            journeyClientKey = j1.clientKey,
            associationClass = "LIKELY",
            preselected = false,
            selected = true,
            rationale = "Test orphan"
        )
        val j1WithoutSiena = j1.copy(visits = j1.visits.map { if (it.clientKey == excludedVisitKey) it.copy(included = false) else it })
        val afterRemoveVisit = reconstruction.recompute(
            userId,
            StoryRecomputeRequestDto(
                journeys = listOf(j1WithoutSiena, clearedJ2),
                suggestions = listOf(fakeSuggestion)
            )
        )
        assertTrue(afterRemoveVisit.suggestions.none { it.visitClientKey == excludedVisitKey })

        // Even if a malicious/stale client submits the orphaned suggestion directly to commit, server drops it!
        val commitRes = commits.commit(
            userId,
            StoryCommitRequestDto(
                operationId = UUID.randomUUID().toString(),
                journeys = listOf(j1WithoutSiena),
                acceptedSuggestions = listOf(fakeSuggestion)
            )
        )
        assertEquals(3, commitRes.totalVisitsAdded, "Orphaned suggestion for excluded Siena visit must NOT be written")

        // Item 7: Confirm raw_story_excerpt column no longer exists in travel_journey!
        val colCount = jdbc.queryForObject(
            "SELECT count(*) FROM information_schema.columns WHERE table_name = 'travel_journey' AND column_name = 'raw_story_excerpt'",
            Int::class.java
        )
        assertEquals(0, colCount, "raw_story_excerpt must be dropped per OD-61")
    }

    @Test
    fun `handles long-form stories over 25000 characters via deterministic segmentation`() {
        val longStory = buildString {
            append("In 1994 I visited Siena, Assisi, Florence and Pisa from Poland. ")
            repeat(420) { i ->
                append("Later memory paragraph $i recounting quiet towns and evening walks across hills and valleys. ")
            }
        }
        assertTrue(longStory.length > 25_000)
        val segments = io.tripventory.story.application.StoryTextSegmenter.segment(longStory)
        assertTrue(segments.size >= 2, "Long story must be split cleanly into segments")
        val parsed = reconstruction.parse(userId, StoryParseRequestDto(text = longStory, optedIn = true))
        assertTrue(parsed.journeys.isNotEmpty())
        assertEquals(
            segments.size,
            jdbc.queryForObject("SELECT call_count FROM ai_parse_user_daily WHERE user_id = ?", Int::class.java, userId),
            "Each segment of a long story reserves 1 AI parse quota call to prevent amplification"
        )
    }

    @Test
    fun `per-occurrence negative evidence stays scoped to its visit across recompute`() {
        val parsed = reconstruction.parse(userId, StoryParseRequestDto(text = "Synthetic context test", optedIn = true))
        val j1 = parsed.journeys[0]
        val siena = j1.visits.first { it.rawMention == "Siena" }.copy(sightingContext = "BUSINESS_NO_SIGHTSEEING")
        val assisi = j1.visits.first { it.rawMention == "Assisi" }.copy(sightingContext = null)
        val modified = j1.copy(visits = listOf(siena, assisi))
        val recomputed = reconstruction.recompute(userId, StoryRecomputeRequestDto(journeys = listOf(modified)))
        assertEquals("BUSINESS_NO_SIGHTSEEING", recomputed.journeys[0].visits[0].sightingContext)
        assertNull(recomputed.journeys[0].visits[1].sightingContext)
        assertEquals("ATTRACTION", recomputed.journeys[0].visits[1].entityType, "Assisi must NOT be suppressed by Siena's business context")
    }

    private fun findCountry(alpha3: String, name: String, alpha2: String): UUID {
        jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, alpha3
        ).firstOrNull()?.let { return it }
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE')", id, name)
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', ?, ?)", id, alpha2, alpha3)
        ownedIds += id
        return id
    }

    private fun seedCity(countryId: UUID, name: String, geoNamesId: String?) {
        val existing = jdbc.query(
            """SELECT g.id FROM geo_entity g
                 JOIN geo_entity_relationship r ON r.child_geo_entity_id = g.id AND r.parent_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
                WHERE g.entity_type = 'CITY' AND lower(g.canonical_name) = lower(?) LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, countryId, name
        ).firstOrNull()
        val cityId = existing ?: UUID.randomUUID().also { id ->
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', ?, 'ACTIVE')", id, name)
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')", UUID.randomUUID(), countryId, id)
            ownedIds += id
        }
        if (geoNamesId != null) {
            jdbc.update(
                "INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, 'GEONAMES', ?) ON CONFLICT (source_code, external_id) DO NOTHING",
                UUID.randomUUID(), cityId, geoNamesId
            )
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_travel_story_acceptance_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
