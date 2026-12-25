package io.tripventory.visits.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.HereNowResponseDto
import io.tripventory.visits.application.HereNowCommand
import io.tripventory.visits.application.HereNowService
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * Owner-only live "I'm here now" capture endpoint (`POST /api/v1/live/here-now`, TV-1060).
 *
 * Strictly enforces the coordinate-free, origin-free request schema: any unexpected property (including coordinates or
 * a client-supplied origin) is rejected with 400.
 */
@RestController
@RequestMapping("/api/v1/live")
class HereNowController(
    private val currentUser: CurrentUserProvider,
    private val hereNow: HereNowService,
) {
    @PostMapping("/here-now")
    fun hereNow(
        @RequestBody body: JsonNode,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): ResponseEntity<HereNowResponseDto> {
        val command = parseRequest(body)
        val result = hereNow.capture(currentUser.requireUserId(), command, acceptLanguage)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result)
    }

    private fun parseRequest(body: JsonNode): HereNowCommand {
        if (!body.isObject) {
            throw IllegalArgumentException("Request body must be a JSON object.")
        }
        val unknownFields = body.properties().map { it.key }.filterNot { it in ALLOWED_FIELDS }
        if (unknownFields.isNotEmpty()) {
            throw IllegalArgumentException("Live check-in requests accept only placeId, observedAt, deviceZone and clientMutationId.")
        }
        val placeId = parseUuid(requireText(body, "placeId"), "placeId")
        val observedAt = parseInstant(requireText(body, "observedAt"), "observedAt")
        val deviceZone = parseZone(requireText(body, "deviceZone"))
        val clientMutationId = parseUuid(requireText(body, "clientMutationId"), "clientMutationId")
        return HereNowCommand(
            placeId = placeId,
            observedAt = observedAt,
            deviceZone = deviceZone,
            clientMutationId = clientMutationId,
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

    private fun parseZone(raw: String): ZoneId {
        if (raw.length > MAX_ZONE_ID_LENGTH || raw.any { it.isISOControl() || it.category == CharCategory.FORMAT }) {
            throw IllegalArgumentException("deviceZone must be a valid IANA time zone.")
        }
        return try {
            ZoneId.of(raw)
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("deviceZone must be a valid IANA time zone.")
        }
    }

    private companion object {
        val ALLOWED_FIELDS = setOf("placeId", "observedAt", "deviceZone", "clientMutationId")
        const val MAX_ZONE_ID_LENGTH = 64
    }
}
