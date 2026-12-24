package io.tripventory.connect.application.tools

import io.tripventory.aviation.application.FlightTimelineService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.connect.application.ConfirmationVerification
import io.tripventory.connect.application.ConnectConfirmationService
import io.tripventory.connect.application.McpArgs
import io.tripventory.connect.application.McpToolHandler
import io.tripventory.connect.domain.ConnectDeepLinks
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.connect.domain.McpToolAnnotations
import io.tripventory.intelligence.application.TravelTextParsingService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.UUID

private fun parseOptionalDate(raw: String?, field: String): LocalDate? {
    if (raw.isNullOrBlank()) return null
    return try {
        LocalDate.parse(raw.trim())
    } catch (_: Exception) {
        throw IllegalArgumentException("Argument '$field' must be an ISO date (YYYY-MM-DD)")
    }
}

private fun parseTravelMode(raw: String?): TravelMode {
    if (raw.isNullOrBlank()) return TravelMode.CAR
    return TravelMode.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported travelMode '$raw'. Allowed: ${TravelMode.entries.joinToString { it.name }}")
}

private fun deterministicUuid(vararg parts: String): UUID =
    UUID.nameUUIDFromBytes(parts.joinToString("|").toByteArray(StandardCharsets.UTF_8))

@Component
class CreateTripDraftTool(
    private val roadTrips: RoadTripService,
    private val confirmations: ConnectConfirmationService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "create_trip_draft"
    override val title = "Create Planned Trip Draft"
    override val description = "Create a road trip draft in Tripventory using existing validation and timeline overlap checks. Pass idempotencyKey to make retries safe."
    override val requiredScopes = setOf(ConnectScope.TRIPS_WRITE.value)
    override val annotations = McpToolAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "title" to mapOf("type" to "string"),
            "startsOn" to mapOf("type" to "string", "description" to "Optional ISO start date YYYY-MM-DD."),
            "endsOn" to mapOf("type" to "string", "description" to "Optional ISO end date YYYY-MM-DD."),
            "cityStopIds" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "Ordered canonical CITY GeoEntity UUIDs."),
            "notes" to mapOf("type" to "string"),
            "travelMode" to mapOf("type" to "string", "enum" to TravelMode.entries.map { it.name }),
            "idempotencyKey" to mapOf("type" to "string", "description" to "Client-generated key preventing duplicate creation on retry.")
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val idempotencyKey = McpArgs.string(arguments, "idempotencyKey", maxLen = 128)
        confirmations.findIdempotent(principal.userId, OP_TYPE, idempotencyKey)?.let { cached ->
            val map: Map<String, Any?> = objectMapper.readValue(cached)
            return McpCallToolResult.success("Returning idempotent result for trip draft.\n$cached", map)
        }
        val title = McpArgs.string(arguments, "title", maxLen = 120)
        val startsOn = parseOptionalDate(McpArgs.string(arguments, "startsOn", maxLen = 16), "startsOn")
        val endsOn = parseOptionalDate(McpArgs.string(arguments, "endsOn", maxLen = 16), "endsOn")
        val notes = McpArgs.string(arguments, "notes", maxLen = 1500)
        val mode = parseTravelMode(McpArgs.string(arguments, "travelMode", maxLen = 32))
        val stops = McpArgs.stringList(arguments, "cityStopIds", maxItems = 30, maxItemLen = 64).map { raw ->
            val uuid = try { UUID.fromString(raw) } catch (_: Exception) {
                throw IllegalArgumentException("Invalid city UUID in cityStopIds: $raw")
            }
            HistoricalCityStopInput(geoEntityId = uuid)
        }
        val created = roadTrips.createHistorical(
            userId = principal.userId,
            title = title,
            startsOn = startsOn,
            endsOn = endsOn,
            cityStops = stops,
            notes = notes,
            travelMode = mode
        )
        val payload = mapOf(
            "id" to created.id.toString(),
            "title" to created.title,
            "status" to created.status,
            "startsOn" to created.startsOn?.toString(),
            "endsOn" to created.endsOn?.toString(),
            "travelMode" to created.travelMode,
            "deepLink" to ConnectDeepLinks.trip(properties.normalizedWebBase(), created.id)
        )
        confirmations.saveIdempotent(principal.userId, OP_TYPE, idempotencyKey, payload)
        return McpCallToolResult.success(
            "Created trip draft '${created.title}'.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }

    companion object {
        const val OP_TYPE = "CREATE_TRIP_DRAFT"
    }
}

