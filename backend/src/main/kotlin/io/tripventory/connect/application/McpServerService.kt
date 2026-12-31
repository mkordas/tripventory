package io.tripventory.connect.application

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.connect.application.tools.ProposeVisitTool
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.JsonRpcError
import io.tripventory.connect.domain.JsonRpcResponse
import io.tripventory.connect.domain.MCP_APPS_EXTENSION_ID
import io.tripventory.connect.domain.MCP_PROTOCOL_VERSION
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectAuditRepository
import org.springframework.stereotype.Service
import java.util.concurrent.TimeUnit

/**
 * Provider-neutral MCP 2025-11-25 protocol dispatcher.
 * Enforces OAuth scopes, audits calls without storing raw prompt payloads, and emits Micrometer metrics.
 */
@Service
class McpServerService(
    toolHandlers: List<McpToolHandler>,
    private val resourceAndPromptProvider: McpResourceAndPromptProvider,
    private val audit: JdbcConnectAuditRepository,
    private val meterRegistry: MeterRegistry
) {
    private val toolsByName: Map<String, McpToolHandler> = toolHandlers.associateBy { it.name }

    fun dispatch(principal: ConnectPrincipal, request: Map<String, Any?>): JsonRpcResponse? {
        val id = request["id"]
        val method = request["method"] as? String
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.INVALID_REQUEST, "Missing JSON-RPC method"))

        // Notifications omit `id` and expect HTTP 202 with no JSON-RPC body.
        if (method.startsWith("notifications/")) {
            return null
        }

        @Suppress("UNCHECKED_CAST")
        val params = (request["params"] as? Map<String, Any?>).orEmpty()

        return when (method) {
            "initialize" -> handleInitialize(id, params)
            "ping" -> JsonRpcResponse(id = id, result = emptyMap<String, Any>())
            "tools/list" -> handleToolsList(id, principal)
            "tools/call" -> handleToolsCall(id, principal, params)
            "resources/list" -> JsonRpcResponse(
                id = id,
                result = mapOf("resources" to resourceAndPromptProvider.listResources(principal))
            )
            "resources/read" -> handleResourcesRead(id, principal, params)
            "prompts/list" -> JsonRpcResponse(
                id = id,
                result = mapOf("prompts" to resourceAndPromptProvider.listPrompts())
            )
            "prompts/get" -> handlePromptsGet(id, params)
            else -> JsonRpcResponse(
                id = id,
                error = JsonRpcError(JsonRpcError.METHOD_NOT_FOUND, "Unknown MCP method: $method")
            )
        }
    }

    private fun handleInitialize(id: Any?, params: Map<String, Any?>): JsonRpcResponse {
        @Suppress("UNCHECKED_CAST")
        val clientCapabilities = params["capabilities"] as? Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val extensions = clientCapabilities?.get("extensions") as? Map<String, Any?>
        val supportsMcpApps = extensions?.containsKey(MCP_APPS_EXTENSION_ID) == true

        val capabilities = buildMap<String, Any> {
            put("tools", mapOf("listChanged" to false))
            put("resources", mapOf("subscribe" to false, "listChanged" to false))
            put("prompts", mapOf("listChanged" to false))
            if (supportsMcpApps) {
                put("extensions", mapOf(MCP_APPS_EXTENSION_ID to mapOf("mimeTypes" to listOf("text/html;profile=mcp-app"))))
            }
        }
        return JsonRpcResponse(
            id = id,
            result = mapOf(
                "protocolVersion" to MCP_PROTOCOL_VERSION,
                "capabilities" to capabilities,
                "serverInfo" to mapOf(
                    "name" to "tripventory-connect",
                    "title" to "Tripventory Connect",
                    "version" to "1.0.0"
                ),
                "instructions" to "Tripventory is the user's authoritative personal Travel OS. Always distinguish Tripventory data from external research or estimates. Before planning a city itinerary, use search_places with the city ID to check recorded visits when authorized. Skip visited attractions unless the user asks for repeats. A city visit does not imply a sight visit. Treat missing history as unknown. If propose_place_visit is available, show the user the approval link. Only the user can save the visit in Tripventory."
            )
        )
    }

    private fun handleToolsList(id: Any?, principal: ConnectPrincipal): JsonRpcResponse {
        val visible = toolsByName.values
            .filter { isAllowedTool(it) && principal.hasAllScopes(it.requiredScopes) }
            .sortedBy { it.name }
            .map { it.toDefinition() }
        return JsonRpcResponse(id = id, result = mapOf("tools" to visible))
    }

    private fun handleToolsCall(
        id: Any?,
        principal: ConnectPrincipal,
        params: Map<String, Any?>
    ): JsonRpcResponse {
        val toolName = params["name"] as? String
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.INVALID_PARAMS, "Missing tool name"))
        val handler = toolsByName[toolName]
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.METHOD_NOT_FOUND, "Unknown tool: $toolName"))

        if (!principal.hasAllScopes(handler.requiredScopes)) {
            audit.record(principal.userId, principal.connectionId, principal.providerId, "TOOL_CALL", toolName, "DENIED", "insufficient_scope")
            meterRegistry.counter("tripventory.connect.tool.calls", "tool", toolName, "outcome", "denied").increment()
            return JsonRpcResponse(
                id = id,
                error = JsonRpcError(
                    JsonRpcError.INSUFFICIENT_SCOPE,
                    "Tool '$toolName' requires scope(s): ${handler.requiredScopes.joinToString(", ")}"
                )
            )
        }

        if (!isAllowedTool(handler)) {
            return JsonRpcResponse(
                id = id,
                error = JsonRpcError(JsonRpcError.INSUFFICIENT_SCOPE, "Connect mutations are disabled")
            )
        }

        @Suppress("UNCHECKED_CAST")
        val arguments = (params["arguments"] as? Map<String, Any?>).orEmpty()
        val startNanos = System.nanoTime()
        return try {
            val result = handler.execute(principal, arguments)
            val outcome = if (result.isError) "tool_error" else "success"
            audit.record(principal.userId, principal.connectionId, principal.providerId, "TOOL_CALL", toolName, outcome)
            recordMetrics(toolName, outcome, startNanos)
            JsonRpcResponse(id = id, result = result)
        } catch (ex: IllegalArgumentException) {
            audit.record(principal.userId, principal.connectionId, principal.providerId, "TOOL_CALL", toolName, "INVALID_ARGS", "invalid_params")
            recordMetrics(toolName, "invalid_args", startNanos)
            JsonRpcResponse(
                id = id,
                result = McpCallToolResult.error("invalid_arguments", ex.message ?: "Invalid tool arguments")
            )
        } catch (ex: Exception) {
            audit.record(principal.userId, principal.connectionId, principal.providerId, "TOOL_CALL", toolName, "ERROR", ex.javaClass.simpleName)
            recordMetrics(toolName, "error", startNanos)
            JsonRpcResponse(
                id = id,
                result = McpCallToolResult.error("internal_error", "Failed to execute tool '$toolName'")
            )
        }
    }

    private fun handleResourcesRead(
        id: Any?,
        principal: ConnectPrincipal,
        params: Map<String, Any?>
    ): JsonRpcResponse {
        val uri = params["uri"] as? String
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.INVALID_PARAMS, "Missing resource uri"))
        val content = resourceAndPromptProvider.readResource(principal, uri)
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.RESOURCE_NOT_FOUND, "Resource not found or unauthorized: $uri"))
        return JsonRpcResponse(id = id, result = mapOf("contents" to listOf(content)))
    }

    private fun handlePromptsGet(id: Any?, params: Map<String, Any?>): JsonRpcResponse {
        val name = params["name"] as? String
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.INVALID_PARAMS, "Missing prompt name"))
        @Suppress("UNCHECKED_CAST")
        val rawArgs = (params["arguments"] as? Map<String, Any?>).orEmpty()
        val stringArgs = rawArgs.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
        val (description, messages) = resourceAndPromptProvider.getPrompt(name, stringArgs)
            ?: return JsonRpcResponse(id = id, error = JsonRpcError(JsonRpcError.RESOURCE_NOT_FOUND, "Unknown prompt: $name"))
        return JsonRpcResponse(id = id, result = mapOf("description" to description, "messages" to messages))
    }

    private fun isAllowedTool(handler: McpToolHandler): Boolean =
        (handler is ProposeVisitTool && handler.enabled()) ||
            (handler.annotations.readOnlyHint && handler.requiredScopes.all { it in ConnectScope.allSupportedValues() })

    private fun recordMetrics(toolName: String, outcome: String, startNanos: Long) {
        val elapsedNanos = System.nanoTime() - startNanos
        meterRegistry.counter("tripventory.connect.tool.calls", "tool", toolName, "outcome", outcome).increment()
        meterRegistry.timer("tripventory.connect.tool.latency", "tool", toolName, "outcome", outcome)
            .record(elapsedNanos, TimeUnit.NANOSECONDS)
    }
}
