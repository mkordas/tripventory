package io.tripventory.shared.livemoments

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Pure, platform-independent eligibility policy for live moments (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * Rules are evaluated strictly in contract order (fail-closed):
 * 1. Live origin that can produce this kind under the contract ([SuppressionReason.NOT_LIVE_ORIGIN])
 * 2. Honest clock: `observedAt <= processedAt + 2 min` and `occurredAt <= observedAt`
 *    ([SuppressionReason.CLOCK_SKEW])
 * 3. Fresh occurrence: `observedAt - occurredAt` within the origin's window
 *    (30 min, 1 h, 1 h, 2 h) ([SuppressionReason.STALE_OCCURRENCE])
 * 4. Prompt processing: `processedAt - observedAt <= 15 min` ([SuppressionReason.SYNC_REPLAY])
 * 5. Confident: `AUTO_VISIT_CONFIRMED` requires [LiveConfidence.AUTO],
 *    `LIVE_LANDING_DETECTED` requires [LiveConfidence.HIGH],
 *    explicit live actions require [LiveConfidence.USER_CONFIRMED] or [LiveConfidence.HIGH]
 *    ([SuppressionReason.LOW_CONFIDENCE])
 * 6. New: deduplication key not already present in [LiveMomentState.announcedDedupKeys]
 *    ([SuppressionReason.DUPLICATE])
 * 7. Consented: [consentKindOf] present in [LiveMomentState.consentedKinds]
 *    ([SuppressionReason.NO_CONSENT])
 */
object LiveMomentPolicy {
    val MAX_CLOCK_SKEW: Duration = 2.minutes
    val MAX_PROCESSING_DELAY: Duration = 15.minutes
    val HERE_NOW_MAX_AGE: Duration = 30.minutes
    val FLIGHT_STATE_MAX_AGE: Duration = 1.hours
    val LANDING_DETECTED_MAX_AGE: Duration = 1.hours
    val AUTO_VISIT_MAX_AGE: Duration = 2.hours

    /**
     * Maximum allowed `observedAt - occurredAt` for a live [origin], or `null` for non-live origins.
     */
    fun maxOccurrenceAge(origin: LiveOrigin): Duration? = when (origin) {
        LiveOrigin.LIVE_HERE_NOW -> HERE_NOW_MAX_AGE
        LiveOrigin.LIVE_FLIGHT_STATE -> FLIGHT_STATE_MAX_AGE
        LiveOrigin.LIVE_LANDING_DETECTED -> LANDING_DETECTED_MAX_AGE
        LiveOrigin.AUTO_VISIT_CONFIRMED -> AUTO_VISIT_MAX_AGE
        LiveOrigin.IMPORT,
        LiveOrigin.EDIT,
        LiveOrigin.RECALCULATION,
        LiveOrigin.MIGRATION,
        LiveOrigin.RESTORE,
        LiveOrigin.BACKFILL,
        LiveOrigin.SYNC_REPLAY,
        -> null
    }

    /**
     * Computes the canonical deduplication key for [event] per `docs/architecture/LIVE_MOMENTS.md`.
     *
     * For [LiveMomentKind.COLLECTION_MILESTONE], [LiveEvent.sourceRef] must be either
     * `COUNTRIES:<positiveInt>` or `SET:<setId>`.
     */
    fun dedupKey(event: LiveEvent): String = when (event.kind) {
        LiveMomentKind.AT_ATTRACTION -> {
            val placeId = requireIdentifier(event.placeId, "placeId", event.kind)
            "AT_ATTRACTION:$placeId:${event.localDate}"
        }

        LiveMomentKind.ARRIVED_CITY -> {
            val placeId = requireIdentifier(event.placeId, "placeId", event.kind)
            "ARRIVED_CITY:$placeId:${event.localDate}"
        }

        LiveMomentKind.LANDED -> {
            val segmentId = requireIdentifier(event.sourceRef, "sourceRef", event.kind)
            "LANDED:$segmentId"
        }

        LiveMomentKind.UPCOMING_COUNTRY -> {
            val segmentId = requireIdentifier(event.sourceRef, "sourceRef", event.kind)
            "UPCOMING_COUNTRY:$segmentId"
        }

        LiveMomentKind.NEW_COUNTRY -> {
            val countryId = requireIdentifier(event.placeId, "placeId", event.kind)
            "NEW_COUNTRY:$countryId"
        }

        LiveMomentKind.COLLECTION_MILESTONE -> {
            val ref = event.sourceRef
            require(!ref.isNullOrBlank()) { "${event.kind} requires non-blank sourceRef" }
            require(isValidMilestoneRef(ref)) {
                "COLLECTION_MILESTONE sourceRef must be COUNTRIES:<positiveInt> or SET:<setId>"
            }
            "MILESTONE:$ref"
        }
    }

    /**
     * Returns `true` when [dedupKey] matches a canonical permanent key format
     * (`NEW_COUNTRY:<id>`, `MILESTONE:COUNTRIES:<positiveInt>`, or `MILESTONE:SET:<setId>`).
     */
    fun isPermanentKey(dedupKey: String): Boolean = when {
        dedupKey.startsWith("NEW_COUNTRY:") -> isValidIdentifier(dedupKey.removePrefix("NEW_COUNTRY:"))
        dedupKey.startsWith("MILESTONE:") -> isValidMilestoneRef(dedupKey.removePrefix("MILESTONE:"))
        else -> false
    }

    /**
     * Evaluates whether [event] is eligible to become a live moment given [state].
     */
    fun decide(event: LiveEvent, state: LiveMomentState): LiveMomentDecision {
        // 1. Live origin.
        val maxAge = maxOccurrenceAge(event.origin)
            ?: return LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN)
        if (!canProduceKind(event.origin, event.kind)) {
            return LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN)
        }

        // 2. Honest clock (client clock ahead by > 2 min, or occurredAt after observedAt).
        if (event.observedAt - event.processedAt > MAX_CLOCK_SKEW) {
            return LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW)
        }
        if (event.occurredAt > event.observedAt) {
            return LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW)
        }

        // 3. Fresh occurrence within the origin's window.
        if (event.observedAt - event.occurredAt > maxAge) {
            return LiveMomentDecision.Suppressed(SuppressionReason.STALE_OCCURRENCE)
        }

        // 4. Prompt processing (no delayed offline outbox replay).
        if (event.processedAt - event.observedAt > MAX_PROCESSING_DELAY) {
            return LiveMomentDecision.Suppressed(SuppressionReason.SYNC_REPLAY)
        }

        // 5. Confident.
        if (!isConfident(event.origin, event.confidence)) {
            return LiveMomentDecision.Suppressed(SuppressionReason.LOW_CONFIDENCE)
        }

        // 6. New (not previously announced).
        val key = dedupKey(event)
        if (key in state.announcedDedupKeys) {
            return LiveMomentDecision.Suppressed(SuppressionReason.DUPLICATE)
        }

        // 7. Consented.
        if (consentKindOf(event.kind) !in state.consentedKinds) {
            return LiveMomentDecision.Suppressed(SuppressionReason.NO_CONSENT)
        }

        return LiveMomentDecision.Eligible(key)
    }

    /** The trusted origin must be one that can produce this moment under the kind contract.
     * Departure/landing state, visible city, qualifying visit and confirmed milestone diff
     * remain preconditions of the server-side event construction, not inferred here.
     */
    private fun canProduceKind(origin: LiveOrigin, kind: LiveMomentKind): Boolean = when (kind) {
        LiveMomentKind.AT_ATTRACTION, LiveMomentKind.ARRIVED_CITY ->
            origin == LiveOrigin.LIVE_HERE_NOW || origin == LiveOrigin.AUTO_VISIT_CONFIRMED
        LiveMomentKind.LANDED ->
            origin == LiveOrigin.LIVE_FLIGHT_STATE || origin == LiveOrigin.LIVE_LANDING_DETECTED
        LiveMomentKind.UPCOMING_COUNTRY -> origin == LiveOrigin.LIVE_FLIGHT_STATE
        LiveMomentKind.NEW_COUNTRY, LiveMomentKind.COLLECTION_MILESTONE -> origin.isLive
    }

    private fun isConfident(origin: LiveOrigin, confidence: LiveConfidence): Boolean = when (origin) {
        LiveOrigin.AUTO_VISIT_CONFIRMED -> confidence == LiveConfidence.AUTO
        LiveOrigin.LIVE_LANDING_DETECTED -> confidence == LiveConfidence.HIGH
        LiveOrigin.LIVE_HERE_NOW,
        LiveOrigin.LIVE_FLIGHT_STATE,
        -> confidence == LiveConfidence.USER_CONFIRMED || confidence == LiveConfidence.HIGH

        LiveOrigin.IMPORT,
        LiveOrigin.EDIT,
        LiveOrigin.RECALCULATION,
        LiveOrigin.MIGRATION,
        LiveOrigin.RESTORE,
        LiveOrigin.BACKFILL,
        LiveOrigin.SYNC_REPLAY,
        -> false
    }

    private fun requireIdentifier(value: String?, field: String, kind: LiveMomentKind): String {
        require(!value.isNullOrBlank()) { "$kind requires non-blank $field" }
        require(isValidIdentifier(value)) {
            "$kind $field must not contain colons, whitespace, control, or format characters"
        }
        return value
    }

    private fun isValidIdentifier(value: String): Boolean =
        value.isNotEmpty() && value.none {
            it == ':' || it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT
        }

    private fun isValidMilestoneRef(ref: String): Boolean = when {
        ref.startsWith("COUNTRIES:") -> {
            val threshold = ref.removePrefix("COUNTRIES:")
            threshold.isNotEmpty() && threshold.all { it in '0'..'9' } &&
                threshold.toIntOrNull()?.let { it > 0 } == true &&
                !threshold.startsWith("0")
        }

        ref.startsWith("SET:") -> isValidIdentifier(ref.removePrefix("SET:"))

        else -> false
    }
}
