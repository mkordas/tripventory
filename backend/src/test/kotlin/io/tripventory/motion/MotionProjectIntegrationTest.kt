package io.tripventory.motion

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.InvalidDocumentException
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.motion.application.MotionExportFactsService
import io.tripventory.motion.application.MotionProjectService
import io.tripventory.shared.api.MotionProjectRevisionDto
import io.tripventory.shared.api.MotionProjectsResponseDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionProjectManifest
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.story.MotionStoryPlanner
import io.tripventory.shared.domain.motion.story.StoryPlanRequest
import io.tripventory.shared.domain.motion.story.StoryPlanResult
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
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TV-513: private Motion projects against the real schema. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "tripventory.motion.projects.max-per-user=3",
        "tripventory.motion.projects.max-revisions=4",
        "tripventory.motion.projects.max-bytes-per-user=20000",
    ],
)
@ActiveProfiles("local")
class MotionProjectIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var projects: MotionProjectService
    @Autowired private lateinit var facts: MotionExportFactsService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var archive: PersonalArchiveService
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var mapper: ObjectMapper
    private val http: HttpClient = HttpClient.newHttpClient()
    private val local: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", local)
        jdbc.update("DELETE FROM motion_project WHERE user_id = ?", local)
    }

    @Test
    fun `project lifecycle over HTTP`() {
        val approval = facts.preview(local, 2021, "en")
        val request = UUID.randomUUID()
        val script = script(approval.flightFact(), seed = 1)
        val body = mapOf("requestId" to request, "script" to script, "approvedFactsHash" to approval.privacySnapshotHash)

        val checked = call("POST", "/validate", body - "requestId")
        assertEquals(200, checked.statusCode(), checked.body())
        assertTrue(mapper.readValue(checked.body(), MotionScriptValidationDto::class.java).valid)
        assertEquals(0, count("motion_project"), "validation saves nothing")

        val created = call("POST", "", body).also { assertEquals(201, it.statusCode(), it.body()) }.revision()
        assertEquals(MotionRevisionStatus.CURRENT, created.status)
        assertEquals(1, created.revision)
        assertEquals(created.projectId, call("POST", "", body).revision().projectId, "a retry returns the same project")
        assertEquals(1, count("motion_project"))

        val path = "/${created.projectId}"
        val second = mapOf("expectedRevision" to 1, "script" to script(approval.flightFact(), seed = 2), "approvedFactsHash" to approval.privacySnapshotHash)
        val revised = call("POST", "$path/revisions", second).also { assertEquals(201, it.statusCode(), it.body()) }.revision()
        assertEquals(2, revised.revision)
        assertEquals(2, call("POST", "$path/revisions", second).revision().currentRevision, "a retry adds no third revision")

        val old = call("GET", "$path/revisions/1").revision()
        assertEquals(MotionRevisionStatus.SUPERSEDED, old.status)
        assertNull(old.manifestHash)
        assertEquals(created.script, old.script, "revisions do not change")
        val expected = MotionProjectManifest.hash(
            revised.projectId, 2, revised.scriptHash, revised.factsHash, approval.privacySnapshotHash, approval.timeZonePolicy,
            approval.rulesVersion, approval.catalogueVersion, MotionFormat.STORY_9_16,
        )
        assertEquals(expected, call("GET", path).revision().manifestHash)

        val listed = mapper.readValue(call("GET", "").body(), MotionProjectsResponseDto::class.java).projects.single()
        assertEquals(listOf(2, 2021), listOf(listed.currentRevision, listed.year))
        assertEquals(404, call("GET", "$path/revisions/3").statusCode())
        assertEquals(204, call("DELETE", path).statusCode())
        listOf("GET" to path, "DELETE" to path, "GET" to "$path/revisions/1").forEach { (method, url) ->
            assertEquals(404, call(method, url).statusCode())
        }
        assertEquals(0, count("motion_project_revision"))
    }

    @Test
    fun `errors have stable codes and never repeat the script`() {
        val approval = facts.preview(local, 2021, "en")
        val hash = approval.privacySnapshotHash
        val good = script(approval.flightFact())
        fun create(script: Any?, approved: Any? = hash, request: Any? = UUID.randomUUID()) =
            call("POST", "", mapOf("requestId" to request, "script" to script, "approvedFactsHash" to approved))

        val invalid = create(counterScript("SYNTH_SECRET_PROMPT"))
        assertEquals(422, invalid.statusCode(), invalid.body())
        assertTrue(mapper.readTree(invalid.body()).at("/errors/0/code").stringValue().isNotEmpty())
        val raw = mapper.readTree(create(counterScript(null)).body())
        assertEquals("PRIVACY_VIOLATION", raw.at("/errors/0/code").stringValue())
        assertEquals("$.scenes[0].nodes[0].content", raw.at("/errors/0/path").stringValue())
        val wrongType = create(good.replace("\"STORY_9_16\"", "\"SYNTH_SECRET_PROMPT\""))
        assertEquals(422, wrongType.statusCode())
        val property = create(good.replaceFirst("{", "{\"SYNTH_SECRET_PROMPT\":1,"))
        val duplicate = call("POST", "/validate", mapOf("script" to """{"SYNTH_SECRET_PROMPT":1,"SYNTH_SECRET_PROMPT":2}""", "approvedFactsHash" to hash))
        assertEquals("$", mapper.readTree(property.body()).at("/errors/0/path").stringValue())
        assertEquals("DUPLICATE_KEY", mapper.readTree(duplicate.body()).at("/errors/0/code").stringValue())
        val requestId = create(good, request = "SYNTH_SECRET_PROMPT-a-b-c-d")
        assertEquals(listOf(422, 200, 400), listOf(property, duplicate, requestId).map { it.statusCode() })
        assertEquals(400, create(good, request = "1-1-1-1-1").statusCode())
        listOf(invalid, wrongType, property, duplicate, requestId).forEach { assertFalse("SYNTH_SECRET_PROMPT" in it.body(), it.body()) }
        assertEquals(422, create("x".repeat(300_000)).statusCode())
        assertEquals(422, create(script("f" + "0".repeat(20))).statusCode())

        val changed = create(good, "0".repeat(64))
        assertEquals(409, changed.statusCode())
        assertEquals("motion_facts_changed", mapper.readTree(changed.body()).at("/conflict").stringValue())
        listOf(create(good, "short"), create(null), create(good, hash, "not-a-uuid")).forEach { assertEquals(400, it.statusCode(), it.body()) }
        val polish = call("GET", "/${UUID.randomUUID()}", language = "pl")
        assertEquals(404, polish.statusCode())
        assertTrue(mapper.readTree(polish.body()).at("/detail").stringValue() != mapper.readTree(call("GET", "/${UUID.randomUUID()}").body()).at("/detail").stringValue())
        assertEquals(0, count("motion_project"))
    }

    @Test
    fun `another account cannot tell a foreign project from a missing one`() {
        val owner = user()
        val other = user()
        val mine = save(owner)
        val id = UUID.fromString(mine.projectId)
        val approval = facts.preview(other, 2021, "en")
        val attempts = listOf<(UUID) -> Unit>(
            { projects.read(other, it) },
            { projects.read(other, it, 1) },
            { projects.delete(other, it) },
            { projects.revise(other, it, 1, script(approval.flightFact(), seed = 9), approval.privacySnapshotHash) },
            { projects.revise(other, it, 7, "not json", "bad") },
        )
        attempts.forEach { attempt ->
            val foreign = assertFailsWith<NotFoundException> { attempt(id) }
            assertEquals(assertFailsWith<NotFoundException> { attempt(UUID.randomUUID()) }.message, foreign.message)
        }
        assertTrue(projects.list(other).projects.isEmpty())
        assertEquals(mine, projects.read(owner, id))

        // The approval belongs to one account even when the visible figures are the same.
        val ownerApproval = facts.preview(owner, 2021, "en")
        assertEquals(ownerApproval.snapshot, approval.snapshot)
        assertFailsWith<ConflictException> { projects.create(other, UUID.randomUUID(), script(approval.flightFact()), ownerApproval.privacySnapshotHash) }
    }

    @Test
    fun `changed travel data withdraws the manifest and leaves the revision as it was`() {
        val owner = user()
        val before = save(owner)
        val id = UUID.fromString(before.projectId)
        addFlight(owner)
        val stale = projects.read(owner, id)
        assertEquals(MotionRevisionStatus.FACTS_CHANGED, stale.status)
        assertNull(stale.manifestHash)
        assertEquals(before.copy(status = stale.status, manifestHash = null), stale)
        val fact = facts.preview(owner, 2021, "en")
        assertEquals("motion_facts_changed", assertFailsWith<ConflictException> {
            projects.revise(owner, id, 1, script(fact.flightFact(), seed = 2), before.approvedFactsHash)
        }.kind)

        val refreshed = projects.revise(owner, id, 1, script(fact.flightFact()), fact.privacySnapshotHash)
        assertEquals(listOf(2, MotionRevisionStatus.CURRENT), listOf(refreshed.revision, refreshed.status))
        assertEquals(before.scriptHash, refreshed.scriptHash, "same script, newly approved facts")
        assertNotNull(refreshed.manifestHash)

        listOf("KRK", "FRA", "LH1363", "11:00", owner.toString()).forEach {
            val stored = jdbc.queryForObject(
                "SELECT string_agg(script_json || facts_json, '') FROM motion_project_revision WHERE project_id = ?", String::class.java, id,
            )!!
            assertFalse(it in stored, it)
        }
        jdbc.update("UPDATE motion_project_revision SET script_json = replace(script_json, '\"seed\":1', '\"seed\":5') WHERE project_id = ?", id)
        assertEquals(MotionRevisionStatus.RULES_CHANGED, projects.read(owner, id).status, "an altered script is never authorized")
    }

    @Test
    fun `pinned versions independently withdraw current manifest even with identical approved hash`() {
        val owner = user()
        val saved = save(owner)
        val id = UUID.fromString(saved.projectId)
        assertNotNull(saved.manifestHash)
        // Simulate records persisted under another server version without changing approved facts.
        jdbc.update("UPDATE motion_project_revision SET catalogue_version = ? WHERE project_id = ?", "catalogue-2099.01", id)
        val changedCatalogue = projects.read(owner, id)
        assertEquals(MotionRevisionStatus.FACTS_CHANGED, changedCatalogue.status)
        assertNull(changedCatalogue.manifestHash)
        assertEquals(saved.approvedFactsHash, changedCatalogue.approvedFactsHash)
        jdbc.update("UPDATE motion_project_revision SET catalogue_version = ?, rules_version = ? WHERE project_id = ?", saved.catalogueVersion, "wrapped-export-v0", id)
        assertEquals(MotionRevisionStatus.RULES_CHANGED, projects.read(owner, id).status)
        assertNull(projects.read(owner, id).manifestHash)
        jdbc.update("UPDATE motion_project_revision SET rules_version = ?, time_zone_policy = ? WHERE project_id = ?", saved.rulesVersion, "OLDER_POLICY", id)
        assertEquals(MotionRevisionStatus.RULES_CHANGED, projects.read(owner, id).status)
        assertNull(projects.read(owner, id).manifestHash)
        jdbc.update("UPDATE motion_project_revision SET time_zone_policy = ? WHERE project_id = ?", saved.timeZonePolicy, id)
        assertEquals(saved, projects.read(owner, id))
    }

    @Test
    fun `planned stories are saved and changed country rules withdraw the lifetime one`() {
        val owner = user()
        addFlight(owner)
        val year = facts.preview(owner, 2021, "pl")
        val annual = planned(year, StoryContext(StoryContextKind.YEAR, 2021))
        assertEquals(MotionRevisionStatus.CURRENT, projects.create(owner, UUID.randomUUID(), annual, year.privacySnapshotHash).status)

        val approval = facts.preview(owner, null, "pl")
        val script = planned(approval, StoryContext(StoryContextKind.LIFETIME))
        val request = UUID.randomUUID()
        val saved = projects.create(owner, request, script, approval.privacySnapshotHash)
        assertEquals(MotionRevisionStatus.CURRENT, saved.status)

        countries.updateIncludedCategories(owner, emptySet(), null, "pl")
        val replayed = projects.create(owner, request, script, approval.privacySnapshotHash)
        assertEquals(saved.copy(status = MotionRevisionStatus.FACTS_CHANGED, manifestHash = null), replayed, "a retry reports the change")
        assertFailsWith<ConflictException> { projects.create(owner, UUID.randomUUID(), script, approval.privacySnapshotHash) }
    }

    @Test
    fun `erasure during parallel saves leaves nothing behind`() {
        repeat(5) {
            val owner = user()
            val approval = facts.preview(owner, 2021, "en")
            val results = parallel(6) {
                if (it == 3) archive.eraseAccount(owner)
                else projects.create(owner, UUID.randomUUID(), script(approval.flightFact(), seed = it), approval.privacySnapshotHash)
            }
            assertTrue(results[3].isSuccess, "${results[3].exceptionOrNull()}")
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM motion_project WHERE user_id = ?", Int::class.java, owner))
        }
    }

    @Test
    fun `parallel saves keep one winner and one project`() {
        val owner = user()
        val approval = facts.preview(owner, 2021, "en")
        val request = UUID.randomUUID()
        val created = parallel(8) { projects.create(owner, request, script(approval.flightFact()), approval.privacySnapshotHash).projectId }
        val id = UUID.fromString(created.map { it.getOrThrow() }.distinct().single())

        val saves = parallel(8) { projects.revise(owner, id, 1, script(approval.flightFact(), seed = 10 + it), approval.privacySnapshotHash) }
        assertEquals(1, saves.count { it.isSuccess })
        saves.mapNotNull { it.exceptionOrNull() }.forEach { assertEquals("motion_revision_stale", (it as ConflictException).kind) }
        assertEquals(2, projects.read(owner, id).currentRevision)

        // Whatever the order, a deleted project stays deleted and no revision survives without it.
        parallel(6) {
            if (it == 3) projects.delete(owner, id)
            else projects.revise(owner, id, 2, script(approval.flightFact(), seed = 30 + it), approval.privacySnapshotHash)
        }
        assertFailsWith<NotFoundException> { projects.read(owner, id) }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM motion_project_revision WHERE project_id = ?", Int::class.java, id))
    }

    @Test
    fun `quotas count projects, revisions and stored bytes`() {
        val owner = user()
        val approval = facts.preview(owner, 2021, "en")
        fun kind(block: () -> Unit) = assertFailsWith<ConflictException> { block() }.kind
        val request = UUID.randomUUID()
        val first = projects.create(owner, request, script(approval.flightFact()), approval.privacySnapshotHash)
        assertEquals("motion_request_reused", kind { projects.create(owner, request, script(approval.flightFact(), seed = 2), approval.privacySnapshotHash) })
        val id = UUID.fromString(first.projectId)
        (1..3).forEach { projects.revise(owner, id, it, script(approval.flightFact(), seed = 10 + it), approval.privacySnapshotHash) }
        assertEquals("motion_quota_reached", kind { projects.revise(owner, id, 4, script(approval.flightFact(), seed = 20), approval.privacySnapshotHash) })
        assertEquals("motion_revision_stale", kind { projects.revise(owner, id, 9, script(approval.flightFact(), seed = 20), approval.privacySnapshotHash) })
        repeat(2) { save(owner) }
        assertEquals("motion_quota_reached", kind { save(owner) })
        projects.delete(owner, id)
        save(owner)

        val heavy = user()
        val large = facts.preview(heavy, 2021, "en")
        assertEquals("motion_quota_reached", kind {
            projects.create(heavy, UUID.randomUUID(), script(large.flightFact(), scenes = 120), large.privacySnapshotHash)
        })
        assertTrue(projects.list(heavy).projects.isEmpty())
    }

    @Test
    fun `archive round-trips every revision and erasure removes them`() {
        val owner = user()
        val other = user()
        val theirs = save(other)
        val saved = save(owner)
        val approval = facts.preview(owner, 2021, "en")
        projects.revise(owner, UUID.fromString(saved.projectId), 1, script(approval.flightFact(), seed = 2), approval.privacySnapshotHash)

        val exported = archive.exportArchive(owner)
        val project = exported.motionProjects.single()
        assertEquals(listOf(1, 2), project.revisions.map { it.revision })
        assertEquals(saved.script, project.revisions.first().script)
        val report = archive.validateArchiveJson(archive.exportArchiveJson(owner))
        assertTrue(report.valid && report.warnings.isEmpty(), "$report")
        assertEquals(1, report.summary?.motionProjects)
        assertTrue(archive.validateArchiveZip(archive.exportArchiveZip(owner)).valid)
        assertFalse("motionProjects" in archive.exportArchiveJson(user()), "older readers still accept an account without projects")

        val counts = archive.eraseAccount(owner).deletedCounts
        assertEquals(listOf(1, 2), listOf(counts["motion_project"], counts["motion_project_revision"]))
        assertFailsWith<NotFoundException> { projects.read(owner, UUID.fromString(saved.projectId)) }
        assertFailsWith<NotFoundException> { projects.create(owner, UUID.randomUUID(), saved.script, approval.privacySnapshotHash) }
        assertEquals(theirs, projects.read(other, UUID.fromString(theirs.projectId)))
    }

    @Test
    fun `the local test reset removes projects`() {
        repeat(2) {
            save(local)
            assertEquals(1, count("motion_project"))
            val reset = HttpRequest.newBuilder(URI.create("http://localhost:$port/__test/reset")).POST(HttpRequest.BodyPublishers.noBody()).build()
            assertEquals(204, http.send(reset, HttpResponse.BodyHandlers.discarding()).statusCode())
            assertEquals(0, count("motion_project"))
        }
    }

    private fun io.tripventory.motion.application.MotionExportFacts.flightFact() = snapshot.facts.first().id

    private fun addFlight(owner: UUID) {
        flights.create(
            owner,
            ManualFlightCommand(
                UUID.randomUUID(), "LH1363", "KRK", "FRA", ManualFlightMoment("2021-01-04T11:00"), ManualFlightMoment("2021-01-04T13:00"),
                FlightStatus.COMPLETED,
            ),
        )
    }

    /** A story with at least one real beat, as the app's planner writes it. */
    private fun planned(approval: io.tripventory.motion.application.MotionExportFacts, context: StoryContext): String {
        val plan = (MotionStoryPlanner.plan(StoryPlanRequest(snapshot = approval.snapshot, context = context, seed = 1)) as StoryPlanResult.Planned).plan
        assertFalse(plan.fallback)
        return MotionCanonical.toCanonicalJson(plan.script)
    }

    private fun save(owner: UUID): MotionProjectRevisionDto {
        val approval = facts.preview(owner, 2021, "en")
        return projects.create(owner, UUID.randomUUID(), script(approval.flightFact()), approval.privacySnapshotHash)
    }

    private fun script(factId: String, seed: Int = 1, scenes: Int = 1): String {
        val nodes = (1..scenes.coerceAtMost(60)).joinToString(",") {
            """{"id":"node$it","placement":{"width":800,"height":200},"content":{"type":"TEXT","spans":[{"type":"FACT","factId":"$factId","kind":"COUNT"}]}}"""
        }
        val list = (1..((scenes + 59) / 60)).joinToString(",") { """{"id":"scene$it","frames":600,"nodes":[$nodes]}""" }
        return document(list, seed)
    }

    private fun counterScript(unit: String?): String = document(
        """{"id":"scene1","frames":600,"nodes":[{"id":"node1","placement":{"width":800,"height":200},"content":{"type":"COUNTER","value":{"amount":999,"startFrame":0,"durationFrames":60${unit?.let { ""","unit":"$it"""" }.orEmpty()}}}}]}""",
        1,
    )

    private fun document(scenes: String, seed: Int) =
        """{"schemaVersion":2,"capabilityVersion":"motion-composition-draft-2","revision":1,"purpose":"PERSONAL_PRIVATE","format":"STORY_9_16","locale":"en","seed":$seed,"context":{"kind":"YEAR","year":2021},"privacy":{},"scenes":[$scenes]}"""

    private fun <T> parallel(n: Int, action: (Int) -> T): List<Result<T>> {
        val pool = Executors.newFixedThreadPool(n)
        try {
            return (0 until n).map { i -> pool.submit(Callable { runCatching { action(i) } }) }.map { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun user(): UUID = UUID.randomUUID().also { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) }

    private fun count(table: String): Int = jdbc.queryForObject(
        if (table == "motion_project") "SELECT count(*) FROM motion_project WHERE user_id = ?"
        else "SELECT count(*) FROM motion_project_revision r JOIN motion_project p ON p.id = r.project_id WHERE p.user_id = ?",
        Int::class.java, local,
    )!!

    private fun HttpResponse<String>.revision(): MotionProjectRevisionDto {
        assertEquals("no-store", headers().firstValue("Cache-Control").orElse(""), body())
        return mapper.readValue(body(), MotionProjectRevisionDto::class.java)
    }

    private fun call(method: String, path: String, body: Any? = null, language: String = "en"): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/motion/projects$path"))
            .header("Content-Type", "application/json").header("Accept-Language", language)
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(it)) } ?: HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_motion_project_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
