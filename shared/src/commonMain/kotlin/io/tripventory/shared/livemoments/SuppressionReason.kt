package io.tripventory.shared.livemoments

/**
 * Reason a candidate [LiveEvent] was suppressed by [LiveMomentPolicy.decide].
 *
 * Values correspond one-to-one with the seven ordered eligibility rules in
 * `docs/architecture/LIVE_MOMENTS.md`.
 */
enum class SuppressionReason {
    NOT_LIVE_ORIGIN,
    CLOCK_SKEW,
    STALE_OCCURRENCE,
    SYNC_REPLAY,
    LOW_CONFIDENCE,
    DUPLICATE,
    NO_CONSENT,
}

/**
 * Result of evaluating a candidate [LiveEvent] against [LiveMomentState].
 */
sealed interface LiveMomentDecision {
    /** Event passed all seven rules and should be recorded under [dedupKey]. */
    data class Eligible(val dedupKey: String) : LiveMomentDecision

    /** Event was rejected by the first failing rule with [reason]. */
    data class Suppressed(val reason: SuppressionReason) : LiveMomentDecision
}
