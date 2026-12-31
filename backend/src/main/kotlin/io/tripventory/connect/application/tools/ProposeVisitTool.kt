package io.tripventory.connect.application.tools

import io.tripventory.connect.application.ConnectConsentService
import io.tripventory.connect.application.McpArgs
import io.tripventory.connect.application.McpToolHandler
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.connect.domain.McpToolAnnotations
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

@Component
class ProposeVisitTool(private val consent: ConnectConsentService) : McpToolHandler {
    override val name = "propose_place_visit"
    override val title = "Request approval for a visit"
    override val description = "Only when asked to log a past visit, resolve the exact place with search_places and return the review link to the user. Omit unknown dates. Never open the link yourself. A proposal is not a saved visit."
    override val requiredScopes = setOf(ConnectScope.TRAVEL_READ.value, ConnectScope.VISIT_REQUEST.value)
    override val annotations = McpToolAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "geoEntityId" to mapOf("type" to "string", "format" to "uuid"),
            "date" to mapOf("type" to "string", "format" to "date")
        ),
        "required" to listOf("geoEntityId"),
        "additionalProperties" to false
    )

    fun enabled() = consent.enabled()

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        require(arguments.keys.all { it == "geoEntityId" || it == "date" })
        val id = UUID.fromString(McpArgs.requireString(arguments, "geoEntityId", maxLen = 36))
        val date = McpArgs.string(arguments, "date", maxLen = 10)?.let {
            requireNotNull(runCatching { LocalDate.parse(it) }.getOrNull()) { "Expected YYYY-MM-DD" }
        }
        val link = consent.propose(principal, id, date)
        return McpCallToolResult.success(
            "Pending approval. Review in Tripventory within 10 minutes: $link",
            mapOf("status" to "PENDING", "reviewUrl" to link)
        )
    }
}
