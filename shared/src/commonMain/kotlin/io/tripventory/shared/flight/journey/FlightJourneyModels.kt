package io.tripventory.shared.flight.journey

const val LIVE_POSITION_FRESHNESS_SECONDS = 300L

/** Explicit epistemic provenance of the rendered aircraft position and path. */
enum class PositionSource {
    /** Recent live aircraft observation from a tracking provider (freshness <= 5 min). */
    LIVE_OBSERVED,
    /** Real observation whose age exceeds the live freshness threshold. */
    LAST_KNOWN,
    /** Schedule-based great-circle position estimate; no live telemetry available. */
    ESTIMATED,
    /** Completed flight backed by a recorded historical trajectory. */
    RECORDED_TRAJECTORY,
    /** Completed flight without recorded track; drawn as great-circle route estimate. */
    ESTIMATED_HISTORICAL_ROUTE,
    /** Insufficient data (cancelled, date-only without times, missing coordinates). */
    UNAVAILABLE
}

/** Operational/kinematic phase of a flight journey. */
enum class FlightJourneyPhase {
    SCHEDULED,
    BOARDING,
    DEPARTED,
    CLIMBING,
    CRUISING,
    DESCENDING,
    APPROACHING,
    LANDED,
    DIVERTED,
    DELAYED,
    CANCELLED,
    UNKNOWN
}

/** Method used to calculate traveled/remaining distances. */
enum class DistanceBasis {
    RECORDED_TRACK,
    GREAT_CIRCLE_FROM_OBSERVED,
    SCHEDULE_ESTIMATE,
    UNAVAILABLE
}
