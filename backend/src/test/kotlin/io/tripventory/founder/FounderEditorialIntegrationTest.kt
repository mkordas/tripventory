package io.tripventory.founder

import io.tripventory.explore.application.EditorialCandidateScores
import io.tripventory.geography.infrastructure.jdbc.JdbcPublishedSightScores
import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.ForbiddenException
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.explore.application.ExploreService
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.founder.application.FounderAccess
import io.tripventory.founder.application.FounderProperties
import io.tripventory.founder.application.FounderPublicService
import io.tripventory.founder.application.FounderStudioService
import io.tripventory.founder.application.FounderTravellerService
import io.tripventory.founder.infrastructure.jdbc.JdbcFounderRepository
import io.tripventory.motion.application.authoring.MotionAuthoringActor
import io.tripventory.motion.application.authoring.MotionProductOwnerAuthorizer
import io.tripventory.motion.application.authoring.MotionProductOwnerProperties
import io.tripventory.motion.application.editorial.MotionEditorialActorProvider
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.shared.api.CheckFounderFactRequestDto
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderStopInputDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTransitionRequestDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SaveFounderStopsRequestDto
import io.tripventory.shared.api.SetFounderMarkRequestDto
import io.tripventory.shared.api.SetFounderMetricRequestDto
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TV-1300: founder content against the real schema. All people, places' notes and dates here are synthetic. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FounderEditorialIntegrationTest {
    @LocalServerPort private var port = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactions: TransactionTemplate
    @Autowired private lateinit var repository: JdbcFounderRepository
    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var entities: UserFootprintRepository
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var catalogue: PublicCatalogueFacade
    @Autowired private lateinit var explore: ExploreService
    @Autowired private lateinit var traveller: FounderTravellerService
    @Autowired private lateinit var studio: FounderStudioService
    @Autowired private lateinit var public: FounderPublicService
    @Autowired private lateinit var archive: PersonalArchiveService
    @Autowired private lateinit var editorial: EditorialCandidateScores
    private val scores by lazy { JdbcPublishedSightScores(jdbc, editorial) }

    private val clock = MutableClock(Instant.parse("2026-10-20T12:00:00Z"))
    private val viewer: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private lateinit var places: List<UUID>

    @BeforeEach
    fun clean() {
        listOf("founder_subject", "founder_mark", "founder_fact_check", "founder_public_metric", "founder_audit", "travel_plan",
            "place_want_operation", "place_want_revision", "place_want_episode", "visit_episode").forEach { jdbc.update("DELETE FROM $it") }
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT DO NOTHING", FOUNDER, viewer)
        places = jdbc.queryForList(
            """SELECT e.id FROM geo_entity e JOIN current_sight_score s ON s.geo_entity_id = e.id
               WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE' ORDER BY s.score_ordinal LIMIT 5""", UUID::class.java,
        ).filterNotNull()
    }

    @Test
    fun `a draft stays private and an edit leaves the live text in place`() {
        val subject = create(FounderSubjectKind.PLACE_TAKE, place = places[0])
        val draft = studio.saveDraft(id(subject), draft("en", "VERDICT" to "CANARY first verdict"))
        assertFalse("CANARY" in get("/api/v1/public/web/founder/places/${places[0]}").body())
        assertFailsWith<ConflictException>("publication needs approval") { studio.publish(revision(draft), FounderTransitionRequestDto(0)) }

        publish(draft)
        assertTrue("CANARY first verdict" in get("/api/v1/public/web/founder/places/${places[0]}").body())
        val second = studio.saveDraft(id(subject), draft("en", "VERDICT" to "Second verdict"))
        assertTrue("CANARY first verdict" in get("/api/v1/public/web/founder/places/${places[0]}").body())
        publish(second)
        val live = get("/api/v1/public/web/founder/places/${places[0]}")
        assertTrue("Second verdict" in live.body() && "CANARY" !in live.body())
        assertFalse(live.body().contains(Regex("score|rating|owner|userId", RegexOption.IGNORE_CASE)))

        studio.withdraw(id(subject))
        assertFalse("verdict" in get("/api/v1/public/web/founder/places/${places[0]}").body())
        assertEquals("no-cache", live.headers().firstValue("Cache-Control").get())
    }

    @Test
    fun `conflicting editors cannot overwrite each other`() {
        val subject = create(FounderSubjectKind.PLACE_TAKE, place = places[0])
        val first = studio.saveDraft(id(subject), draft("en", "VERDICT" to "One"))
        assertFailsWith<ConflictException> { studio.saveDraft(id(subject), draft("en", "VERDICT" to "Blind write")) }
        val second = studio.saveDraft(id(subject), draft("en", "VERDICT" to "Two", version = 0))
        assertEquals("Two", second.revisions.single().texts.single().body)
        assertFailsWith<ConflictException> { studio.approve(revision(first), FounderTransitionRequestDto(0)) }
        studio.approve(revision(second), FounderTransitionRequestDto(1))
        val edited = studio.saveDraft(id(subject), draft("en", "VERDICT" to "Three", version = 2))
        assertEquals("DRAFT", edited.revisions.single().state, "an edit needs a new approval")
        assertFailsWith<IllegalArgumentException> { studio.saveDraft(id(subject), draft("en", "COSTS" to "x", version = 3)) }
    }

    @Test
    fun `a translation disappears as soon as its original changes`() {
        val subject = create(FounderSubjectKind.PROFILE)
        val english = publish(studio.saveDraft(id(subject), draft("en", "INTRO" to "Hello")))
        val source = english.revisions.single { it.state == "PUBLISHED" }.id
        publish(studio.saveDraft(id(subject), draft("pl", "INTRO" to "Cześć", from = source)), "pl")
        assertEquals("pl", public.profile("pl")!!.locale)

        publish(studio.saveDraft(id(subject), draft("en", "INTRO" to "Hello again")))
        val stale = public.profile("pl")!!
        assertEquals("en" to "Hello again", stale.locale to stale.texts.single().body)
        assertTrue(studio.overview("en").subjects.single().revisions.single { it.locale == "pl" }.stale)
        assertFailsWith<ConflictException> { studio.saveDraft(id(subject), draft("pl", "INTRO" to "Cześć", from = source)) }
    }

    @Test
    fun `a scheduled text waits for its day and a journey for its end`() {
        val at = fixed()
        val subject = at.studio.create(CreateFounderSubjectRequestDto("PLACE_TAKE", places[0].toString()))
        fun schedule(text: String, day: String) {
            val saved = at.studio.saveDraft(id(subject), draft("en", "VERDICT" to text))
            at.studio.approve(revision(saved), FounderTransitionRequestDto(0))
            at.studio.publish(revision(saved), FounderTransitionRequestDto(1, day))
        }
        schedule("Later", "2026-10-22")
        assertTrue(at.public.place(places[0], "en").isEmpty)
        clock.now = Instant.parse("2026-10-22T00:00:00Z")
        assertEquals("Later", at.public.place(places[0], "en").texts.single().body)

        val future = at.studio.create(CreateFounderSubjectRequestDto("JOURNEY", slug = "synthetic-loop", completedOn = "2026-10-25"))
        at.studio.saveStops(id(future), SaveFounderStopsRequestDto(listOf(FounderStopInputDto(places[0].toString(), 1))))
        val text = at.studio.saveDraft(id(future), draft("en", "TITLE" to "Synthetic loop"))
        at.studio.approve(revision(text), FounderTransitionRequestDto(0))
        assertFailsWith<ConflictException> { at.studio.publish(revision(text), FounderTransitionRequestDto(1)) }
        assertFailsWith<ConflictException> { at.studio.publish(revision(text), FounderTransitionRequestDto(1, "2026-10-25")) }
        at.studio.publish(revision(text), FounderTransitionRequestDto(1, "2026-10-26"))
        assertFailsWith<NotFoundException> { at.public.guide(FounderSubjectKind.JOURNEY, "synthetic-loop", "en") }
        clock.now = Instant.parse("2026-10-26T00:00:00Z")
        assertEquals("Synthetic loop", at.public.guide(FounderSubjectKind.JOURNEY, "synthetic-loop", "en").title)
    }

    @Test
    fun `a visit claim needs a visit and vanishes with it`() {
        val place = places[0]
        assertFailsWith<ConflictException> { studio.setMark(place, SetFounderMarkRequestDto("BEEN_THERE", true, "2024-05"), "en") }
        studio.setMark(place, SetFounderMarkRequestDto("FOUNDERS_PICK", true), "en")
        assertEquals(listOf("FOUNDERS_PICK"), public.place(place, "en").marks.map { it.kind })
        assertFailsWith<IllegalArgumentException> { studio.setMark(place, SetFounderMarkRequestDto("ON_MY_RADAR", true, "2024-05"), "en") }

        visit(FOUNDER, place)
        assertFalse(public.place(place, "en").marks.any { it.kind == "BEEN_THERE" }, "a visit alone publishes nothing")
        studio.setMark(place, SetFounderMarkRequestDto("BEEN_THERE", true, "2024-05"), "en")
        val subject = create(FounderSubjectKind.PLACE_TAKE, place = place)
        publish(studio.saveDraft(id(subject), draft("en", "VERDICT" to "Go", "SURPRISE" to "Synthetic surprise")))
        public.place(place, "en").let {
            assertEquals(listOf("BEEN_THERE" to "2024-05", "FOUNDERS_PICK" to null), it.marks.map { m -> m.kind to m.month })
            assertEquals(2, it.texts.size)
        }
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", FOUNDER)
        public.place(place, "en").let {
            assertEquals(listOf("FOUNDERS_PICK"), it.marks.map { m -> m.kind })
            assertEquals(listOf("VERDICT"), it.texts.map { t -> t.field })
        }
    }

    @Test
    fun `an expired or revoked check disappears alone`() {
        val at = fixed()
        fun check(fact: String, until: String) = at.studio.checkFact(places[0], CheckFounderFactRequestDto(
            FounderFactDto(fact, "P1", "5 EUR", "Synthetic price board", "2026-10-19", until)), "en")
        check("PARKING_PRICE", "2026-10-21")
        check("OPENING_HOURS", "2026-12-01")
        assertEquals(2, at.public.place(places[0], "en").facts.size)
        clock.now = Instant.parse("2026-10-22T00:00:00Z")
        assertEquals(listOf("OPENING_HOURS"), at.public.place(places[0], "en").facts.map { it.fact })
        val open = at.studio.place(places[0], "en").facts.single { it.fact.fact == "OPENING_HOURS" }
        at.studio.revokeFact(UUID.fromString(open.id), "VALUE_CHANGED")
        assertTrue(at.public.place(places[0], "en").facts.isEmpty())
        assertFailsWith<NotFoundException> { at.studio.revokeFact(UUID.fromString(open.id), "VALUE_CHANGED") }
    }

    @Test
    fun `figures appear only when released and follow the live count`() {
        assertEquals(404, get("/api/v1/public/web/founder").statusCode())
        publish(studio.saveDraft(id(create(FounderSubjectKind.PROFILE)), draft("en", "INTRO" to "Hello")))
        visit(FOUNDER, places[0])
        assertNull(public.profile("en")!!.stats.countries)
        assertTrue(public.profile("en")!!.countries.isEmpty())
        listOf("COUNTRIES", "CONTINENTS", "AIRPORTS").forEach { studio.setMetric(SetFounderMetricRequestDto(it, true)) }
        val stats = public.profile("en")!!.stats
        assertEquals(countries.visitedCount(FOUNDER), stats.countries)
        assertTrue(stats.countries!! >= 1 && stats.continents!! >= 1)
        assertEquals(0, stats.airports)
        assertTrue(public.profile("en")!!.countries.isEmpty(), "a total does not reveal the list")
        assertFailsWith<NotFoundException> { public.compare(viewer, "en") }

        studio.setMetric(SetFounderMetricRequestDto("COUNTRY_MAP", true))
        visit(viewer, places[0])
        val compared = public.compare(viewer, "en")
        assertTrue(compared.shared.isNotEmpty() && compared.onlyYours.isEmpty() && compared.onlyFounders.isEmpty())

        // Antarctica is a special area, not one of the countries the default settings count.
        visit(FOUNDER, jdbc.queryForObject("SELECT id FROM geo_entity WHERE canonical_name = 'Antarctica'", UUID::class.java)!!)
        val again = public.profile("en")!!
        assertEquals(again.stats.countries, again.countries.size, "the map shows exactly the countries in the total")
        assertEquals(stats.countries to stats.continents, again.stats.countries to again.stats.continents)
        assertEquals(compared, public.compare(viewer, "en"))
        studio.setMetric(SetFounderMetricRequestDto("COUNTRIES", false))
        assertNull(public.profile("en")!!.stats.countries)
    }

    @Test
    fun `save all adds only missing places and repeats safely`() {
        collection("synthetic-five", places)
        visit(viewer, places[0])
        assertEquals(1 to 5, traveller.let { public.progress(viewer, "synthetic-five") }.let { it.visited to it.total })
        val first = traveller.saveAll(viewer, "synthetic-five")
        assertEquals(listOf(4, 1, 0), listOf(first.added, first.alreadySaved, first.unavailable))
        val again = traveller.saveAll(viewer, "synthetic-five")
        assertEquals(listOf(0, 5, 0), listOf(again.added, again.alreadySaved, again.unavailable))
        assertEquals(4, count("place_want_episode", viewer))
        assertEquals(1, count("visit_episode", viewer))
    }

    @Test
    fun `a copied journey is one independent plan without history`() {
        val subject = studio.create(CreateFounderSubjectRequestDto("JOURNEY", slug = "synthetic-alps", completedOn = "2026-05-10"))
        studio.saveStops(id(subject), SaveFounderStopsRequestDto(listOf(1, 1, 2, 4).mapIndexed { i, day -> FounderStopInputDto(places[i].toString(), day) }))
        publish(studio.saveDraft(id(subject), draft("en", "TITLE" to "Synthetic Alps")))
        assertFalse("2026-05" in get("/api/v1/public/web/founder/journeys/synthetic-alps").body(), "the real travel dates stay private")
        val stops = public.guide(FounderSubjectKind.JOURNEY, "synthetic-alps", "en").stops
        assertTrue(stops.all { it.point != null && it.categoryCode != null }, "the map and the artwork use catalogue data")
        val guidePage = get("/michal/journeys/synthetic-alps").body()
        assertEquals(4, "class=\"stop\"".toRegex().findAll(guidePage).count())
        assertTrue("class=\"route\"" in guidePage)
        assertFalse("has yet to visit" in guidePage, "a finished journey is not a selection of unseen places")
        val visits = count("visit_episode", viewer)
        // 28 March 2027 is the start of daylight saving time in most of Europe.
        val request = CopyFounderJourneyRequestDto(UUID.randomUUID().toString(), "2027-03-27", listOf(2, 3, 4))
        val plan = traveller.copyJourney(viewer, "synthetic-alps", request)
        assertEquals(listOf("2027-03-27", "2027-03-28", "2027-03-30"), plan.stops.map { it.plannedOn })
        studio.withdraw(id(subject))
        assertEquals(plan.id, traveller.copyJourney(viewer, "synthetic-alps", request).id, "a retry finds the same plan")
        assertFailsWith<ConflictException> { traveller.copyJourney(viewer, "synthetic-alps", request.copy(positions = listOf(1))) }
        assertFailsWith<NotFoundException> { traveller.copyJourney(viewer, "synthetic-alps", request.copy(requestId = UUID.randomUUID().toString())) }
        assertEquals(listOf(plan.id), traveller.plans(viewer, "en").map { it.id })
        assertEquals(visits, count("visit_episode", viewer))
        assertTrue(traveller.plans(FOUNDER, "en").isEmpty())
        assertFailsWith<NotFoundException> { traveller.deletePlan(FOUNDER, UUID.fromString(plan.id)) }
        assertEquals(listOf(plan.id), archive.exportArchive(viewer).travelPlans.map { it.id })
        traveller.deletePlan(viewer, UUID.fromString(plan.id))
        assertTrue(traveller.plans(viewer, "en").isEmpty())
    }

    @Test
    fun `starter biography imports once and stays a draft`() {
        val first = studio.importStarter()
        assertEquals(setOf("en", "pl"), first.revisions.map { it.locale }.toSet())
        assertTrue(first.revisions.all { it.state == "DRAFT" })
        val polish = first.revisions.single { it.locale == "pl" }
        studio.saveDraft(id(first), draft("pl", "INTRO" to "Moja wersja", version = polish.rowVersion))
        val again = studio.importStarter()
        assertEquals(first.revisions.map { it.id }, again.revisions.map { it.id })
        assertEquals("Moja wersja", again.revisions.single { it.locale == "pl" }.texts.single().body)
        assertNull(public.profile("en"))
    }

    @Test
    fun `only the bound account reaches the studio`() {
        val bound = MotionProductOwnerProperties(userIds = listOf(FOUNDER.toString()))
        val denied = listOf(
            access(bound, viewer),
            access(MotionProductOwnerProperties(), FOUNDER),
            access(bound, FOUNDER, enabled = false),
            access(MotionProductOwnerProperties(userIds = listOf(FOUNDER.toString(), viewer.toString())), FOUNDER),
            access(bound.copy(oidcIdentities = listOf("https://accounts.google.com|synthetic")), FOUNDER),
        )
        denied.forEach { access ->
            assertFalse(access.isFounder())
            val closed = FounderStudioService(access, repository, public, footprint)
            val any = UUID.randomUUID()
            val calls: List<() -> Any> = listOf(
                { closed.overview("en") }, { closed.place(places[0], "en") }, { closed.importStarter() }, { closed.withdraw(any) },
                { closed.create(CreateFounderSubjectRequestDto("PROFILE")) }, { closed.saveDraft(any, draft("en", "INTRO" to "x")) },
                { closed.approve(any, FounderTransitionRequestDto(0)) }, { closed.publish(any, FounderTransitionRequestDto(0)) },
                { closed.discardDraft(any, 0) }, { closed.saveStops(any, SaveFounderStopsRequestDto(emptyList())) },
                { closed.setMark(places[0], SetFounderMarkRequestDto("FOUNDERS_PICK", true), "en") }, { closed.revokeFact(any, "CONFLICT") },
                { closed.checkFact(places[0], CheckFounderFactRequestDto(FounderFactDto("PARKING_PRICE", "", "1", "x", "2026-01-01", "2026-01-02")), "en") },
                { closed.setMetric(SetFounderMetricRequestDto("COUNTRIES", true)) },
            )
            calls.forEach { call -> assertFailsWith<ForbiddenException> { call() } }
        }
        assertTrue(access(bound, FOUNDER).isFounder())
        assertEquals(0, jdbc.queryForObject("SELECT (SELECT count(*) FROM founder_subject) + (SELECT count(*) FROM founder_audit)", Int::class.java))
    }

    @Test
    fun `switched off or unbound the public side is empty and nothing is lost`() {
        publish(studio.saveDraft(id(create(FounderSubjectKind.PROFILE)), draft("en", "INTRO" to "Hello")))
        studio.setMark(places[0], SetFounderMarkRequestDto("FOUNDERS_PICK", true), "en")
        val bound = MotionProductOwnerProperties(userIds = listOf(FOUNDER.toString()))
        listOf(access(bound, FOUNDER, enabled = false), access(MotionProductOwnerProperties(), FOUNDER)).forEach {
            val closed = publicService(it, Clock.systemUTC())
            assertNull(closed.profile("en"))
            assertNull(closed.introduction("en"))
            assertTrue(closed.place(places[0], "en").isEmpty && closed.picks().isEmpty())
        }
        assertNotNull(public.profile("en"))
    }

    @Test
    fun `a score update reaches the card while the note stays the same`() {
        val place = places[0]
        publish(studio.saveDraft(id(create(FounderSubjectKind.PLACE_TAKE, place = place)), draft("en", "VERDICT" to "Unchanged")))
        val note = public.place(place, "en")
        // The rating workflow changes one score. Rolled back: the catalogue is shared by every test here.
        transactions.executeWithoutResult { status ->
            val before = scores.forEntities(listOf(place)).getValue(place).score
            val changed = if (before.wow >= 500) before.wow - 100 else before.wow + 100
            assertEquals(1, jdbc.update("UPDATE sight_score SET wow = ? WHERE geo_entity_id = ?", changed, place))
            assertEquals(before.copy(wow = changed), scores.forEntities(listOf(place)).getValue(place).score)
            assertEquals(note, public.place(place, "en"))
            status.setRollbackOnly()
        }
        // No founder table can hold a rating: the only numbers are positions, days and versions.
        val columns = jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name LIKE 'founder%'", String::class.java)
        assertFalse(columns.filterNotNull().any { Regex("score|rating|rank|star").containsMatchIn(it) })
        assertEquals("Unchanged", note.texts.single().body)
    }

    @Test
    fun `public pages and the application show the same score for every place`() {
        val inApp = scores.forEntities(catalogue.places.map { ExploreIdentity.sightId(it.slug) })
        assertTrue(ExploreIdentity.sightId("petra") in inApp, "a place rated under its UNESCO identity is covered")
        val onWeb = catalogue.places.filter { ExploreIdentity.sightId(it.slug) in inApp }.associate { it.slug to it.score }
        assertEquals(
            catalogue.places.mapNotNull { place -> inApp[ExploreIdentity.sightId(place.slug)]?.score?.let { place.slug to listOf(it.wow, it.uniqueness, it.significance, it.atmosphere, it.experience) } }.toMap(),
            onWeb.mapValues { (_, it) -> it?.let { s -> listOf(s.wow, s.uniqueness, s.significance, s.atmosphere, s.experience) } },
        )
    }

    @Test
    fun `erasing the account removes founder content and plans`() {
        collection("synthetic-two", places.take(2))
        studio.setMark(places[0], SetFounderMarkRequestDto("FOUNDERS_PICK", true), "en")
        // Rolled back: the local profile keeps using this account.
        transactions.executeWithoutResult { status ->
            archive.eraseAccount(FOUNDER)
            listOf("founder_subject", "founder_revision", "founder_revision_text", "founder_edition", "founder_edition_item", "founder_mark", "founder_audit")
                .forEach { assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM $it", Int::class.java), it) }
            status.setRollbackOnly()
        }
    }

    @Test
    fun `public pages show one attributed score and only published founder content`() {
        val slug = catalogue.places.first { it.score != null }.slug
        val place = ExploreIdentity.sightId(slug)
        val before = get("/places/$slug").body()
        assertEquals(1, "score-big".toRegex().findAll(before).count())
        assertEquals(1, "By Michał Kordas · Founder".toRegex().findAll(before).count())
        assertTrue("Autor oceny · Michał Kordas" in get("/pl/places/$slug").body())
        assertFalse("founder-take" in before)
        listOf("/michal", "/pl/michal", "/michal/stories/none", "/michal/other/none").forEach { assertEquals(404, get(it).statusCode(), it) }
        assertFalse("founder-band" in get("/").body())
        assertFalse("/michal" in get("/sitemap-founder-1.xml").body())

        studio.importStarter()
        assertEquals(404, get("/michal").statusCode(), "an imported draft is not public")
        val draft = studio.overview("en").subjects.single()
        publish(draft)
        studio.setMetric(SetFounderMetricRequestDto("COUNTRIES", true))
        visit(FOUNDER, places[0])
        val note = create(FounderSubjectKind.PLACE_TAKE, place = place)
        publish(studio.saveDraft(id(note), draft("en", "VERDICT" to "<script>alert(1)</script> worth it")))

        val home = get("/")
        assertTrue("I couldn’t find the travel app I wanted" in home.body() && "Countries visited: ${countries.visitedCount(FOUNDER)}" in home.body())
        assertTrue(home.body().indexOf("hero-ctas") < home.body().indexOf("founder-band"), "the product action stays first")
        assertEquals("no-cache", home.headers().firstValue("Cache-Control").get())
        val page = get("/places/$slug").body()
        assertTrue("&lt;script&gt;alert(1)" in page && "<script>alert(1)" !in page)
        assertEquals(1, "score-big".toRegex().findAll(page).count())
        assertEquals(scorePanel(before), scorePanel(page), "a note never changes the score")
        val polish = get("/pl/michal")
        assertEquals(200, polish.statusCode())
        assertTrue("lang=\"en\"" in polish.body() && "Założyciel Tripventory" in polish.body())
        assertFalse("Mieszkam w Krakowie" in polish.body(), "the Polish text is still a draft")
        assertFalse(FOUNDER.toString() in polish.body())
        assertTrue("/michal</loc>" in get("/sitemap-founder-1.xml").body())

        studio.withdraw(id(draft))
        studio.withdraw(id(note))
        assertEquals(404, get("/michal").statusCode())
        assertFalse("worth it" in get("/places/$slug").body() || "founder-band" in get("/").body())
        assertFalse("/michal" in get("/sitemap-founder-1.xml").body())
    }

    private fun scorePanel(page: String) = page.substringAfter("score-header").substringBefore("score-bars").replace(Regex("\\s+"), " ")

    private class Services(val studio: FounderStudioService, val public: FounderPublicService)

    /** The same services on a clock this test controls. */
    private fun fixed(): Services {
        val access = access(MotionProductOwnerProperties(userIds = listOf(FOUNDER.toString())), FOUNDER)
        val reader = publicService(access, clock)
        return Services(FounderStudioService(access, repository, reader, footprint), reader)
    }

    private fun publicService(access: FounderAccess, clock: Clock) =
        FounderPublicService(access, repository, footprint, entities, countries, catalogue, clock)

    private fun access(properties: MotionProductOwnerProperties, actor: UUID, enabled: Boolean = true) = FounderAccess(
        FounderProperties(enabled), MotionProductOwnerAuthorizer(properties),
        object : MotionEditorialActorProvider { override fun requireActor() = MotionAuthoringActor(userId = actor) }, properties,
    )

    private fun create(kind: FounderSubjectKind, place: UUID? = null) = studio.create(CreateFounderSubjectRequestDto(kind.name, place?.toString()))
    private fun id(subject: FounderSubjectDto) = UUID.fromString(subject.id)
    private fun working(subject: FounderSubjectDto, locale: String = "en") =
        subject.revisions.single { it.locale == locale && (it.state == "DRAFT" || it.state == "APPROVED") }
    private fun revision(subject: FounderSubjectDto) = UUID.fromString(working(subject).id)

    private fun publish(subject: FounderSubjectDto, locale: String = "en"): FounderSubjectDto {
        val draft = working(subject, locale)
        studio.approve(UUID.fromString(draft.id), FounderTransitionRequestDto(draft.rowVersion))
        return studio.publish(UUID.fromString(draft.id), FounderTransitionRequestDto(draft.rowVersion + 1))
    }

    private fun collection(slug: String, members: List<UUID>) {
        val subject = studio.create(CreateFounderSubjectRequestDto("COLLECTION", slug = slug))
        studio.saveStops(id(subject), SaveFounderStopsRequestDto(members.map { FounderStopInputDto(it.toString()) }))
        publish(studio.saveDraft(id(subject), draft("en", "TITLE" to "Synthetic collection")))
    }

    private fun draft(locale: String, vararg texts: Pair<String, String>, version: Long? = null, from: String? = null) =
        SaveFounderDraftRequestDto(locale, texts.map { FounderTextDto(it.first, it.second) }, version, from)

    private fun visit(user: UUID, place: UUID) {
        val activity = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activity, user)
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               VALUES (?, ?, ?, ?, 'EXACT_DAY', DATE '2024-05-11', DATE '2024-05-11', 'MANUAL_USER')""", UUID.randomUUID(), user, activity, place,
        )
    }

    private fun count(table: String, user: UUID) = jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, user)!!

    private fun get(path: String): HttpResponse<String> = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI("http://localhost:$port$path")).build(), HttpResponse.BodyHandlers.ofString())

    private class MutableClock(var now: Instant) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    companion object {
        private val FOUNDER: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_founder_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.demo-data.enabled") { "false" }
            registry.add("tripventory.local.user-id") { FOUNDER.toString() }
            registry.add("tripventory.motion.product-owner.user-ids[0]") { FOUNDER.toString() }
        }
    }
}
