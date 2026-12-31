package io.tripventory.compose.explore.map

/** Whether large automatic downloads are fine now: Wi-Fi or a cable, without a data limit. */
internal expect fun onUnmeteredNetwork(): Boolean

/** Phones prepare maps for upcoming flights by default. A browser keeps little and may be someone else's. */
internal expect val offlineTripsByDefault: Boolean
