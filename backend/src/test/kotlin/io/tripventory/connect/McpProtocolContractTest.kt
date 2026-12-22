package io.tripventory.connect

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.connect.application.ConnectUiResourceLoader
import io.tripventory.connect.application.McpArgs
import io.tripventory.connect.application.McpResourceAndPromptProvider
import io.tripventory.connect.application.McpServerService
import io.tripventory.connect.application.McpToolHandler
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.JsonRpcError
import io.tripventory.connect.domain.MCP_APPS_EXTENSION_ID
import io.tripventory.connect.domain.MCP_APP_MIME_TYPE
import io.tripventory.connect.domain.MCP_PROTOCOL_VERSION
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectAuditRepository
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.dashboard.application.DashboardSummaryService
import org.mockito.Mockito.mock
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpProtocolContractTest {

    private val audit = mock(JdbcConnectAuditRepository::class.java)
    private val uiLoader = ConnectUiResourceLoader()
    private val resourceProvider = McpResourceAndPromptProvider(
        uiLoader = uiLoader,
        dashboardSummary = mock(DashboardSummaryService::class.java),
        countryCatalog = mock(CountryCatalogService::class.java),
        objectMapper = jacksonObjectMapper()
    )

    private val profileTool = object : McpToolHandler {
        override val name = "get_profile"
        override val title = "Get Profile"
        override val description = "Returns opaque profile."
        override val requiredScopes = setOf("profile:read")
        override val inputSchema = mapOf("type" to "object", "properties" to emptyMap<String, Any>())
        override val extraMeta = mapOf("openai/profile" to true)
        override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult =
            McpCallToolResult.success("""{"id":"prf_${principal.userId}"}""", mapOf("id" to "prf_${principal.userId}"))
    }

    private val writeTool = object : McpToolHandler {
        override val name = "confirm_flight_import"
        override val title = "Confirm Flight Import"
        override val description = "Commits flights."
        override val requiredScopes = setOf("flights:write")
        override val inputSchema = mapOf("type" to "object", "properties" to emptyMap<String, Any>())
        override val uiResourceUri = "ui://tripventory/import-preview"
        override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult =
            McpCallToolResult.success("ok")
    }

    private val server = McpServerService(
        toolHandlers = listOf(profileTool, writeTool),
        resourceAndPromptProvider = resourceProvider,
        audit = audit,
        meterRegistry = SimpleMeterRegistry()
    )

    private val readOnlyPrincipal = ConnectPrincipal(
        userId = UUID.randomUUID(),
        connectionId = UUID.randomUUID(),
        clientId = "tvc_cl_test",
        providerId = "chatgpt",
        audience = "https://api.tripventory.app/mcp",
        scopes = setOf("profile:read", "travel:read")
    )

    @Test
    fun `initialize negotiates MCP protocol version and MCP Apps UI extension`() {
        val res = server.dispatch(
            readOnlyPrincipal,
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 1,
                "method" to "initialize",
                "params" to mapOf(
                    "capabilities" to mapOf("extensions" to mapOf(MCP_APPS_EXTENSION_ID to emptyMap<String, Any>()))
                )
            )
        )
        assertNotNull(res)
        assertNull(res.error)
        @Suppress("UNCHECKED_CAST")
        val body = res.result as Map<String, Any>
        assertEquals(MCP_PROTOCOL_VERSION, body["protocolVersion"])
        @Suppress("UNCHECKED_CAST")
        val caps = body["capabilities"] as Map<String, Any>
        @Suppress("UNCHECKED_CAST")
        val exts = caps["extensions"] as Map<String, Any>
        assertTrue(exts.containsKey(MCP_APPS_EXTENSION_ID))
    }

    @Test
    fun `notifications return null for HTTP 202`() {
        val res = server.dispatch(readOnlyPrincipal, mapOf("jsonrpc" to "2.0", "method" to "notifications/initialized"))
        assertNull(res)
    }

    @Test
    fun `tools list filters by OAuth scope and exposes openai profile metadata`() {
        val res = server.dispatch(readOnlyPrincipal, mapOf("jsonrpc" to "2.0", "id" to 2, "method" to "tools/list"))
        assertNotNull(res)
        @Suppress("UNCHECKED_CAST")
        val tools = (res.result as Map<String, Any>)["tools"] as List<io.tripventory.connect.domain.McpToolDefinition>
        assertEquals(1, tools.size)
        assertEquals("get_profile", tools.first().name)
        assertEquals(true, tools.first()._meta?.get("openai/profile"))
    }

    @Test
    fun `tools call denies missing scope with INSUFFICIENT_SCOPE error`() {
        val res = server.dispatch(
            readOnlyPrincipal,
            mapOf("jsonrpc" to "2.0", "id" to 3, "method" to "tools/call", "params" to mapOf("name" to "confirm_flight_import"))
        )
        assertNotNull(res)
        assertEquals(JsonRpcError.INSUFFICIENT_SCOPE, res.error?.code)
    }

    @Test
    fun `previously issued write scope cannot enable a disabled mutation`() {
        val legacy = readOnlyPrincipal.copy(scopes = readOnlyPrincipal.scopes + "flights:write")
        val res = server.dispatch(
            legacy,
            mapOf("jsonrpc" to "2.0", "id" to 3, "method" to "tools/call", "params" to mapOf("name" to "confirm_flight_import"))
        )
        assertEquals(JsonRpcError.INSUFFICIENT_SCOPE, res?.error?.code)
        assertEquals("Connect mutations are disabled", res?.error?.message)
    }

    @Test
    fun `resources read serves all 5 MCP Apps HTML views with correct MIME type`() {
        listOf(
            "ui://tripventory/travel-overview",
            "ui://tripventory/flight-log",
            "ui://tripventory/recommendations",
            "ui://tripventory/import-preview",
            "ui://tripventory/achievements-wrapped"
        ).forEach { uri ->
            val res = server.dispatch(
                readOnlyPrincipal,
                mapOf("jsonrpc" to "2.0", "id" to 4, "method" to "resources/read", "params" to mapOf("uri" to uri))
            )
            assertNotNull(res)
            assertNull(res.error)
            @Suppress("UNCHECKED_CAST")
            val contents = (res.result as Map<String, Any>)["contents"] as List<io.tripventory.connect.domain.McpResourceContent>
            assertEquals(1, contents.size)
            assertEquals(MCP_APP_MIME_TYPE, contents.first().mimeType)
            assertTrue(contents.first().text.contains("<!doctype html>"))
            assertTrue(contents.first().text.contains("ui/notifications/tool-result"))
        }
    }

    @Test
    fun `prompts list exposes the four supported travel workflows and get applies arguments`() {
        val listRes = server.dispatch(readOnlyPrincipal, mapOf("jsonrpc" to "2.0", "id" to 5, "method" to "prompts/list"))
        assertNotNull(listRes)
        @Suppress("UNCHECKED_CAST")
        val prompts = (listRes.result as Map<String, Any>)["prompts"] as List<io.tripventory.connect.domain.McpPromptDescriptor>
        assertEquals(
            listOf(
                "weekend_getaway_planner",
                "aviation_aircraft_analysis",
                "annual_travel_wrapped",
                "achievement_completion_hunter"
            ),
            prompts.map { it.name }
        )

        val getRes = server.dispatch(
            readOnlyPrincipal,
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 6,
                "method" to "prompts/get",
                "params" to mapOf("name" to "aviation_aircraft_analysis", "arguments" to mapOf("aircraft" to "Boeing 747"))
            )
        )
        assertNotNull(getRes)
        assertNull(getRes.error)
        assertTrue(getRes.result.toString().contains("Boeing 747"))
    }

    @Test
    fun `McpArgs rejects oversized strings and out-of-range limits`() {
        assertFailsWith<IllegalArgumentException> {
            McpArgs.string(mapOf("q" to "a".repeat(300)), "q", maxLen = 256)
        }
        assertFailsWith<IllegalArgumentException> {
            McpArgs.limit(mapOf("limit" to 500), max = 50)
        }
    }
}
