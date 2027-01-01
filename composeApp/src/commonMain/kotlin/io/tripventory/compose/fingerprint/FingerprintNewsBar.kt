package io.tripventory.compose.fingerprint

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextFingerprint
import io.tripventory.compose.wrapped.StudioIconAction
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.delay

/** The Overview reveals news by itself when the piece is on screen, so the bar gives it a moment to do so. */
internal const val FINGERPRINT_BAR_DELAY = 1_200L
internal const val FINGERPRINT_BAR_TIME = 12_000L

/** Places that fill the screen with something of their own keep it. */
internal fun fingerprintBarBelongsOn(route: AppRoute): Boolean = when (route) {
    AppRoute.TravelFingerprint, is AppRoute.TravelStory, is AppRoute.JourneyDetail, is AppRoute.FlightJourney, is AppRoute.WrappedJourney,
    AppRoute.WrappedWorldmark, is AppRoute.SharedSnapshot, is AppRoute.LiveOdyssey -> false
    else -> true
}

/**
 * Offers the reveal right after a flight, a visit or an import brought new countries, wherever that was. It never takes the
 * screen or the focus. Left alone it goes away, and the Overview still keeps the reveal for later.
 */
@Composable
internal fun FingerprintNewsBar(route: AppRoute, dockHeight: Dp, waiting: Boolean) {
    val host = LocalTravelFingerprint.current ?: return
    val authorized = host.observeAuthorization()
    val offer = host.offer.takeIf { authorized } ?: return
    val piece = host.piece
    if (waiting || !fingerprintBarBelongsOn(route) || piece == null || piece.source !== host.source) return
    var due by remember(offer) { mutableStateOf(false) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(offer) {
        delay(FINGERPRINT_BAR_DELAY)
        due = true
        delay(accessibility?.calculateRecommendedTimeoutMillis(FINGERPRINT_BAR_TIME, containsText = true, containsControls = true) ?: FINGERPRINT_BAR_TIME)
        host.withdrawOffer()
    }
    if (!due) return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val large = LocalDensity.current.fontScale > 1.5f
    val name = offer.countryIds.singleOrNull()?.let(piece::indexOf)?.takeIf { it >= 0 }?.let { piece.countries[it].name }
    val words = if (name != null) strings.text(UiTextFingerprint.NEWS_ONE, name) else strings.text(UiTextFingerprint.NEWS_SEVERAL, offer.countryIds.size)

    @Composable
    fun Actions() {
        TextButton({ focus.clearFocus(force = true); host.navigate(AppRoute.TravelFingerprint) }, Modifier.heightIn(min = 48.dp).testTag("travel-fingerprint-bar-open")) {
            Text(strings.text(UiTextFingerprint.NEWS_SEE), fontWeight = FontWeight.SemiBold)
        }
        StudioIconAction(Icons.Filled.Close, strings.text(UiText.DISMISS), "travel-fingerprint-bar-close") { host.withdrawOffer() }
    }

    Popup(alignment = Alignment.BottomCenter, properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
        Surface(
            Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 16.dp + dockHeight).widthIn(max = 480.dp).fillMaxWidth()
                .testTag("travel-fingerprint-bar").semantics { liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), tonalElevation = 4.dp, shadowElevation = 10.dp,
        ) {
            Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(TripventoryIcons.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(words, Modifier.weight(1f).testTag("travel-fingerprint-bar-text"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!large) Actions()
                }
                if (large) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { Actions() }
            }
        }
    }
}
