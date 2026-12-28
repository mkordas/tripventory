package io.tripventory.compose

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import io.tripventory.compose.fingerprint.TravelFingerprintScreen
import io.tripventory.compose.fingerprint.travelFingerprintItem

/** What the route host needs of the Travel Fingerprint: its place on the Overview and its full view. */
internal fun LazyListScope.overviewFingerprint(visible: Boolean) {
    if (visible) travelFingerprintItem()
}

@Composable
internal fun FingerprintRoute() = TravelFingerprintScreen()
