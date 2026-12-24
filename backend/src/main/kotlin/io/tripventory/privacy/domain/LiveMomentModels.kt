package io.tripventory.privacy.domain

import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.shared.livemoments.SuppressionReason
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Closed template-variable payload persisted in `live_moment.payload` (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * Holds only canonical entity UUIDs and positive integer counters — never coordinates, addresses, or flight numbers.
 */
data class LiveMomentPayload(
    val cityEntityId: UUID? = null,
    val departureAirportEntityId: UUID? = null,
    val arrivalAirportEntityId: UUID? = null,
    val countryEntityId: UUID? = null,
    val collectionId: UUID? = null,
    val ordinal: Int? = null,
    val denominator: Int? = null,
    val count: Int? = null,
) {
    init {
        require(ordinal == null || ordinal > 0) { "ordinal must be positive" }
        require(denominator == null || denominator > 0) { "denominator must be positive" }
        require(count == null || count > 0) { "count must be positive" }
        require(ordinal == null || denominator == null || ordinal <= denominator) {
            "ordinal cannot exceed denominator"
        }
    }

    fun toJsonMap(): Map<String, Any> = buildMap {
        cityEntityId?.let { put("cityEntityId", it.toString()) }
        departureAirportEntityId?.let { put("departureAirportEntityId", it.toString()) }
        arrivalAirportEntityId?.let { put("arrivalAirportEntityId", it.toString()) }
        countryEntityId?.let { put("countryEntityId", it.toString()) }
        collectionId?.let { put("collectionId", it.toString()) }
        ordinal?.let { put("ordinal", it) }
        denominator?.let { put("denominator", it) }
        count?.let { put("count", it) }
    }

    companion object {
        fun fromJsonNode(node: JsonNode): LiveMomentPayload = LiveMomentPayload(
            cityEntityId = node.uuidOrNull("cityEntityId"),
            departureAirportEntityId = node.uuidOrNull("departureAirportEntityId"),
            arrivalAirportEntityId = node.uuidOrNull("arrivalAirportEntityId"),
            countryEntityId = node.uuidOrNull("countryEntityId"),
            collectionId = node.uuidOrNull("collectionId"),
            ordinal = node.intOrNull("ordinal"),
            denominator = node.intOrNull("denominator"),
            count = node.intOrNull("count"),
        )

        private fun JsonNode.uuidOrNull(field: String): UUID? =
            path(field).takeIf { it.isString }?.asString()?.let(UUID::fromString)

        private fun JsonNode.intOrNull(field: String): Int? =
            path(field).takeIf { it.isNumber }?.asInt()
    }
}

/**
 * Candidate event submitted to [io.tripventory.privacy.application.LiveMomentRecorder.record].
 *
 * The server assigns [origin] from the capture endpoint; clients never supply it.
 *
 * For [LiveMomentKind.COLLECTION_MILESTONE], [milestoneRef] carries `COUNTRIES:<positiveInt>` or `SET:<setId>`
 * for [io.tripventory.shared.livemoments.LiveMomentPolicy.dedupKey], while [sourceRef] carries the triggering
 * fact ID (visit or flight) so editing or deleting that fact retracts the milestone moment while preserving its
 * permanent dedup key.
 */
data class LiveMomentRecordEvent(
    val userId: UUID,
    val kind: LiveMomentKind,
    val origin: LiveOrigin,
    val placeEntityId: UUID? = null,
    val sourceRef: String,
    val occurredAt: Instant,
    val observedAt: Instant,
    val processedAt: Instant? = null,
    val confidence: LiveConfidence,
    val localDate: LocalDate,
    val zoneId: ZoneId,
    val payload: LiveMomentPayload = LiveMomentPayload(),
    val milestoneRef: String? = null,
)

/** Outcome of evaluating and persisting a candidate live moment inside the caller's transaction. */
sealed interface LiveMomentRecordResult {
    data class Recorded(
        val momentId: UUID,
        val dedupKey: String,
        val visibleAt: Instant,
        val outboxId: UUID,
        val outboxDueAt: Instant,
    ) : LiveMomentRecordResult

    data class Suppressed(val reason: SuppressionReason) : LiveMomentRecordResult
}

/** Persisted row in `live_moment`. */
data class StoredLiveMoment(
    val id: UUID,
    val userId: UUID,
    val kind: LiveMomentKind,
    val origin: LiveOrigin,
    val placeEntityId: UUID?,
    val sourceRef: String,
    val occurredAt: Instant,
    val observedAt: Instant,
    val processedAt: Instant,
    val visibleAt: Instant,
    val localDate: LocalDate,
    val zoneId: String,
    val dedupKey: String,
    val payload: LiveMomentPayload,
    val revision: Int = 1,
    val deletedAt: Instant? = null,
)

/** Persisted row in `live_moment_outbox`. */
data class LiveMomentOutboxRecord(
    val id: UUID,
    val momentId: UUID,
    val createdAt: Instant,
    val dueAt: Instant,
    val drainedAt: Instant? = null,
)
