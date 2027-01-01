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
import io.tripventory.founder.application.FounderEvidence
import io.tripventory.founder.application.FounderFactSource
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
abstract class FounderIntegrationTestBase {
    @LocalServerPort protected var port = 0
    @Autowired protected lateinit var jdbc: JdbcTemplate
    @Autowired protected lateinit var transactions: TransactionTemplate
    @Autowired protected lateinit var repository: JdbcFounderRepository
    @Autowired protected lateinit var footprint: UserFootprintService
    @Autowired protected lateinit var entities: UserFootprintRepository
    @Autowired protected lateinit var countries: CountryCatalogService
    @Autowired protected lateinit var catalogue: PublicCatalogueFacade
    @Autowired protected lateinit var explore: ExploreService
    @Autowired protected lateinit var traveller: FounderTravellerService
    @Autowired protected lateinit var studio: FounderStudioService
    @Autowired protected lateinit var public: FounderPublicService
    @Autowired protected lateinit var evidence: FounderEvidence
    @Autowired protected lateinit var archive: PersonalArchiveService
    @Autowired protected lateinit var editorial: EditorialCandidateScores
    internal val scores by lazy { JdbcPublishedSightScores(jdbc, editorial) }

    protected val clock = MutableClock(Instant.parse("2026-10-20T12:00:00Z"))
    protected val viewer: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")
    protected lateinit var places: List<UUID>

    @BeforeEach
    fun clean() {
        listOf("founder_subject", "founder_mark", "founder_fact_check", "founder_public_metric", "founder_audit", "travel_plan",
            "founder_pack_acceptance", "founder_viewer_preference", "place_want_operation", "place_want_revision", "place_want_episode", "visit_episode").forEach { jdbc.update("DELETE FROM $it") }
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT DO NOTHING", FOUNDER, viewer)
        places = jdbc.queryForList(
            """SELECT e.id FROM geo_entity e JOIN current_sight_score s ON s.geo_entity_id = e.id
               WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE' ORDER BY s.score_ordinal LIMIT 5""", UUID::class.java,
        ).filterNotNull()
    }

    class Services(val studio: FounderStudioService, val public: FounderPublicService)

    /** The same services on a clock this test controls. */
    protected fun fixed(): Services {
        val access = access(MotionProductOwnerProperties(userIds = listOf(FOUNDER.toString())), FOUNDER)
        val reader = publicService(access, clock)
        return Services(FounderStudioService(access, repository, reader, footprint, evidence, factSource), reader)
    }

    /** The same services for an account that is not the founder, invited as an editor when [editor] is set. */
    protected fun editorServices(editor: UUID?): Services {
        val properties = MotionProductOwnerProperties(userIds = listOf(FOUNDER.toString()))
        val access = FounderAccess(FounderProperties(true, listOfNotNull(editor?.toString())), MotionProductOwnerAuthorizer(properties),
            object : MotionEditorialActorProvider { override fun requireActor() = MotionAuthoringActor(userId = viewer) }, properties)
        val reader = publicService(access, Clock.systemUTC())
        return Services(FounderStudioService(access, repository, reader, footprint, evidence, factSource), reader)
    }

    /** Lets a test change what the catalogue says about a checked value. */
    protected var catalogueValue: String? = null
    private val factSource = FounderFactSource { _, _, _ -> catalogueValue }

    protected fun publicService(access: FounderAccess, clock: Clock) =
        FounderPublicService(access, repository, footprint, entities, countries, catalogue, evidence, factSource, clock)

    protected fun access(properties: MotionProductOwnerProperties, actor: UUID, enabled: Boolean = true) = FounderAccess(
        FounderProperties(enabled), MotionProductOwnerAuthorizer(properties),
        object : MotionEditorialActorProvider { override fun requireActor() = MotionAuthoringActor(userId = actor) }, properties,
    )

    protected fun create(kind: FounderSubjectKind, place: UUID? = null) = studio.create(CreateFounderSubjectRequestDto(kind.name, place?.toString()))
    protected fun id(subject: FounderSubjectDto) = UUID.fromString(subject.id)
    protected fun working(subject: FounderSubjectDto, locale: String = "en") =
        subject.revisions.single { it.locale == locale && (it.state == "DRAFT" || it.state == "APPROVED") }
    protected fun revision(subject: FounderSubjectDto) = UUID.fromString(working(subject).id)

    protected fun publish(subject: FounderSubjectDto, locale: String = "en"): FounderSubjectDto {
        val draft = working(subject, locale)
        val approved = if (draft.state == "APPROVED") draft else
            working(studio.approve(UUID.fromString(draft.id), FounderTransitionRequestDto(draft.rowVersion, expectedStopsVersion = draft.stopsVersion)), locale)
        return studio.publish(UUID.fromString(draft.id), FounderTransitionRequestDto(approved.rowVersion))
    }

    /** A journey with one stop per (place index, day). */
    protected fun stops(vararg stops: Pair<Int, Int>, version: String? = null) =
        SaveFounderStopsRequestDto(stops.map { (place, day) -> FounderStopInputDto(places[place].toString(), day) }, version)

    protected fun journey(slug: String, title: String, vararg stops: Pair<Int, Int>, locale: String = "en"): FounderSubjectDto {
        val subject = studio.create(CreateFounderSubjectRequestDto("JOURNEY", slug = slug, completedOn = "2026-05-10"))
        studio.saveStops(id(subject), stops(*stops))
        return publish(studio.saveDraft(id(subject), draft(locale, "TITLE" to title)), locale)
    }

    protected fun collection(slug: String, members: List<UUID>) {
        val subject = studio.create(CreateFounderSubjectRequestDto("COLLECTION", slug = slug))
        studio.saveStops(id(subject), SaveFounderStopsRequestDto(members.map { FounderStopInputDto(it.toString()) }))
        publish(studio.saveDraft(id(subject), draft("en", "TITLE" to "Synthetic collection")))
    }

    protected fun draft(locale: String, vararg texts: Pair<String, String>, version: Long? = null, from: String? = null) =
        SaveFounderDraftRequestDto(locale, texts.map { FounderTextDto(it.first, it.second, firsthand = false) }, version, from)

    protected fun visit(user: UUID, place: UUID, day: String = "2024-05-11", precision: String = "EXACT_DAY") {
        val activity = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activity, user)
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               VALUES (?, ?, ?, ?, ?, ?::date, ?::date, 'MANUAL_USER')""", UUID.randomUUID(), user, activity, place, precision, day, day,
        )
    }

    protected fun count(table: String, user: UUID) = jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, user)!!

    protected fun get(path: String): HttpResponse<String> = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI("http://localhost:$port$path")).build(), HttpResponse.BodyHandlers.ofString())

    protected class MutableClock(var now: Instant) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    companion object {
        val FOUNDER: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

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