@Component
class UpdateTripTool(
    private val roadTrips: RoadTripService,
    private val confirmations: ConnectConfirmationService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "update_trip"
    override val title = "Update Trip Details"
    override val description = "Update an existing Tripventory historical/planned city trip with validation and timeline overlap checks."
    override val requiredScopes = setOf(ConnectScope.TRIPS_WRITE.value)
    override val annotations = McpToolAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "tripId" to mapOf("type" to "string"),
            "title" to mapOf("type" to "string"),
            "startsOn" to mapOf("type" to "string"),
            "endsOn" to mapOf("type" to "string"),
            "cityStopIds" to mapOf("type" to "array", "items" to mapOf("type" to "string")),
            "notes" to mapOf("type" to "string"),
            "travelMode" to mapOf("type" to "string", "enum" to TravelMode.entries.map { it.name }),
            "idempotencyKey" to mapOf("type" to "string")
        ),
        "required" to listOf("tripId"),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val idempotencyKey = McpArgs.string(arguments, "idempotencyKey", maxLen = 128)
        confirmations.findIdempotent(principal.userId, OP_TYPE, idempotencyKey)?.let { cached ->
            val map: Map<String, Any?> = objectMapper.readValue(cached)
            return McpCallToolResult.success("Returning idempotent result for trip update.\n$cached", map)
        }
        val tripId = try {
            UUID.fromString(McpArgs.requireString(arguments, "tripId", maxLen = 64))
        } catch (_: Exception) {
            return McpCallToolResult.error("invalid_trip_id", "tripId must be a valid UUID")
        }
        val existing = roadTrips.get(principal.userId, tripId)
        val title = McpArgs.string(arguments, "title", maxLen = 120) ?: existing.title
        val startsOn = parseOptionalDate(McpArgs.string(arguments, "startsOn", maxLen = 16), "startsOn") ?: existing.startsOn
        val endsOn = parseOptionalDate(McpArgs.string(arguments, "endsOn", maxLen = 16), "endsOn") ?: existing.endsOn
        val notes = McpArgs.string(arguments, "notes", maxLen = 1500) ?: existing.notes
        val mode = McpArgs.string(arguments, "travelMode", maxLen = 32)?.let(::parseTravelMode) ?: parseTravelMode(existing.travelMode)
        val stops = if (arguments.containsKey("cityStopIds")) {
            McpArgs.stringList(arguments, "cityStopIds", maxItems = 30, maxItemLen = 64).map { raw ->
                HistoricalCityStopInput(geoEntityId = UUID.fromString(raw))
            }
        } else {
            existing.cityStops.map {
                HistoricalCityStopInput(it.geoEntityId, it.arrivalOn, it.departureOn, it.note, it.transit, stopId = it.id, visitTargetId = it.visitTargetId)
            }
        }
        val updated = roadTrips.updateHistorical(
            userId = principal.userId,
            tripId = tripId,
            title = title,
            startsOn = startsOn,
            endsOn = endsOn,
            cityStops = stops,
            notes = notes,
            travelMode = mode
        )
        val payload = mapOf(
            "id" to updated.id.toString(),
            "title" to updated.title,
            "status" to updated.status,
            "startsOn" to updated.startsOn?.toString(),
            "endsOn" to updated.endsOn?.toString(),
            "travelMode" to updated.travelMode,
            "deepLink" to ConnectDeepLinks.trip(properties.normalizedWebBase(), updated.id)
        )
        confirmations.saveIdempotent(principal.userId, OP_TYPE, idempotencyKey, payload)
        return McpCallToolResult.success(
            "Updated trip '${updated.title}'.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }

    companion object {
        const val OP_TYPE = "UPDATE_TRIP"
    }
}

internal data class PreviewFlightSegment(
    val flightNumber: String?,
    val originIata: String,
    val destinationIata: String,
    val departureDate: String,
    val departureTime: String?,
    val arrivalDate: String,
    val arrivalTime: String?,
    val status: String,
    val duplicate: Boolean,
    val duplicateFlightId: String? = null
)

