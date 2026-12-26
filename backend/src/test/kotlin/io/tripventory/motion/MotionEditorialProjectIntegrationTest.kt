package io.tripventory.motion

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ApiExceptionHandler
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.identity.OidcCurrentUserProvider
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.identity.application.GoogleIdTokenVerifier
import io.tripventory.identity.application.UserProfileService
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import io.tripventory.motion.api.MotionEditorialFactsResponseDto
import io.tripventory.motion.api.MotionEditorialProjectController
import io.tripventory.motion.api.MotionEditorialProjectRevisionDto
import io.tripventory.motion.api.MotionEditorialProjectsResponseDto
import io.tripventory.motion.application.MotionExportFactsService
import io.tripventory.motion.application.MotionProjectService
import io.tripventory.motion.application.authoring.ApprovedAssetRegistry
import io.tripventory.motion.application.authoring.ApprovedClaimRegistry
import io.tripventory.motion.application.authoring.MotionProductOwnerAuthorizer
import io.tripventory.motion.application.authoring.MotionProductOwnerProperties
import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import io.tripventory.motion.application.catalogue.PublicFactApproval
import io.tripventory.motion.application.catalogue.PublicFactCatalogue
import io.tripventory.motion.application.catalogue.PublicFactVerification
import io.tripventory.motion.application.editorial.MotionEditorialProjectService
import io.tripventory.motion.application.editorial.SpringMotionEditorialActorProvider
import io.tripventory.motion.infrastructure.jdbc.JdbcMotionEditorialProjectRepository
import io.tripventory.motion.infrastructure.jdbc.JdbcPublicFactCanonicalLookup
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionProjectManifest
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TV-1267: Server-side authorization, TV-516 public-fact boundary, immutable revision/approval
 * lifecycle, existence-oracle protection, and log-hygiene tests for editorial Motion projects.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
