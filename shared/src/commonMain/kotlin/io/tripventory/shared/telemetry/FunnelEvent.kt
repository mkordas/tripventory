package io.tripventory.shared.telemetry

/** Coarse product area for an allowlisted anonymous funnel event (TV-716 / TV-717). */
enum class FunnelEventGroup {
    ONBOARDING,
    IMPORT,
    FEATURE,
}

/**
 * Closed 15-event allowlist from docs/architecture/ANONYMOUS_FUNNELS.md (TV-716).
 *
 * Unknown names, candidate extensions, and extra payload fields are strictly rejected.
 * [FEATURE_SHARE_CREATED] and [FEATURE_OPENED_FOUNDER] are optional. Each stays disabled until explicitly approved in TV-718.
 */
enum class FunnelEvent(
    val wireName: String,
    val group: FunnelEventGroup,
    val optionalApprovalRequired: Boolean = false,
) {
    ONBOARDING_SHOWN("onboarding_shown", FunnelEventGroup.ONBOARDING),
    ONBOARDING_FIRST_FLIGHT_ADDED("onboarding_first_flight_added", FunnelEventGroup.ONBOARDING),
    ONBOARDING_FIRST_COUNTRY_MARKED("onboarding_first_country_marked", FunnelEventGroup.ONBOARDING),
    ONBOARDING_COMPLETED("onboarding_completed", FunnelEventGroup.ONBOARDING),
    IMPORT_STARTED("import_started", FunnelEventGroup.IMPORT),
    IMPORT_PREVIEW_SHOWN("import_preview_shown", FunnelEventGroup.IMPORT),
    IMPORT_COMMIT_SUCCEEDED("import_commit_succeeded", FunnelEventGroup.IMPORT),
    IMPORT_COMMIT_ABANDONED("import_commit_abandoned", FunnelEventGroup.IMPORT),
    FEATURE_OPENED_EXPLORE("feature_opened_explore", FunnelEventGroup.FEATURE),
    FEATURE_OPENED_SETS("feature_opened_sets", FunnelEventGroup.FEATURE),
    FEATURE_OPENED_FLIGHTS("feature_opened_flights", FunnelEventGroup.FEATURE),
    FEATURE_OPENED_ROAD_TRIPS("feature_opened_road_trips", FunnelEventGroup.FEATURE),
    FEATURE_OPENED_WRAPPED("feature_opened_wrapped", FunnelEventGroup.FEATURE),
    FEATURE_SHARE_CREATED("feature_share_created", FunnelEventGroup.FEATURE, optionalApprovalRequired = true),
    FEATURE_OPENED_FOUNDER("feature_opened_founder", FunnelEventGroup.FEATURE, optionalApprovalRequired = true);

    /** Whether this event may be emitted or ingested under the current approval configuration. */
    fun isAllowed(shareEventApproved: Boolean = false, founderEventApproved: Boolean = false): Boolean = when (this) {
        FEATURE_SHARE_CREATED -> shareEventApproved
        FEATURE_OPENED_FOUNDER -> founderEventApproved
        else -> !optionalApprovalRequired
    }

    /** Produces the exact single-field JSON body `{"event":"<wireName>"}` with zero identifiers or metadata. */
    fun toStrictPayloadJson(): String = """{"event":"$wireName"}"""

    companion object {
        private val byWireName: Map<String, FunnelEvent> = entries.associateBy(FunnelEvent::wireName)

        /** Exact case-sensitive lookup; returns null for unknown names, whitespace, or unapproved candidate extensions. */
        fun fromWireName(raw: String): FunnelEvent? = byWireName[raw]
    }
}