private val BOOKING_LINE_REGEX = Regex(
    """\b([A-Z0-9]{2}\s?\d{1,4}[A-Z]?)?\s*([A-Z]{3})\s*(?:-|→|->|to)\s*([A-Z]{3})\s+(\d{4}-\d{2}-\d{2})(?:\s+(\d{2}:\d{2})(?:\s+(\d{2}:\d{2}))?)?""",
    RegexOption.IGNORE_CASE
)

internal fun parseBookingTextDeterministically(raw: String): List<PreviewFlightSegment> =
    BOOKING_LINE_REGEX.findAll(raw).take(25).map { m ->
        val flightNum = m.groupValues[1].replace(" ", "").uppercase().ifBlank { null }
        val origin = m.groupValues[2].uppercase()
        val dest = m.groupValues[3].uppercase()
        val date = m.groupValues[4]
        val depTime = m.groupValues[5].ifBlank { null }
        val arrTime = m.groupValues[6].ifBlank { null }
        PreviewFlightSegment(
            flightNumber = flightNum,
            originIata = origin,
            destinationIata = dest,
            departureDate = date,
            departureTime = depTime,
            arrivalDate = date,
            arrivalTime = arrTime,
            status = "PLANNED",
            duplicate = false
        )
    }.toList()

@Component
class PreviewFlightImportTool(
    private val timeline: FlightTimelineService,
    private val confirmations: ConnectConfirmationService,
    private val parsingService: TravelTextParsingService,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "preview_flight_import"
    override val title = "Preview Flight Import"
    override val description = "Parse structured flights or unstructured booking text, detect duplicates against existing Tripventory flights, and return a short-lived confirmationToken required for confirm_flight_import."
    override val requiredScopes = setOf(ConnectScope.FLIGHTS_WRITE.value)
    override val uiResourceUri = "ui://tripventory/import-preview"
    override val annotations = McpToolAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "bookingText" to mapOf("type" to "string", "description" to "Raw booking text (e.g. 'LH1363 WAW-FRA 2026-07-10 08:15 10:05')."),
            "flights" to mapOf(
                "type" to "array",
                "items" to mapOf(
                    "type" to "object",
                    "properties" to mapOf(
                        "flightNumber" to mapOf("type" to "string"),
                        "originIata" to mapOf("type" to "string"),
                        "destinationIata" to mapOf("type" to "string"),
                        "departureDate" to mapOf("type" to "string"),
                        "departureTime" to mapOf("type" to "string"),
                        "arrivalDate" to mapOf("type" to "string"),
                        "arrivalTime" to mapOf("type" to "string"),
                        "status" to mapOf("type" to "string", "enum" to listOf("PLANNED", "COMPLETED"))
                    ),
                    "required" to listOf("originIata", "destinationIata", "departureDate")
                )
            )
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val bookingText = McpArgs.string(arguments, "bookingText", maxLen = McpArgs.MAX_TEXT_BLOCK_LEN)
        @Suppress("UNCHECKED_CAST")
        val structuredRaw = arguments["flights"] as? List<Map<String, Any?>>

        val parsed: List<PreviewFlightSegment> = when {
            !structuredRaw.isNullOrEmpty() -> structuredRaw.take(25).map { row ->
                val depDate = (row["departureDate"] as? String)?.trim()
                    ?: throw IllegalArgumentException("Each flight requires departureDate (YYYY-MM-DD)")
                val origin = (row["originIata"] as? String)?.trim()?.uppercase()
                    ?: throw IllegalArgumentException("Each flight requires originIata")
                val dest = (row["destinationIata"] as? String)?.trim()?.uppercase()
                    ?: throw IllegalArgumentException("Each flight requires destinationIata")
                val status = ((row["status"] as? String)?.trim()?.uppercase() ?: "PLANNED").let {
                    if (it == "COMPLETED") "COMPLETED" else "PLANNED"
                }
                PreviewFlightSegment(
                    flightNumber = (row["flightNumber"] as? String)?.trim()?.uppercase()?.ifBlank { null },
                    originIata = origin,
                    destinationIata = dest,
                    departureDate = depDate,
                    departureTime = (row["departureTime"] as? String)?.trim()?.ifBlank { null },
                    arrivalDate = (row["arrivalDate"] as? String)?.trim()?.ifBlank { null } ?: depDate,
                    arrivalTime = (row["arrivalTime"] as? String)?.trim()?.ifBlank { null },
                    status = status,
                    duplicate = false
                )
            }
            !bookingText.isNullOrBlank() -> parseBookingTextDeterministically(bookingText)
            else -> return McpCallToolResult.error("missing_input", "Provide either 'flights' or 'bookingText'.")
        }

        if (parsed.isEmpty()) {
            val hint = if (parsingService.isAvailable()) {
                "No deterministic segments matched. Format as 'LH1363 WAW-FRA 2026-07-10 08:15 10:05' or pass structured 'flights'."
            } else {
                "No flight segments detected. Format as 'LH1363 WAW-FRA 2026-07-10 08:15 10:05' or pass structured 'flights'."
            }
            return McpCallToolResult.error("no_segments_parsed", hint)
        }

        val existingFlights = runCatching {
            timeline.timeline(principal.userId, page = 0, size = 100).items
        }.getOrDefault(emptyList())

        val checked = parsed.map { seg ->
            val dup = existingFlights.firstOrNull { f ->
                f.originIata.equals(seg.originIata, ignoreCase = true) &&
                    f.destinationIata.equals(seg.destinationIata, ignoreCase = true) &&
                    f.effectiveDepartureDateLocal() == seg.departureDate
            }
            if (dup != null) seg.copy(duplicate = true, duplicateFlightId = dup.id.toString()) else seg
        }

        val newCount = checked.count { !it.duplicate }
        val dupCount = checked.count { it.duplicate }
        val issued = confirmations.issue(
            userId = principal.userId,
            connectionId = principal.connectionId,
            operationType = ConfirmFlightImportTool.OP_TYPE,
            canonicalPayload = checked,
            summary = mapOf("segments" to checked)
        )
        val payload = mapOf(
            "confirmationToken" to issued.confirmationToken,
            "expiresAt" to issued.expiresAt.toString(),
            "totalSegments" to checked.size,
            "newSegments" to newCount,
            "duplicateSegments" to dupCount,
            "segments" to checked,
            "nextStep" to "Ask the user to explicitly approve this preview, then call confirm_flight_import with confirmationToken and a unique idempotencyKey."
        )
        return McpCallToolResult.success(
            "Previewed ${checked.size} flight(s): $newCount new, $dupCount duplicate(s). Do not commit until the user confirms.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class ConfirmFlightImportTool(
    private val manualFlights: ManualFlightService,
    private val confirmations: ConnectConfirmationService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "confirm_flight_import"
    override val title = "Confirm Flight Import"
    override val description = "Commit flights previously previewed with preview_flight_import. Requires a valid server-issued confirmationToken and idempotencyKey; skips duplicates automatically."
    override val requiredScopes = setOf(ConnectScope.FLIGHTS_WRITE.value)
    override val annotations = McpToolAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "confirmationToken" to mapOf("type" to "string", "description" to "Server-issued tvc_cfm_* token returned by preview_flight_import."),
            "idempotencyKey" to mapOf("type" to "string", "description" to "Unique key ensuring repeated calls never create duplicate flights.")
        ),
        "required" to listOf("confirmationToken", "idempotencyKey"),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val idempotencyKey = McpArgs.requireString(arguments, "idempotencyKey", maxLen = 128)
        confirmations.findIdempotent(principal.userId, OP_TYPE, idempotencyKey)?.let { cached ->
            val map: Map<String, Any?> = objectMapper.readValue(cached)
            return McpCallToolResult.success("Returning idempotent result for flight import.\n$cached", map)
        }
        val token = McpArgs.requireString(arguments, "confirmationToken", maxLen = 128)
        val verified = confirmations.consumeAndVerify(token, principal.userId, principal.connectionId, OP_TYPE)
        val summaryJson = when (verified) {
            is ConfirmationVerification.Rejected -> return McpCallToolResult.error(verified.code, verified.message)
            is ConfirmationVerification.Valid -> verified.summaryJson
        }
        val summary: Map<String, Any?> = objectMapper.readValue(summaryJson)
        @Suppress("UNCHECKED_CAST")
        val segments: List<PreviewFlightSegment> = objectMapper.readValue(objectMapper.writeValueAsString(summary["segments"]))

        val createdIds = mutableListOf<Map<String, Any?>>()
        val skippedDuplicates = mutableListOf<String>()
        val errors = mutableListOf<Map<String, String>>()

        segments.forEachIndexed { idx, seg ->
            if (seg.duplicate) {
                skippedDuplicates += "${seg.originIata}-${seg.destinationIata} (${seg.departureDate})"
                return@forEachIndexed
            }
            val mutationId = deterministicUuid(principal.userId.toString(), idempotencyKey, idx.toString())
            val hasTimes = !seg.departureTime.isNullOrBlank() && !seg.arrivalTime.isNullOrBlank()
            val command = if (hasTimes) {
                ManualFlightCommand(
                    clientMutationId = mutationId,
                    flightNumber = seg.flightNumber,
                    originIata = seg.originIata,
                    destinationIata = seg.destinationIata,
                    departure = ManualFlightMoment("${seg.departureDate}T${seg.departureTime}"),
                    arrival = ManualFlightMoment("${seg.arrivalDate}T${seg.arrivalTime}"),
                    status = if (seg.status == "COMPLETED") FlightStatus.COMPLETED else FlightStatus.PLANNED,
                    timePrecision = FlightTimePrecision.EXACT_INSTANT
                )
            } else {
                ManualFlightCommand(
                    clientMutationId = mutationId,
                    flightNumber = seg.flightNumber,
                    originIata = seg.originIata,
                    destinationIata = seg.destinationIata,
                    departure = ManualFlightMoment(seg.departureDate),
                    arrival = ManualFlightMoment(seg.arrivalDate),
                    status = FlightStatus.COMPLETED,
                    timePrecision = FlightTimePrecision.DATE_ONLY
                )
            }
            try {
                val res = manualFlights.create(principal.userId, command)
                createdIds += mapOf(
                    "id" to res.id.toString(),
                    "created" to res.created,
                    "route" to "${seg.originIata}-${seg.destinationIata}",
                    "deepLink" to ConnectDeepLinks.flight(properties.normalizedWebBase(), res.id)
                )
            } catch (ex: Exception) {
                errors += mapOf("route" to "${seg.originIata}-${seg.destinationIata}", "error" to (ex.message ?: "Validation failed"))
            }
        }
        val payload = mapOf(
            "importedCount" to createdIds.size,
            "skippedDuplicates" to skippedDuplicates,
            "errors" to errors,
            "flights" to createdIds
        )
        confirmations.saveIdempotent(principal.userId, OP_TYPE, idempotencyKey, payload)
        return McpCallToolResult.success(
            "Imported ${createdIds.size} flight(s), skipped ${skippedDuplicates.size} duplicate(s).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }

    companion object {
        const val OP_TYPE = "FLIGHT_IMPORT"
    }
}

@Component
class RecordPlaceVisitTool(
    private val visits: VisitEpisodeService,
    private val confirmations: ConnectConfirmationService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "record_place_visit"
    override val title = "Preview or Record a Place Visit"
    override val description = "Two-phase safe visit recording. First call with action='preview' to check duplicates and get a confirmationToken. After explicit user approval, call with action='confirm', confirmationToken, and idempotencyKey."
    override val requiredScopes = setOf(ConnectScope.TRIPS_WRITE.value)
    override val annotations = McpToolAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "action" to mapOf("type" to "string", "enum" to listOf("preview", "confirm")),
            "geoEntityId" to mapOf("type" to "string"),
            "precision" to mapOf("type" to "string", "enum" to VisitDatePrecision.entries.map { it.name }),
            "startsOn" to mapOf("type" to "string"),
            "endsOn" to mapOf("type" to "string"),
            "notes" to mapOf("type" to "string"),
            "confirmationToken" to mapOf("type" to "string"),
            "idempotencyKey" to mapOf("type" to "string")
        ),
        "required" to listOf("action", "geoEntityId"),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val action = McpArgs.requireString(arguments, "action", maxLen = 16).lowercase()
        val geoEntityId = try {
            UUID.fromString(McpArgs.requireString(arguments, "geoEntityId", maxLen = 64))
        } catch (_: Exception) {
            return McpCallToolResult.error("invalid_entity_id", "geoEntityId must be a valid UUID")
        }
        val precision = (McpArgs.string(arguments, "precision", maxLen = 24) ?: "UNKNOWN").uppercase().let { raw ->
            VisitDatePrecision.entries.firstOrNull { it.name == raw }
                ?: throw IllegalArgumentException("Unsupported precision '$raw'")
        }
        val startsOn = parseOptionalDate(McpArgs.string(arguments, "startsOn", maxLen = 16), "startsOn")
        val endsOn = parseOptionalDate(McpArgs.string(arguments, "endsOn", maxLen = 16), "endsOn")
        val notes = McpArgs.string(arguments, "notes", maxLen = 1000)

        val canonicalPayload = mapOf(
            "geoEntityId" to geoEntityId.toString(),
            "precision" to precision.name,
            "startsOn" to startsOn?.toString(),
            "endsOn" to endsOn?.toString(),
            "notes" to notes
        )

        return when (action) {
            "preview" -> {
                val existing = visits.list(principal.userId).filter { it.geoEntityId == geoEntityId }
                val issued = confirmations.issue(
                    userId = principal.userId,
                    connectionId = principal.connectionId,
                    operationType = OP_TYPE,
                    canonicalPayload = canonicalPayload,
                    summary = canonicalPayload
                )
                val payload = mapOf(
                    "alreadyVisited" to existing.isNotEmpty(),
                    "existingVisitCount" to existing.size,
                    "confirmationToken" to issued.confirmationToken,
                    "expiresAt" to issued.expiresAt.toString(),
                    "proposedVisit" to canonicalPayload,
                    "deepLink" to ConnectDeepLinks.place(properties.normalizedWebBase(), geoEntityId)
                )
                McpCallToolResult.success(
                    "Preview ready for visit (alreadyVisited=${existing.isNotEmpty()}). Ask user to confirm before calling action='confirm'.\n${objectMapper.writeValueAsString(payload)}",
                    payload
                )
            }
            "confirm" -> {
                val idempotencyKey = McpArgs.requireString(arguments, "idempotencyKey", maxLen = 128)
                confirmations.findIdempotent(principal.userId, OP_TYPE, idempotencyKey)?.let { cached ->
                    val map: Map<String, Any?> = objectMapper.readValue(cached)
                    return McpCallToolResult.success("Returning idempotent result for recorded visit.\n$cached", map)
                }
                val token = McpArgs.requireString(arguments, "confirmationToken", maxLen = 128)
                val expectedHash = confirmations.hashCanonicalPayload(canonicalPayload)
                when (val check = confirmations.consumeAndVerify(token, principal.userId, principal.connectionId, OP_TYPE, expectedHash)) {
                    is ConfirmationVerification.Rejected -> return McpCallToolResult.error(check.code, check.message)
                    is ConfirmationVerification.Valid -> Unit
                }
                val created = visits.create(
                    principal.userId,
                    CreateVisitCommand(
                        geoEntityId = geoEntityId,
                        precision = precision,
                        startsOn = startsOn,
                        endsOn = endsOn,
                        notes = notes
                    )
                )
                val payload = mapOf(
                    "visitId" to created.id.toString(),
                    "geoEntityId" to created.geoEntityId.toString(),
                    "precision" to created.precision.name,
                    "deepLink" to ConnectDeepLinks.place(properties.normalizedWebBase(), geoEntityId)
                )
                confirmations.saveIdempotent(principal.userId, OP_TYPE, idempotencyKey, payload)
                McpCallToolResult.success(
                    "Recorded visit to $geoEntityId.\n${objectMapper.writeValueAsString(payload)}",
                    payload
                )
            }
            else -> McpCallToolResult.error("invalid_action", "action must be 'preview' or 'confirm'")
        }
    }

    companion object {
        const val OP_TYPE = "RECORD_VISIT"
    }
}
