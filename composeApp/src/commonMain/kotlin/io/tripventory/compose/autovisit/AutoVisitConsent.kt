package io.tripventory.compose.autovisit

import kotlinx.serialization.Serializable

/** What produced a fix. Each trigger has its own consent and its own evidence window; they are never mixed. */
@Serializable
enum class AutoVisitTrigger { FOREGROUND, GEOFENCE, TRIP_RECORDING }

/** How long Travel Mode stays on: to local midnight, 7 or 30 days, or until explicitly switched off (OD-40; default [WEEK]). */
enum class TravelModeDuration { TODAY, WEEK, MONTH, UNTIL_OFF }

/**
 * One consent epoch as registered with the server. [foreground] covers Explore while it is open and explicitly
 * recorded road trips; the background interval covers Travel Mode only. Neither implies the other.
 *
 * [revision] is compared across all of the owner's devices, so it is derived from the clock and always increases.
 */
@Serializable
data class AutoVisitConsent(
    val epochId: String,
    val revision: Long,
    val foreground: Boolean = false,
    val backgroundStartedAtMs: Long? = null,
    /** Exclusive end. For [untilOff] this is only the far bound the server requires, never shown as an expiry. */
    val backgroundEndsAtMs: Long? = null,
    val untilOff: Boolean = false,
) {
    fun travelModeActive(nowMs: Long): Boolean =
        backgroundStartedAtMs != null && backgroundEndsAtMs != null && nowMs in backgroundStartedAtMs until backgroundEndsAtMs

    fun permits(trigger: AutoVisitTrigger, atMs: Long): Boolean = when (trigger) {
        AutoVisitTrigger.FOREGROUND, AutoVisitTrigger.TRIP_RECORDING -> foreground
        AutoVisitTrigger.GEOFENCE -> travelModeActive(atMs)
    }
}

/** A place worth a one-tap confirmation. It is never evidence and never awards a visit. */
@Serializable
data class AutoVisitSuggestion(val id: String, val placeId: String, val detectedAtMs: Long)

/** Why Travel Mode cannot currently detect in the background; Explore detection in the foreground still works. */
enum class TravelModeStatus {
    OFF,
    ACTIVE,
    PRECISE_LOCATION_REQUIRED,
    BACKGROUND_LOCATION_REQUIRED,
    /** Travel Mode never runs without its visible status notification. */
    NOTIFICATIONS_REQUIRED,
    LOCATION_DISABLED,
    /** The system refused to start a bounded location burst from the background. */
    BACKGROUND_START_DENIED,
    /** Nothing could be planned (for example after a restart with no location); opening the app re-plans. */
    REOPEN_APP,
    UNSUPPORTED,
}

/** The first server-accepted automatic visit for a place, ready for the ink-in moment. */
data class AutoVisitArrival(
    val detectionId: String,
    val visitId: String,
    val activityId: String,
    val placeId: String,
    val localDate: String,
)

data class AutoVisitSnapshot(
    val consent: AutoVisitConsent? = null,
    val travelMode: TravelModeStatus = TravelModeStatus.OFF,
    /** Another device's newer consent replaced this one; nothing is detected until it is switched on again. */
    val needsRenewal: Boolean = false,
    val suggestions: List<AutoVisitSuggestion> = emptyList(),
    val suppressedPlaceIds: Set<String> = emptySet(),
    val arrivals: List<AutoVisitArrival> = emptyList(),
)
