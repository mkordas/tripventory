package io.tripventory.motion.api.tools

import io.tripventory.connect.domain.MCP_PROTOCOL_VERSION
import io.tripventory.motion.application.authoring.ApprovedAssetRegistry
import io.tripventory.motion.application.authoring.ApprovedClaimRegistry
import io.tripventory.motion.application.authoring.InMemoryMotionAuthoringDraftStore
import io.tripventory.motion.application.authoring.MotionAuthoringActor
import io.tripventory.motion.application.authoring.MotionExternalAuthoringService
import io.tripventory.motion.application.authoring.MotionProductOwnerAuthorizer
import io.tripventory.motion.application.authoring.MotionProductOwnerProperties
import io.tripventory.motion.application.authoring.MotionToolDelegations
import io.tripventory.motion.application.authoring.MotionToolDelegations.Companion.PATH
import io.tripventory.motion.application.catalogue.CanonicalPublicSubject
import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import io.tripventory.motion.application.catalogue.PublicFactApproval
import io.tripventory.motion.application.catalogue.PublicFactCanonicalLookup
import io.tripventory.motion.application.catalogue.PublicFactCatalogue
import io.tripventory.motion.application.catalogue.PublicFactVerification
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringOperation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class MotionToolsTransportTest {
    private val json = JsonMapper.builder().build()
    private val owner = MotionAuthoringActor(UUID.randomUUID(), "https://accounts.google.com", "SYNTH-owner-523")
    private val owners = MotionProductOwnerAuthorizer(
        MotionProductOwnerProperties(listOf(owner.userId.toString()), listOf("${owner.oidcIssuer}|${owner.oidcSubject}")),
    )
    private var now = Instant.parse("2026-12-12T12:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    }
    private val resource = URI("https://example.org$PATH")
    private val client = "TEST-client"
    private val tokens = MotionToolDelegations(owners, client, resource, clock)
    private val all = MotionAuthoringOperation.entries.toSet()
    private val grant = tokens.delegate(owner, client, resource.toString(), all, now.plusSeconds(600))
    private val records = PublicFactCatalogue.load().map {
        it.copy(
            verification = PublicFactVerification.VERIFIED, rightsApproved = true,
            rightsEvidenceUrl = "https://example.org/rights/approved",
            methodology = "Synthetic method", reviewReference = "SYNTH-523",
            approval = PublicFactApproval.EDITORIAL_APPROVED,
        )
    }
    private val service = MotionExternalAuthoringService(
        owners, MotionCatalogueFactResolver(
            records, PublicFactCanonicalLookup { row, _ -> CanonicalPublicSubject(row.subject, row.label) }, clock,
        ),
        ApprovedClaimRegistry { emptySet() }, ApprovedAssetRegistry { emptyMap() }, InMemoryMotionAuthoringDraftStore(), clock,
    )
    private val chain = MotionToolsConfiguration().motionToolsSecurity(tokens, service)

    private fun rpc(method: String, params: Map<String, Any> = emptyMap()) = json.writeValueAsString(
        mapOf("jsonrpc" to "2.0", "id" to 1, "method" to method, "params" to params),
    )

    private fun tool(name: String, args: Map<String, Any> = emptyMap()) =
        rpc("tools/call", mapOf("name" to name, "arguments" to args))

    private fun post(
        body: String,
        token: String? = grant.issue(body),
        configure: MockHttpServletRequest.() -> Unit = {},
    ): MockHttpServletResponse {
        val request = MockHttpServletRequest("POST", PATH).apply {
            scheme = "https"
            isSecure = true
            serverName = resource.host
            serverPort = 443
            contentType = "application/json"
            setContent(body.encodeToByteArray())
            addHeader("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
            if (token != null) addHeader("Authorization", "Bearer $token")
            configure()
        }
        val response = MockHttpServletResponse()
        assertTrue(chain.matches(request))
        chain.filters.single().doFilter(request, response) { _, _ -> error("Leaked into another security chain") }
        assertEquals("no-store", response.getHeader("Cache-Control"))
        val text = response.contentAsString
        assertFalse(text.contains(owner.userId.toString()) || text.contains("SYNTH-owner") || text.contains("tvm_"))
        if (response.status >= 400) assertTrue(text.isEmpty())
        return response
    }

    private fun reply(body: String, consent: MotionToolDelegations.Grant = grant): JsonNode {
        val response = post(body, consent.issue(body))
        assertEquals(200, response.status)
        return json.readTree(response.contentAsByteArray)
    }

    private fun call(name: String, args: Map<String, Any> = emptyMap(), denied: Boolean = false): JsonNode {
        val result = reply(tool(name, args)).path("result")
        assertEquals(denied, result.path("isError").asBoolean())
        assertEquals(result.path("structuredContent"), json.readTree(result.path("content").path(0).path("text").asString()))
        return result.path("structuredContent")
    }

    private fun script(revision: Int, claims: List<String> = emptyList()) = MotionCanonical.toCanonicalJson(
        MotionComposition(
            schemaVersion = MotionCompositionLimits.SCHEMA_VERSION,
            capabilityVersion = MotionCompositionLimits.CAPABILITY_VERSION,
            revision = revision, purpose = MotionPurpose.EDITORIAL_PUBLIC, format = MotionFormat.STORY_9_16,
            locale = "en", seed = 523, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "synthetic-story"),
            privacy = MotionPrivacyPolicy(showNames = true), claimRefs = claims,
            scenes = listOf("opening", "closing").map { id ->
                MotionCompositionScene(
                    id = id, frames = 420, nodes = listOf(
                        MotionNode(
                            id = "title_$id", placement = MotionPlacement(800, 120, 100, 120),
                            content = MotionNodeContent.Text(listOf(MotionTextSpan.Editorial("Synthetic story"))),
                        ),
                    ),
                )
            },
        ),
    )
    private fun create(document: String) = mapOf(
        "scriptJson" to document, "factSubjects" to emptyList<String>(), "topicRef" to "synthetic-story",
        "idempotencyKey" to "TEST-create-523",
    )

    @Test
    fun `fake client negotiates public tools and only produces unapproved drafts`() {
        val init = rpc("initialize", mapOf(
            "protocolVersion" to MCP_PROTOCOL_VERSION, "capabilities" to emptyMap<String, Any>(),
            "clientInfo" to mapOf("name" to "TEST", "version" to "1"),
        ))
        val started = post(init) { removeHeader("MCP-Protocol-Version") }
        assertEquals(MCP_PROTOCOL_VERSION, json.readTree(started.contentAsByteArray).at("/result/protocolVersion").asString())
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").status)
        val listed = reply(rpc("tools/list")).at("/result/tools").values()
        assertEquals(all.map { it.name }.toSet(), listed.map { it.path("name").asString() }.toSet())
        val caps = call("CAPABILITIES")
        assertFalse(caps.path("personalDataAllowed").asBoolean())
        assertFalse(caps.path("renderEnabled").asBoolean())
        val facts = call("QUERY_FACTS", mapOf("subjects" to listOf("set:benelux"), "locale" to "en"))
        assertEquals(1, facts.at("/snapshot/facts").size())
        assertTrue(facts.at("/attributions/0/inertDataOnly").asBoolean())
        val doc = script(1)
        val validation = call("VALIDATE_DRAFT", mapOf("scriptJson" to doc, "factSubjects" to emptyList<String>(), "locale" to "en"))
        assertTrue(validation.path("valid").asBoolean())
        val draft = call("CREATE_DRAFT", create(doc))
        assertEquals(draft, call("CREATE_DRAFT", create(doc)))
        assertEquals("UNAPPROVED_DRAFT", draft.path("approvalState").asString())
        val draftId = draft.path("draftId").asString()
        val edit = mapOf(
            "draftId" to draftId, "expectedRevision" to 1, "expectedScriptHash" to draft.path("scriptHash").asString(),
            "scriptJson" to script(2), "factSubjects" to emptyList<String>(),
        )
        assertEquals(2, call("REVISE_DRAFT", edit).path("revision").asInt())
        assertEquals("REVISION_CONFLICT", call("REVISE_DRAFT", edit, true).path("code").asString())
        val status = call("GET_STATUS", mapOf("draftId" to draftId))
        assertEquals(2, status.path("currentRevision").asInt())
        assertEquals("UNAPPROVED_DRAFT", status.path("approvalState").asString())
        assertFalse(status.path("renderAllowed").asBoolean() || status.path("publishAllowed").asBoolean())
    }

    @Test
    fun `disabled by default and isolated from Connect and normal sessions`() {
        AnnotationConfigApplicationContext(MotionToolsConfiguration::class.java).use {
            assertTrue(it.getBeansOfType(MotionToolDelegations::class.java).isEmpty())
        }
        assertFalse(chain.matches(MockHttpServletRequest("POST", "/mcp")))
        assertFalse(chain.matches(MockHttpServletRequest("POST", "/api/v1/motion/editorial/projects")))
        val body = rpc("tools/list")
        for (invalid in listOf(null, "tvc_at_TEST", "TEST-session", "tvm_TEST")) {
            assertEquals(401, post(body, invalid).status)
        }
        assertEquals(401, post(body) { addHeader("Authorization", "Bearer TEST") }.status)
        assertEquals(405, post(body) { method = "GET" }.status)
        assertEquals(403, post(body) { isSecure = false; scheme = "http" }.status)
        assertEquals(403, post(body) { serverName = "other.example.org" }.status)
        assertEquals(403, post(body) { queryString = "access_token=TEST" }.status)
        for (header in listOf("Origin", "Cookie", "Sec-Fetch-Site", "Mcp-Session-Id")) {
            assertEquals(403, post(body) { addHeader(header, "TEST") }.status)
        }
        assertEquals(415, post(body) { contentType = "text/plain" }.status)
        assertEquals(400, post(body) { addHeader("MCP-Protocol-Version", "TEST") }.status)
        assertEquals(413, post(body) { setContent(ByteArray(MotionToolDelegations.MAX_BYTES + 1)) }.status)
    }

    @Test
    fun `explicit configuration binds the isolated endpoint and accepts only its own grants`() {
        AnnotationConfigApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("TEST", mapOf(
                "tripventory.motion.mcp.enabled" to "true",
                "tripventory.motion.mcp.client-id" to client,
                "tripventory.motion.mcp.resource" to resource.toString(),
            )))
            context.beanFactory.registerSingleton("owners", owners)
            context.beanFactory.registerSingleton("clock", clock)
            context.beanFactory.registerSingleton("authoring", service)
            context.register(MotionToolsConfiguration::class.java)
            context.refresh()
            val separate = context.getBean(MotionToolDelegations::class.java)
            val body = rpc("ping")
            val local = separate.delegate(owner, client, resource.toString(), all, now.plusSeconds(60))
            val ticket = local.issue(body)
            assertEquals(401, post(body, ticket).status)
            assertEquals(owner, separate.redeem(ticket) { body }?.actor)
            val other = local.issue(body)
            assertEquals(null, separate.redeem(other) {
                local.revoke()
                body
            })
        }
    }

    @Test
    fun `owner issuer client resource consent and operation scopes are independent checks`() {
        val expires = now.plusSeconds(300)
        val audience = resource.toString()
        for (actor in listOf(owner.copy(userId = UUID.randomUUID()), owner.copy(oidcIssuer = "https://example.org"),
            owner.copy(oidcSubject = null), owner.copy(oidcSubject = "SYNTH-owner-523 "))) {
            assertThrows(IllegalArgumentException::class.java) { tokens.delegate(actor, client, audience, all, expires) }
        }
        assertThrows(IllegalArgumentException::class.java) { tokens.delegate(owner, "other", audience, all, expires) }
        assertThrows(IllegalArgumentException::class.java) { tokens.delegate(owner, client, "https://example.org/mcp", all, expires) }
        assertThrows(IllegalArgumentException::class.java) { tokens.delegate(owner, client, audience, emptySet(), expires) }
        assertThrows(IllegalArgumentException::class.java) { tokens.delegate(owner, client, audience, all, now) }
        val scopes = mutableSetOf(MotionAuthoringOperation.CAPABILITIES)
        val limited = tokens.delegate(owner, client, audience, scopes, expires)
        scopes.addAll(all)
        assertEquals(1, reply(rpc("tools/list"), limited).at("/result/tools").size())
        assertEquals(1, reply(tool("CAPABILITIES"), limited).at("/result/structuredContent/allowedOperations").size())
        for (op in all - MotionAuthoringOperation.CAPABILITIES) {
            assertEquals(-32003, reply(tool(op.name), limited).at("/error/code").asInt())
        }
        val write = tokens.delegate(owner, client, audience, setOf(MotionAuthoringOperation.CREATE_DRAFT), expires)
        val withFacts = create(script(1)) + ("factSubjects" to listOf("set:benelux"))
        assertEquals(-32003, reply(tool("CREATE_DRAFT", withFacts), write).at("/error/code").asInt())
    }

    @Test
    fun `one use even on races or body substitution and revocation also covers issued tickets`() {
        val body = rpc("tools/list")
        val token = grant.issue(body)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val requests = List(2) { pool.submit<Int> { start.await(); post(body, token).status } }
            start.countDown()
            assertEquals(listOf(200, 401), requests.map { it.get() }.sorted())
        } finally {
            pool.shutdownNow()
        }
        val altered = grant.issue(body)
        assertEquals(401, post(tool("CAPABILITIES"), altered).status)
        assertEquals(401, post(body, altered).status)
        val expired = grant.issue(body)
        val expiredUnread = grant.issue(body)
        now = now.plusSeconds(60)
        assertEquals(401, post(body, expired).status)
        assertEquals(null, tokens.redeem(expiredUnread) { error("Expired ticket must not read the body") })
        val revoked = grant.issue(body)
        grant.revoke()
        assertEquals(401, post(body, revoked).status)
        assertThrows(IllegalStateException::class.java) { grant.issue(body) }
        val brief = tokens.delegate(owner, client, resource.toString(), all, now.plusSeconds(1))
        val outstanding = brief.issue(body)
        val inactiveUnread = brief.issue(body)
        now = now.plusSeconds(1)
        assertEquals(401, post(body, outstanding).status)
        assertEquals(null, tokens.redeem(inactiveUnread) { error("Expired grant must not read the body") })
    }

    @Test
    fun `closed protocol rejects injected authority executable inputs and private data without echoing them`() {
        val marker = "SYNTH-private"
        val body = tool("CAPABILITIES")
        for (invalid in listOf(
            "$body $body", "[$body]", """{"id":1,"id":2,"method":"tools/list","jsonrpc":"2.0"}""",
            rpc("resources/read", mapOf("uri" to "https://example.org/$marker")),
            tool("CAPABILITIES", mapOf("role" to "owner", "subject" to marker)),
            tool("CREATE_DRAFT", create(script(1)) + ("approve" to true)),
            tool("QUERY_FACTS", mapOf("subjects" to listOf("set:benelux", "set:benelux"), "locale" to "en")),
            tool("QUERY_FACTS", mapOf("subjects" to List(26) { "set:test$it" }, "locale" to "en")),
            tool("GET_STATUS", mapOf("draftId" to 123)), tool("RENDER"), tool("PUBLISH"),
            tool("APPROVE_CLAIM"), tool("EXEC", mapOf("code" to marker)), tool("TRAVEL_HISTORY"),
        )) {
            val result = reply(invalid)
            assertTrue(result.has("error"))
            assertFalse(result.toString().contains(marker))
        }
        val privateFacts = mapOf("subjects" to listOf("user:$marker"), "locale" to "en")
        assertEquals("PERSONAL_DATA_PROHIBITED", call("QUERY_FACTS", privateFacts, true).path("code").asString())
        val unapproved = create(script(1, listOf("claim-synthetic")))
        assertEquals("UNAPPROVED_CLAIM", call("CREATE_DRAFT", unapproved, true).path("code").asString())
        val unsafe = """{"url":"https://example.org/$marker","code":"<script>"}"""
        val failure = call("CREATE_DRAFT", create(unsafe), true)
        assertFalse(failure.toString().contains(marker))
        assertEquals("INVALID_SCRIPT", failure.path("code").asString())
    }
}
