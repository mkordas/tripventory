package io.tripventory.shared.livemoments

import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * Confidence level attached to a candidate [LiveEvent] (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * - [AUTO]: TV-820 automatic visit confirmation confidence (required for [LiveOrigin.AUTO_VISIT_CONFIRMED]).
 * - [HIGH]: Server-granted high confidence after re-checking a detected landing
 *   (required for [LiveOrigin.LIVE_LANDING_DETECTED]; also accepted on explicit live actions).
 * - [USER_CONFIRMED]: Explicit live user action ([LiveOrigin.LIVE_HERE_NOW] or [LiveOrigin.LIVE_FLIGHT_STATE]).
 * - [SUGGEST]: Suggestion only; never sufficient to announce automatically.
 * - [UNKNOWN]: Unknown confidence; always suppressed with [SuppressionReason.LOW_CONFIDENCE].
 */
enum class LiveConfidence {
    AUTO,
    HIGH,
    USER_CONFIRMED,
    SUGGEST,
    UNKNOWN,
}

/**
 * Pure input describing a candidate live moment event evaluated by [LiveMomentPolicy.decide].
 *
 * Identifier requirements by [kind] (validated at rule 6 by [LiveMomentPolicy.dedupKey]):
 * - [LiveMomentKind.AT_ATTRACTION], [LiveMomentKind.ARRIVED_CITY], [LiveMomentKind.NEW_COUNTRY]:
 *   require non-blank [placeId].
 * - [LiveMomentKind.LANDED], [LiveMomentKind.UPCOMING_COUNTRY]:
 *   require non-blank [sourceRef] (segment ID).
 * - [LiveMomentKind.COLLECTION_MILESTONE]:
 *   requires [sourceRef] formatted as `COUNTRIES:<positiveInt>` or `SET:<setId>`.
 *
 * Contains no coordinates, street addresses, or flight numbers.
 */
data class LiveEvent(
    val kind: LiveMomentKind,
    val origin: LiveOrigin,
    val placeId: String? = null,
    val sourceRef: String? = null,
    val occurredAt: Instant,
    val observedAt: Instant,
    val processedAt: Instant,
    val confidence: LiveConfidence,
    val localDate: LocalDate,
)

/**
 * Snapshot of existing deduplication keys and active consent kinds supplied to [LiveMomentPolicy.decide].
 *
 * Defaults to empty sets (fail-closed: no consent).
 */
data class LiveMomentState(
    val announcedDedupKeys: Set<String> = emptySet(),
    val consentedKinds: Set<LiveConsentKind> = emptySet(),
)
