package io.tripventory.connect.api

import io.tripventory.connect.application.McpServerService
import io.tripventory.connect.domain.JsonRpcError
import io.tripventory.connect.domain.JsonRpcResponse
import io.tripventory.connect.security.ConnectAuthenticationToken
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue

/**
 * Stateless remote MCP endpoint implementing the Streamable HTTP transport (`2025-11-25`).
 * Authentication is enforced strictly by [io.tripventory.connect.security.ConnectBearerAuthenticationFilter].
 */
@RestController
class McpStreamableHttpController(
    private val mcpServer: McpServerService,
    private val objectMapper: ObjectMapper
) {
    @PostMapping(
        "/mcp",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE]
    )
    fun post(@RequestBody rawBody: String): ResponseEntity<Any> {
        val auth = SecurityContextHolder.getContext().authentication as? ConnectAuthenticationToken
            ?: return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(mapOf("error" to "unauthorized", "error_description" to "Connect bearer token required"))

        val payload: Map<String, Any?> = try {
            objectMapper.readValue(rawBody)
        } catch (_: Exception) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(JsonRpcResponse(id = null, error = JsonRpcError(JsonRpcError.PARSE_ERROR, "Malformed JSON-RPC payload")))
        }

        val response = mcpServer.dispatch(auth.connectPrincipal, payload)
            ?: return ResponseEntity.accepted().build()

        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(response)
    }

    /** Per MCP Streamable HTTP spec, stateless servers without standalone SSE return 405 on GET /mcp. */
    @GetMapping("/mcp")
    fun get(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
            .header(HttpHeaders.ALLOW, "POST, DELETE, OPTIONS")
            .build()

    @DeleteMapping("/mcp")
    fun delete(): ResponseEntity<Void> = ResponseEntity.noContent().build()
}
