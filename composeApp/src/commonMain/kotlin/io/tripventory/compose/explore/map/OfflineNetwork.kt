package io.tripventory.compose.explore.map

/** Whether large automatic downloads are fine now: Wi-Fi or a cable, without a data limit. */
internal expect fun onUnmeteredNetwork(): Boolean

/** Automatic I/O is admitted only by a currently foreground application. */
internal expect fun offlineMapInForeground(): Boolean

/** Unknown, cellular (including mixed transports) and constrained paths never qualify. */
internal fun allowsAutomaticOfflineMaps(
    connected: Boolean,
    wifi: Boolean,
    wired: Boolean,
    cellular: Boolean,
    unmetered: Boolean,
    constrained: Boolean = false,
): Boolean = connected && (wifi || wired) && !cellular && unmetered && !constrained

/** Phones prepare maps for upcoming flights by default. A browser keeps little and may be someone else's. */
internal expect val offlineTripsByDefault: Boolean

/** Browser relay I/O is allowed only from its exact production origin; native clients use the pinned HTTPS URL. */
internal expect fun offlineMapRelayOriginAllowed(): Boolean