@ActiveProfiles("local")
class MotionEditorialProjectIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var repository: JdbcMotionEditorialProjectRepository
    @Autowired private lateinit var canonicalLookup: JdbcPublicFactCanonicalLookup
    @Autowired private lateinit var lock: UserTimelineLock
    @Autowired private lateinit var transactions: TransactionTemplate
    @Autowired private lateinit var mapper: ObjectMapper
    @Autowired private lateinit var clock: Clock
    @Autowired private lateinit var identities: OidcIdentityRepository
    @Autowired private lateinit var profiles: UserProfileService
    @Autowired private lateinit var personalProjects: MotionProjectService
    @Autowired private lateinit var personalFacts: MotionExportFactsService
    @Autowired private lateinit var archive: PersonalArchiveService

    private val http: HttpClient = HttpClient.newHttpClient()
    private val ownerId: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val ordinaryUserId: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val googleIssuer = "https://accounts.google.com"
    private val ownerSub = "google-sub-owner-synthetic-1267"
    private val ordinarySub = "google-sub-user-synthetic-1267"
    private val scriptCanary = "SYNTH_EDITORIAL_CANARY_8841"
    private val publicSubject = "set:tv1267_editorial"

    private lateinit var logAppender: ListAppender<ILoggingEvent>
    private lateinit var appLogger: Logger

    @BeforeEach
    fun setUp() {
        SecurityContextHolder.clearContext()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", ownerId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", ordinaryUserId)
        jdbc.update("DELETE FROM motion_project WHERE user_id IN (?, ?)", ownerId, ordinaryUserId)

        appLogger = LoggerFactory.getLogger("io.tripventory") as Logger
        logAppender = ListAppender<ILoggingEvent>().apply { start() }
        appLogger.addAppender(logAppender)
    }

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
        appLogger.detachAppender(logAppender)
        logAppender.stop()
    }

    @Test
    fun `every editorial route enforces anonymous, ordinary, forged-role, missing-config, and owner matrix without leaks or writes`() {
        val factResolver = seedPublicFactResolver()
        val configuredMvc = editorialMvc(
            properties = MotionProductOwnerProperties(
                userIds = listOf(ownerId.toString()),
                oidcIdentities = listOf("$googleIssuer|$ownerSub"),
            ),
            factResolver = factResolver,
        )
        val missingConfigMvc = editorialMvc(
            properties = MotionProductOwnerProperties(),
            factResolver = factResolver,
        )

        // Seed one editorial project as the verified product owner so read/edit/approve/delete have an existing target.
        asOwner()
        val preview = mapper.readValue(
            perform(configuredMvc, post("$BASE/facts"), mapOf("subjects" to listOf(publicSubject), "locale" to "en"))
                .also { assertEquals(200, it.response.status, it.response.contentAsString) }
                .response.contentAsString,
            MotionEditorialFactsResponseDto::class.java,
        )
        val publicFactId = preview.snapshot.at("/facts/0/id").stringValue()
        val validScript = editorialScript(topicRef = "synthetic-editorial-reel", factId = publicFactId, text = "Opening $scriptCanary")
        val created = mapper.readValue(
            perform(
                configuredMvc,
                post(BASE),
                mapOf(
                    "requestId" to UUID.randomUUID().toString(),
                    "topicRef" to "synthetic-editorial-reel",
                    "script" to validScript,
                    "factSubjects" to listOf(publicSubject),
                    "approvedFactsHash" to preview.approvedFactsHash,
                ),
            ).also { assertEquals(201, it.response.status, it.response.contentAsString) }
                .response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        val existingId = UUID.fromString(created.projectId)
        val missingId = UUID.randomUUID()
        val baselineCounts = tableCounts()
        assertEquals(Triple(1, 1, 0), baselineCounts)

        // Ordinary user edits their own profile name to try to gain an owner role; must have no effect.
        profiles.update(ordinaryUserId, "PRODUCT_OWNER")

        data class RouteCase(val name: String, val build: (Boolean) -> MockHttpServletRequestBuilder)
        val routes = listOf(
            RouteCase("list") { forged ->
                get(BASE).withForgedHeaders(forged)
            },
            RouteCase("facts") { forged ->
                jsonPost("$BASE/facts", mapOf("subjects" to listOf(publicSubject), "locale" to "en").withForgedRole(forged))
                    .withForgedHeaders(forged)
            },
            RouteCase("validate") { forged ->
                jsonPost(
                    "$BASE/validate",
                    mapOf("script" to validScript, "factSubjects" to listOf(publicSubject), "approvedFactsHash" to preview.approvedFactsHash)
                        .withForgedRole(forged),
                ).withForgedHeaders(forged)
            },
            RouteCase("create") { forged ->
                jsonPost(
                    BASE,
                    mapOf(
                        "requestId" to UUID.randomUUID().toString(),
                        "topicRef" to "synthetic-editorial-reel",
                        "script" to validScript,
                        "factSubjects" to listOf(publicSubject),
                        "approvedFactsHash" to preview.approvedFactsHash,
                    ).withForgedRole(forged),
                ).withForgedHeaders(forged)
            },
            RouteCase("read-existing") { forged ->
                get("$BASE/$existingId").withForgedHeaders(forged)
            },
            RouteCase("read-revision-existing") { forged ->
                get("$BASE/$existingId/revisions/1").withForgedHeaders(forged)
            },
            RouteCase("revise-existing") { forged ->
                jsonPost(
                    "$BASE/$existingId/revisions",
                    mapOf(
                        "expectedRevision" to 1,
                        "script" to editorialScript(topicRef = "synthetic-editorial-reel", factId = publicFactId, text = "Forged $scriptCanary", seed = 2),
                        "factSubjects" to listOf(publicSubject),
                        "approvedFactsHash" to preview.approvedFactsHash,
                    ).withForgedRole(forged),
                ).withForgedHeaders(forged)
            },
            RouteCase("approve-existing") { forged ->
                jsonPost(
                    "$BASE/$existingId/revisions/1/approve",
                    mapOf("expectedScriptHash" to created.scriptHash, "approvedFactsHash" to preview.approvedFactsHash)
                        .withForgedRole(forged),
                ).withForgedHeaders(forged)
            },
            RouteCase("delete-existing") { forged ->
                delete("$BASE/$existingId").withForgedHeaders(forged)
            },
        )

        // 1. Anonymous: 401 on every route, nothing written.
        SecurityContextHolder.clearContext()
        routes.forEach { route ->
            val res = configuredMvc.perform(route.build(false)).andReturn()
            assertEquals(401, res.response.status, "anonymous ${route.name}: ${res.response.contentAsString}")
        }
        assertEquals(baselineCounts, tableCounts(), "anonymous attempts must write nothing")

        // 2. Ordinary user: 403 on every route, nothing written.
        asOrdinaryUser()
        routes.forEach { route ->
            val res = configuredMvc.perform(route.build(false)).andReturn()
            assertEquals(403, res.response.status, "ordinary ${route.name}: ${res.response.contentAsString}")
            assertEquals("no-store", res.response.getHeader("Cache-Control"), "403 must be no-store for ${route.name}")
        }
        assertEquals(baselineCounts, tableCounts(), "ordinary user attempts must write nothing")

        // 2b. Denied read does not reveal whether a project exists.
        val deniedExisting = configuredMvc.perform(get("$BASE/$existingId")).andReturn()
        val deniedMissing = configuredMvc.perform(get("$BASE/$missingId")).andReturn()
        assertEquals(403, deniedExisting.response.status)
        assertEquals(403, deniedMissing.response.status)
        assertEquals(
            normalizedProblem(deniedExisting.response.contentAsString),
            normalizedProblem(deniedMissing.response.contentAsString),
            "denied read for existing vs missing project must be indistinguishable",
        )
        val deniedRevExisting = configuredMvc.perform(get("$BASE/$existingId/revisions/1")).andReturn()
        val deniedRevMissing = configuredMvc.perform(get("$BASE/$missingId/revisions/1")).andReturn()
        assertEquals(
            normalizedProblem(deniedRevExisting.response.contentAsString),
            normalizedProblem(deniedRevMissing.response.contentAsString),
        )

        // 3. Ordinary user with forged role fields, forged headers, and profile edit: 403 on every route, nothing written.
        routes.forEach { route ->
            val res = configuredMvc.perform(route.build(true)).andReturn()
            assertEquals(403, res.response.status, "forged-role ${route.name}: ${res.response.contentAsString}")
        }
        assertEquals(baselineCounts, tableCounts(), "forged-role attempts must write nothing")

        // 3b. Owner userId with wrong OIDC subject is also denied (both configured constraints must match).
        authenticate(ownerId, googleIssuer, "wrong-subject-synthetic")
        routes.forEach { route ->
            val res = configuredMvc.perform(route.build(true)).andReturn()
            assertEquals(403, res.response.status, "wrong-oidc-sub ${route.name}: ${res.response.contentAsString}")
        }
        assertEquals(baselineCounts, tableCounts())

        // 4. Missing owner configuration (default empty properties): 403 on every route even for the owner!
        asOwner()
        routes.forEach { route ->
            val res = missingConfigMvc.perform(route.build(true)).andReturn()
            assertEquals(403, res.response.status, "missing-config ${route.name}: ${res.response.contentAsString}")
        }
        assertEquals(baselineCounts, tableCounts(), "missing-config attempts must write nothing")

        // 4b. Live HTTP server with default application.yml (empty owner config) denies by default too.
        val liveGet = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port$BASE")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(403, liveGet.statusCode(), liveGet.body())

        // 5. Configured owner succeeds on every route and logs contain no script text.
        SecurityContextHolder.clearContext()
        assertEquals(401, configuredMvc.perform(get("$BASE/access")).andReturn().response.status)
        asOrdinaryUser()
        val ordinaryAccess = configuredMvc.perform(get("$BASE/access").withForgedHeaders(true)).andReturn()
        assertEquals(200, ordinaryAccess.response.status)
        assertEquals("false", ordinaryAccess.response.contentAsString.trim())
        assertTrue(ordinaryAccess.response.getHeader("Cache-Control").orEmpty().contains("no-store"))
        asOwner()
        val missingConfigAccess = missingConfigMvc.perform(get("$BASE/access")).andReturn()
        assertEquals(200, missingConfigAccess.response.status)
        assertEquals("false", missingConfigAccess.response.contentAsString.trim())
        val ownerAccess = configuredMvc.perform(get("$BASE/access")).andReturn()
        assertEquals(200, ownerAccess.response.status)
        assertEquals("true", ownerAccess.response.contentAsString.trim())
        assertTrue(ownerAccess.response.getHeader("Cache-Control").orEmpty().contains("no-store"))
        assertEquals(200, configuredMvc.perform(get(BASE)).andReturn().response.status)
        assertEquals(200, configuredMvc.perform(get("$BASE/$existingId")).andReturn().response.status)
        assertEquals(200, configuredMvc.perform(get("$BASE/$existingId/revisions/1")).andReturn().response.status)
        val approved = configuredMvc.perform(
            jsonPost("$BASE/$existingId/revisions/1/approve", mapOf("expectedScriptHash" to created.scriptHash, "approvedFactsHash" to preview.approvedFactsHash)),
        ).andReturn()
        assertEquals(200, approved.response.status, approved.response.contentAsString)
        val revised = configuredMvc.perform(
            jsonPost(
                "$BASE/$existingId/revisions",
                mapOf(
                    "expectedRevision" to 1,
                    "script" to editorialScript(topicRef = "synthetic-editorial-reel", factId = publicFactId, text = "Revised $scriptCanary", seed = 2),
                    "factSubjects" to listOf(publicSubject),
                    "approvedFactsHash" to preview.approvedFactsHash,
                ),
            ),
        ).andReturn()
        assertEquals(201, revised.response.status, revised.response.contentAsString)
        assertEquals(204, configuredMvc.perform(delete("$BASE/$existingId")).andReturn().response.status)
        assertEquals(Triple(0, 0, 0), tableCounts())

        assertNoScriptInLogs()
    }

    @Test
    fun `editing an approved revision requires new approval and preserves immutable revision history`() {
        val factResolver = seedPublicFactResolver()
        val mvc = editorialMvc(
            properties = MotionProductOwnerProperties(userIds = listOf(ownerId.toString())),
            factResolver = factResolver,
        )
        asOwner()

        val preview = mapper.readValue(
            perform(mvc, post("$BASE/facts"), mapOf("subjects" to listOf(publicSubject), "locale" to "en"))
                .also { assertEquals(200, it.response.status, it.response.contentAsString) }
                .response.contentAsString,
            MotionEditorialFactsResponseDto::class.java,
        )
        val publicFactId = preview.snapshot.at("/facts/0/id").stringValue()
        val script1 = editorialScript(topicRef = "synthetic-approval-flow", factId = publicFactId, text = "Draft one $scriptCanary", seed = 1)
        val requestId = UUID.randomUUID().toString()

        // Validate saves nothing.
        val validated = mapper.readValue(
            perform(mvc, post("$BASE/validate"), mapOf("script" to script1, "factSubjects" to listOf(publicSubject), "approvedFactsHash" to preview.approvedFactsHash))
                .also { assertEquals(200, it.response.status) }
                .response.contentAsString,
            MotionScriptValidationDto::class.java,
        )
        assertTrue(validated.valid)
        assertEquals(Triple(0, 0, 0), tableCounts())

        // Create revision 1: starts unapproved with no manifestHash.
        val createBody = mapOf(
            "requestId" to requestId,
            "topicRef" to "synthetic-approval-flow",
            "script" to script1,
            "factSubjects" to listOf(publicSubject),
            "approvedFactsHash" to preview.approvedFactsHash,
        )
        val rev1 = mapper.readValue(
            perform(mvc, post(BASE), createBody).also { assertEquals(201, it.response.status) }.response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertEquals(1, rev1.revision)
        assertEquals(MotionRevisionStatus.CURRENT, rev1.status)
        assertFalse(rev1.approved)
        assertNull(rev1.approvedAt)
        assertNull(rev1.manifestHash)

        // Idempotent retry returns the same project.
        val replayed = mapper.readValue(
            perform(mvc, post(BASE), createBody).also { assertEquals(201, it.response.status) }.response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertEquals(rev1.projectId, replayed.projectId)
        assertEquals(Triple(1, 1, 0), tableCounts())

        // List shows unapproved.
        val listedBefore = mapper.readValue(
            mvc.perform(get(BASE)).andReturn().response.contentAsString,
            MotionEditorialProjectsResponseDto::class.java,
        ).projects.single()
        assertFalse(listedBefore.approved)

        // Approve revision 1: now approved with exact manifestHash.
        val approvedRev1 = mapper.readValue(
            perform(
                mvc,
                post("$BASE/${rev1.projectId}/revisions/1/approve"),
                mapOf("expectedScriptHash" to rev1.scriptHash, "approvedFactsHash" to preview.approvedFactsHash),
            ).also { assertEquals(200, it.response.status, it.response.contentAsString) }
                .response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertTrue(approvedRev1.approved)
        assertNotNull(approvedRev1.approvedAt)
        val expectedManifest1 = MotionProjectManifest.hash(
            rev1.projectId, 1, rev1.scriptHash, rev1.factsHash, preview.approvedFactsHash,
            MotionEditorialProjectService.TIME_ZONE_POLICY, MotionEditorialProjectService.RULES_VERSION,
            rev1.catalogueVersion, MotionFormat.STORY_9_16,
        )
        assertEquals(expectedManifest1, approvedRev1.manifestHash)
        assertEquals(Triple(1, 1, 1), tableCounts())

        // Edit approved revision -> creates revision 2, which MUST be unapproved and carry NO manifestHash.
        val script2 = editorialScript(topicRef = "synthetic-approval-flow", factId = publicFactId, text = "Draft two $scriptCanary", seed = 2)
        val rev2 = mapper.readValue(
            perform(
                mvc,
                post("$BASE/${rev1.projectId}/revisions"),
                mapOf(
                    "expectedRevision" to 1,
                    "script" to script2,
                    "factSubjects" to listOf(publicSubject),
                    "approvedFactsHash" to preview.approvedFactsHash,
                ),
            ).also { assertEquals(201, it.response.status, it.response.contentAsString) }
                .response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertEquals(2, rev2.revision)
        assertEquals(2, rev2.currentRevision)
        assertEquals(MotionRevisionStatus.CURRENT, rev2.status)
        assertFalse(rev2.approved, "editing an approved revision must require new approval")
        assertNull(rev2.approvedAt)
        assertNull(rev2.manifestHash)

        // List now shows currentRevision = 2, approved = false.
        val listedAfterEdit = mapper.readValue(
            mvc.perform(get(BASE)).andReturn().response.contentAsString,
            MotionEditorialProjectsResponseDto::class.java,
        ).projects.single()
        assertEquals(2, listedAfterEdit.currentRevision)
        assertFalse(listedAfterEdit.approved)

        // Reading revision 1 shows SUPERSEDED, immutable historical approval preserved, no manifestHash.
        val oldRev1 = mapper.readValue(
            mvc.perform(get("$BASE/${rev1.projectId}/revisions/1")).andReturn().response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertEquals(MotionRevisionStatus.SUPERSEDED, oldRev1.status)
        assertTrue(oldRev1.approved)
        assertNull(oldRev1.manifestHash)
        assertEquals(rev1.script, oldRev1.script)

        // Re-approving superseded revision 1 is rejected with 409.
        val staleApprove = perform(
            mvc,
            post("$BASE/${rev1.projectId}/revisions/1/approve"),
            mapOf("expectedScriptHash" to rev1.scriptHash, "approvedFactsHash" to preview.approvedFactsHash),
        )
        assertEquals(409, staleApprove.response.status)

        // Approving revision 2 with revision 1's script hash is rejected with 409.
        val mismatchedApprove = perform(
            mvc,
            post("$BASE/${rev1.projectId}/revisions/2/approve"),
            mapOf("expectedScriptHash" to rev1.scriptHash, "approvedFactsHash" to preview.approvedFactsHash),
        )
        assertEquals(409, mismatchedApprove.response.status)

        // Approving revision 2 with its exact hash succeeds with a new manifestHash.
        val approvedRev2 = mapper.readValue(
            perform(
                mvc,
                post("$BASE/${rev1.projectId}/revisions/2/approve"),
                mapOf("expectedScriptHash" to rev2.scriptHash, "approvedFactsHash" to preview.approvedFactsHash),
            ).also { assertEquals(200, it.response.status) }.response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertTrue(approvedRev2.approved)
        assertNotNull(approvedRev2.manifestHash)
        assertNotEquals(approvedRev1.manifestHash, approvedRev2.manifestHash)
        assertEquals(Triple(1, 2, 2), tableCounts())

        assertNoScriptInLogs()
    }

    @Test
    fun `rejects personal or raw history references and isolates editorial projects from TV-513 personal projects and archive`() {
        val factResolver = seedPublicFactResolver()
        val mvc = editorialMvc(
            properties = MotionProductOwnerProperties(userIds = listOf(ownerId.toString())),
            factResolver = factResolver,
        )
        asOwner()

        val emptyFacts = mapper.readValue(
            perform(mvc, post("$BASE/facts"), mapOf("subjects" to emptyList<String>(), "locale" to "en"))
                .also { assertEquals(200, it.response.status) }
                .response.contentAsString,
            MotionEditorialFactsResponseDto::class.java,
        )

        // Personal subject prefixes are rejected on /facts and on create.
        for (personalSubject in listOf("user:123", "personal:wrapped", "flight:LH1363", "visit:1", "history:2025", "wrapped:2025", "private:x", "gps:1", "booking:ABC123")) {
            val res = perform(mvc, post("$BASE/facts"), mapOf("subjects" to listOf(personalSubject), "locale" to "en"))
            assertEquals(422, res.response.status, "subject $personalSubject should be rejected")
            assertEquals("PRIVACY_VIOLATION", mapper.readTree(res.response.contentAsString).at("/errors/0/code").stringValue())
        }

        // Personal purpose, YEAR context, showIdentifiers=true, personal Wrapped factId, personal topicRef, and non-inert text are all rejected.
        val personalApproval = personalFacts.preview(ownerId, 2021, "en")
        val personalFactId = personalApproval.snapshot.facts.first().id
        val badScripts = listOf(
            Triple("personal-purpose", "synthetic-bad-fact", """{"schemaVersion":2,"capabilityVersion":"motion-composition-draft-2","revision":1,"purpose":"PERSONAL_PRIVATE","format":"STORY_9_16","locale":"en","seed":1,"context":{"kind":"YEAR","year":2021},"privacy":{},"scenes":[{"id":"scene1","frames":600,"nodes":[{"id":"node1","placement":{"width":800,"height":200},"content":{"type":"TEXT","spans":[{"type":"FACT","factId":"$personalFactId","kind":"COUNT"}]}}]}]}"""),
            Triple("personal-fact-ref", "synthetic-bad-fact", editorialScript(topicRef = "synthetic-bad-fact", factId = personalFactId, factKind = "COUNT", text = "Leak $scriptCanary")),
            Triple("show-identifiers", "synthetic-id-leak", """{"schemaVersion":2,"capabilityVersion":"motion-composition-draft-2","revision":1,"purpose":"EDITORIAL_PUBLIC","format":"STORY_9_16","locale":"en","seed":1,"context":{"kind":"EDITORIAL_TOPIC","ref":"synthetic-id-leak"},"privacy":{"showIdentifiers":true},"scenes":[{"id":"scene1","frames":600,"nodes":[{"id":"node1","placement":{"width":800,"height":200},"content":{"type":"TEXT","spans":[{"type":"EDITORIAL","text":"$scriptCanary"}]}}]}]}"""),
            Triple("non-inert-html", "synthetic-html", editorialScript(topicRef = "synthetic-html", factId = null, text = "<script>$scriptCanary</script>")),
            Triple("non-inert-bidi", "synthetic-bidi", editorialScript(topicRef = "synthetic-bidi", factId = null, text = "Hello \u202E $scriptCanary")),
            Triple("unknown-property-canary", "synthetic-unknown", """{"$scriptCanary":1,"schemaVersion":2,"capabilityVersion":"motion-composition-draft-2","revision":1,"purpose":"EDITORIAL_PUBLIC","format":"STORY_9_16","locale":"en","seed":1,"context":{"kind":"EDITORIAL_TOPIC","ref":"synthetic-unknown"},"privacy":{},"scenes":[{"id":"scene1","frames":600,"nodes":[{"id":"node1","placement":{"width":800,"height":200},"content":{"type":"TEXT","spans":[{"type":"EDITORIAL","text":"ok"}]}}]}]}"""),
        )
        badScripts.forEach { (label, topicRef, badScript) ->
            val res = perform(
                mvc,
                post(BASE),
                mapOf(
                    "requestId" to UUID.randomUUID().toString(),
                    "topicRef" to topicRef,
                    "script" to badScript,
                    "factSubjects" to emptyList<String>(),
                    "approvedFactsHash" to emptyFacts.approvedFactsHash,
                ),
            )
            assertEquals(422, res.response.status, "$label: ${res.response.contentAsString}")
            assertFalse(scriptCanary in res.response.contentAsString, "$label leaked canary in error response")
        }
        val personalTopic = perform(
            mvc,
            post(BASE),
            mapOf(
                "requestId" to UUID.randomUUID().toString(),
                "topicRef" to "user:my-private-history",
                "script" to editorialScript(topicRef = "user:my-private-history", factId = null, text = "Private"),
                "factSubjects" to emptyList<String>(),
                "approvedFactsHash" to emptyFacts.approvedFactsHash,
            ),
        )
        assertEquals(422, personalTopic.response.status)
        assertEquals(Triple(0, 0, 0), tableCounts(), "no rejected editorial script may write anything")

        // Isolation: editorial projects are invisible to TV-513 personal endpoints & personal archive, and vice versa.
        val editorialCreated = mapper.readValue(
            perform(
                mvc,
                post(BASE),
                mapOf(
                    "requestId" to UUID.randomUUID().toString(),
                    "topicRef" to "synthetic-isolated-reel",
                    "script" to editorialScript(topicRef = "synthetic-isolated-reel", factId = null, text = "Public $scriptCanary"),
                    "factSubjects" to emptyList<String>(),
                    "approvedFactsHash" to emptyFacts.approvedFactsHash,
                ),
            ).also { assertEquals(201, it.response.status) }.response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        val editorialId = UUID.fromString(editorialCreated.projectId)

        val personalCreated = personalProjects.create(
            ownerId,
            UUID.randomUUID(),
            """{"schemaVersion":2,"capabilityVersion":"motion-composition-draft-2","revision":1,"purpose":"PERSONAL_PRIVATE","format":"STORY_9_16","locale":"en","seed":1,"context":{"kind":"YEAR","year":2021},"privacy":{},"scenes":[{"id":"scene1","frames":600,"nodes":[{"id":"node1","placement":{"width":800,"height":200},"content":{"type":"TEXT","spans":[{"type":"FACT","factId":"$personalFactId","kind":"COUNT"}]}}]}]}""",
            personalApproval.privacySnapshotHash,
        )
        val personalId = UUID.fromString(personalCreated.projectId)

        // Personal service sees only personal project, not editorial project.
        assertEquals(listOf(personalCreated.projectId), personalProjects.list(ownerId).projects.map { it.projectId })
        assertFailsWith<NotFoundException> { personalProjects.read(ownerId, editorialId) }
        assertFailsWith<NotFoundException> { personalProjects.delete(ownerId, editorialId) }

        // Editorial endpoint sees only editorial project, not personal project.
        val editorialList = mapper.readValue(
            mvc.perform(get(BASE)).andReturn().response.contentAsString,
            MotionEditorialProjectsResponseDto::class.java,
        )
        assertEquals(listOf(editorialCreated.projectId), editorialList.projects.map { it.projectId })
        assertEquals(404, mvc.perform(get("$BASE/$personalId")).andReturn().response.status)
        assertEquals(404, mvc.perform(delete("$BASE/$personalId")).andReturn().response.status)

        // Personal archive exports personal project only, never editorial projects.
        val exported = archive.exportArchive(ownerId)
        assertEquals(listOf(personalCreated.projectId), exported.motionProjects.map { it.projectId })

        assertNoScriptInLogs()
    }

    @Test
    fun `changed public attribution invalidates approval even when fact snapshot stays identical`() {
        val properties = MotionProductOwnerProperties(userIds = listOf(ownerId.toString()))
        val originalMvc = editorialMvc(properties, seedPublicFactResolver("Original credit"))
        asOwner()
        fun preview(mvc: MockMvc): MotionEditorialFactsResponseDto = mapper.readValue(
            perform(mvc, post("$BASE/facts"), mapOf("subjects" to listOf(publicSubject), "locale" to "en"))
                .also { assertEquals(200, it.response.status) }.response.contentAsString,
            MotionEditorialFactsResponseDto::class.java,
        )
        val original = preview(originalMvc)
        val topic = "synthetic-approval-rights"
        val script = editorialScript(topic, original.snapshot.at("/facts/0/id").stringValue(), "Public fact")
        val created = mapper.readValue(
            perform(originalMvc, post(BASE), mapOf(
                "requestId" to UUID.randomUUID().toString(), "topicRef" to topic, "script" to script,
                "factSubjects" to listOf(publicSubject), "approvedFactsHash" to original.approvedFactsHash,
            )).also { assertEquals(201, it.response.status) }.response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        val approvalPath = "$BASE/${created.projectId}/revisions/1/approve"
        val approvalBody = mapOf("expectedScriptHash" to created.scriptHash, "approvedFactsHash" to original.approvedFactsHash)
        val approved = mapper.readValue(
            perform(originalMvc, post(approvalPath), approvalBody)
                .also { assertEquals(200, it.response.status) }.response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertNotNull(approved.manifestHash)
        assertEquals(original.attributions, approved.attributions)

        val changedMvc = editorialMvc(properties, seedPublicFactResolver("Updated credit"))
        val changed = preview(changedMvc)
        assertEquals(original.factsHash, changed.factsHash)
        assertNotEquals(original.approvedFactsHash, changed.approvedFactsHash)
        val stale = mapper.readValue(
            changedMvc.perform(get("$BASE/${created.projectId}")).andReturn().response.contentAsString,
            MotionEditorialProjectRevisionDto::class.java,
        )
        assertEquals(MotionRevisionStatus.FACTS_CHANGED, stale.status)
        assertNull(stale.manifestHash)
        assertTrue(stale.attributions.isEmpty())
        assertEquals(409, perform(changedMvc, post(approvalPath), approvalBody).response.status)
        assertEquals(Triple(1, 1, 1), tableCounts())
    }

    private fun editorialMvc(
        properties: MotionProductOwnerProperties,
        factResolver: MotionCatalogueFactResolver,
    ): MockMvc {
        val verifier = GoogleIdTokenVerifier(
            JwtDecoder { throw JwtException("unused in session test") },
            googleIssuer,
            "synthetic-client-id",
        )
        val currentUser = OidcCurrentUserProvider(identities, verifier)
        val actorProvider = SpringMotionEditorialActorProvider(
            currentUser = currentUser,
            googleVerifier = StaticListableBeanFactory().getBeanProvider(GoogleIdTokenVerifier::class.java),
        )
        val service = MotionEditorialProjectService(
            ownerAuthorizer = MotionProductOwnerAuthorizer(properties),
            repository = repository,
            factResolver = factResolver,
            approvedClaims = ApprovedClaimRegistry { emptySet() },
            approvedAssets = ApprovedAssetRegistry { emptyMap() },
            lock = lock,
            transactions = transactions,
            json = mapper,
            clock = clock,
            catalogueVersion = "catalogue-2026.12",
        )
        return MockMvcBuilders.standaloneSetup(MotionEditorialProjectController(actorProvider, service))
            .setControllerAdvice(ApiExceptionHandler())
            .build()
    }

    private fun seedPublicFactResolver(credit: String = ""): MotionCatalogueFactResolver {
        val existingSet = jdbc.queryForList(
            "SELECT id FROM collection WHERE system_code = 'TV1267_EDITORIAL' AND collection_kind = 'SYSTEM_SET'",
            UUID::class.java,
        ).firstOrNull()
        if (existingSet == null) {
            val entityId = UUID.randomUUID()
            val setId = UUID.randomUUID()
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Synthetic Editorial Place')", entityId)
            jdbc.update(
                "INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key) VALUES (?, NULL, 'Synthetic Editorial Set', 'SYSTEM_SET', 'TV1267_EDITORIAL', 'test.tv1267')",
                setId,
            )
            jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), setId, entityId)
        }
        val approvedRecord = PublicFactCatalogue.load().first { it.subject == "set:benelux" }.copy(
            subject = publicSubject,
            n = 1,
            of = 1,
            asOf = LocalDate.now(clock),
            license = "CC0",
            credit = credit,
            sourceUrl = "https://example.org/tv1267-source",
            sourceName = "Synthetic Catalogue",
            approval = PublicFactApproval.EDITORIAL_APPROVED,
            verification = PublicFactVerification.VERIFIED,
            rightsEvidenceUrl = "https://example.org/tv1267-rights",
            methodology = "Synthetic test verification",
            reviewReference = "TV-1267-REVIEW",
            rightsApproved = true,
        )
        return MotionCatalogueFactResolver(listOf(approvedRecord), canonicalLookup, clock)
    }

    private fun editorialScript(
        topicRef: String,
        factId: String?,
        text: String,
        seed: Int = 1,
        factKind: String = "MEMBERSHIP",
    ): String {
        val factSpan = factId?.let { """,{"type":"FACT","factId":"$it","kind":"$factKind"}""" }.orEmpty()
        return """{"schemaVersion":2,"capabilityVersion":"motion-composition-draft-2","revision":1,"purpose":"EDITORIAL_PUBLIC","format":"STORY_9_16","locale":"en","seed":$seed,"context":{"kind":"EDITORIAL_TOPIC","ref":"$topicRef"},"privacy":{},"scenes":[{"id":"scene1","frames":600,"nodes":[{"id":"node1","placement":{"width":800,"height":200},"content":{"type":"TEXT","spans":[{"type":"EDITORIAL","text":"$text"}$factSpan]}}]}]}"""
    }

    private fun asOwner() = authenticate(ownerId, googleIssuer, ownerSub)
    private fun asOrdinaryUser() = authenticate(ordinaryUserId, googleIssuer, ordinarySub)

    private fun authenticate(userId: UUID, issuer: String, subject: String) {
        SecurityContextHolder.getContext().authentication = FirstPartySessionAuthenticationToken(
            AuthenticatedSessionPrincipal(
                userId = userId,
                sessionId = UUID.randomUUID(),
                oidcIssuer = issuer,
                oidcSubject = subject,
            ),
        )
    }

    private fun perform(mvc: MockMvc, builder: MockHttpServletRequestBuilder, body: Any): MvcResult =
        mvc.perform(
            builder.contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)),
        ).andReturn()

    private fun jsonPost(path: String, body: Any): MockHttpServletRequestBuilder =
        post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))

    private fun Map<String, Any?>.withForgedRole(forged: Boolean): Map<String, Any?> =
        if (!forged) this else this + mapOf(
            "role" to "PRODUCT_OWNER",
            "isOwner" to true,
            "isProductOwner" to true,
            "owner" to true,
            "admin" to true,
            "ownerId" to ownerId.toString(),
        )

    private fun MockHttpServletRequestBuilder.withForgedHeaders(forged: Boolean): MockHttpServletRequestBuilder =
        if (!forged) this else this
            .header("X-Role", "PRODUCT_OWNER")
            .header("X-Product-Owner", "true")
            .header("X-Owner-Id", ownerId.toString())
            .header("X-Forwarded-User", ownerId.toString())

    private fun normalizedProblem(rawJson: String): Map<String, String> {
        val node = mapper.readTree(rawJson)
        return mapOf(
            "status" to node.at("/status").intValue().toString(),
            "code" to node.at("/code").stringValue(),
            "title" to node.at("/title").stringValue(),
            "detail" to node.at("/detail").stringValue(),
            "reason" to node.at("/reason").stringValue(),
        )
    }

    private fun tableCounts(): Triple<Int, Int, Int> {
        val projects = jdbc.queryForObject(
            "SELECT count(*) FROM motion_project WHERE project_kind = 'EDITORIAL' AND user_id IN (?, ?)",
            Int::class.java, ownerId, ordinaryUserId,
        )!!
        val revisions = jdbc.queryForObject(
            """SELECT count(*) FROM motion_project_revision r
                 JOIN motion_project p ON p.id = r.project_id
                WHERE p.project_kind = 'EDITORIAL' AND p.user_id IN (?, ?)""",
            Int::class.java, ownerId, ordinaryUserId,
        )!!
        val approvals = jdbc.queryForObject(
            """SELECT count(*) FROM motion_editorial_revision_approval a
                 JOIN motion_project p ON p.id = a.project_id
                WHERE p.project_kind = 'EDITORIAL' AND p.user_id IN (?, ?)""",
            Int::class.java, ownerId, ordinaryUserId,
        )!!
        return Triple(projects, revisions, approvals)
    }

    private fun assertNoScriptInLogs() {
        val leaked = logAppender.list.filter { event ->
            scriptCanary in event.formattedMessage ||
                (event.throwableProxy?.message?.contains(scriptCanary) == true)
        }
        assertTrue(leaked.isEmpty(), "Logs must never contain script text, found: ${leaked.map { it.formattedMessage }}")
    }

    companion object {
        private const val BASE = "/api/v1/motion/editorial/projects"

        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_motion_editorial_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
