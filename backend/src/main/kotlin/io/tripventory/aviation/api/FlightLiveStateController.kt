package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightLiveStateCommand
import io.tripventory.aviation.application.FlightLiveStateService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.FlightLiveStateResponseDto
import io.tripventory.shared.livemoments.LiveFlightState
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * Owner-only live flight state endpoint (`POST /api/v1/flights/{id}/live-state`, TV-1060).
 *
 * Strictly enforces the coordinate-free, origin-free request schema: any unexpected property (including coordinates or
 * a client-supplied origin) is rejected with 400.
 */
@RestController
@RequestMapping("/api/v1/flights")
class FlightLiveStateController(
    private val currentUser: CurrentUserProvider,
    private val liveState: FlightLiveStateService,
) {
    @PostMapping("/{id}/live-state")
    fun recordLiveState(
        @PathVariable id: UUID,
        @RequestBody body: JsonNode,
    ): ResponseEntity<FlightLiveStateResponseDto> {
        val command = parseRequest(body)
        val result = liveState.record(currentUser.requireUserId(), id, command)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result)
    }

    private fun parseRequest(body: JsonNode): FlightLiveStateCommand {
        if (!body.isObject) {
            throw IllegalArgumentException("Request body must be a JSON object.")
        }
        val unknownFields = body.properties().map { it.key }.filterNot { it in ALLOWED_FIELDS }
        if (unknownFields.isNotEmpty()) {
            throw IllegalArgumentException("Live flight state requests accept only state, observedAt, clientMutationId and occurredAt.")
        }
        val rawState = requireText(body, "state")
        val state = LiveFlightState.entries.firstOrNull { it.name == rawState }
            ?: throw IllegalArgumentException("state must be DEPARTED or LANDED.")
        val observedAt = parseInstant(requireText(body, "observedAt"), "observedAt")
        val clientMutationId = parseUuid(requireText(body, "clientMutationId"), "clientMutationId")
        val occurredAt = optionalText(body, "occurredAt")?.let { parseInstant(it, "occurredAt") }
        if (occurredAt != null && state != LiveFlightState.LANDED) {
            throw IllegalArgumentException("occurredAt applies only to LANDED.")
        }
        return FlightLiveStateCommand(
            state = state,
            observedAt = observedAt,
            clientMutationId = clientMutationId,
            occurredAt = occurredAt,
        )
    }

    private fun requireText(body: JsonNode, field: String): String {
        val node = body.get(field)
        if (node == null || !node.isString) {
            throw IllegalArgumentException("$field is required.")
        }
        val raw = node.asString()
        if (raw.any { it.isISOControl() || it.category == CharCategory.FORMAT }) {
            throw IllegalArgumentException("$field contains invalid characters.")
        }
        val value = raw.trim()
        if (value.isEmpty()) {
            throw IllegalArgumentException("$field is required.")
        }
        return value
    }

    private fun optionalText(body: JsonNode, field: String): String? {
        val node = body.get(field) ?: return null
        if (node.isNull) return null
        if (!node.isString) {
            throw IllegalArgumentException("$field must be a string.")
        }
        val raw = node.asString()
        if (raw.any { it.isISOControl() || it.category == CharCategory.FORMAT }) {
            throw IllegalArgumentException("$field contains invalid characters.")
        }
        val value = raw.trim()
        if (value.isEmpty()) {
            throw IllegalArgumentException("$field must not be blank.")
        }
        return value
    }

    private fun parseUuid(raw: String, field: String): UUID = try {
        UUID.fromString(raw)
    } catch (_: IllegalArgumentException) {
        throw IllegalArgumentException("$field must be a valid UUID.")
    }

    private fun parseInstant(raw: String, field: String): Instant = try {
        Instant.parse(raw)
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("$field must be an ISO-8601 instant.")
    }

    private companion object {
        val ALLOWED_FIELDS = setOf("state", "observedAt", "clientMutationId", "occurredAt")
    }
}
