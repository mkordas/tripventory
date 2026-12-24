package io.tripventory.shared.livemoments

/**
 * Live moment kinds defined by the Live Moments contract (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * Only [NEW_COUNTRY] and [COLLECTION_MILESTONE] carry permanent deduplication keys that survive
 * soft deletion of the moment and its source fact; only account erasure removes them.
 */
enum class LiveMomentKind(val isPermanent: Boolean) {
    AT_ATTRACTION(isPermanent = false),
    ARRIVED_CITY(isPermanent = false),
    LANDED(isPermanent = false),
    UPCOMING_COUNTRY(isPermanent = false),
    NEW_COUNTRY(isPermanent = true),
    COLLECTION_MILESTONE(isPermanent = true),
}

/**
 * Per-circle live sharing consent kinds (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * [UPCOMING] and [NOTIFICATION_DETAIL] are off by default even when other kinds are enabled.
 * [NOTIFICATION_DETAIL] only controls push notification text and never authorizes any moment kind.
 */
enum class LiveConsentKind {
    PLACES,
    FLIGHTS,
    COLLECTIBLES,
    UPCOMING,
    NOTIFICATION_DETAIL,
}

/**
 * Maps a [LiveMomentKind] to the [LiveConsentKind] required to announce it.
 */
fun consentKindOf(kind: LiveMomentKind): LiveConsentKind = when (kind) {
    LiveMomentKind.AT_ATTRACTION, LiveMomentKind.ARRIVED_CITY -> LiveConsentKind.PLACES
    LiveMomentKind.LANDED -> LiveConsentKind.FLIGHTS
    LiveMomentKind.UPCOMING_COUNTRY -> LiveConsentKind.UPCOMING
    LiveMomentKind.NEW_COUNTRY, LiveMomentKind.COLLECTION_MILESTONE -> LiveConsentKind.COLLECTIBLES
}
