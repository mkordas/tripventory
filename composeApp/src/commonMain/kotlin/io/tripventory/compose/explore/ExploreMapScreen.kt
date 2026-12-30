package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.lens.AroundMeLensChip
import io.tripventory.compose.explore.lens.AroundMeResults
import io.tripventory.compose.explore.lens.AroundMeSession
import io.tripventory.compose.explore.lens.HuntLensBackLink
import io.tripventory.compose.explore.lens.huntLensCounts
import io.tripventory.compose.explore.lens.SurpriseMe
import io.tripventory.compose.explore.lens.aroundMeZoom
import io.tripventory.compose.explore.lens.uncollectedPlaceIds
import io.tripventory.compose.OneShotLocationResult
import io.tripventory.compose.rememberOneShotLocation
import io.tripventory.compose.explore.lens.DreamMapLens
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.explore.ExploreAreaLink
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A small minimum leaves a usable map with expanded filters; the outer list may then scroll. */
internal fun exploreWidePaneHeight(routeContentHeight: Dp?, windowHeight: Dp, precedingContent: Dp, boundedHeight: Dp?): Dp {
    if (routeContentHeight == null && boundedHeight != null) return boundedHeight.coerceAtMost(1140.dp)
    val desired = ((routeContentHeight ?: windowHeight) - precedingContent).coerceIn(320.dp, 1140.dp)
    return if (boundedHeight != null) minOf(desired, boundedHeight) else desired
}

/**
 * Primary map-first Explore experience (`TV-808`):
 * - Wide screens: interactive ATLAS map beside the synchronized counter + place list pane.
 * - Phone screens: interactive map with a three-stop draggable/expandable sheet (`PEEK` / `HALF` / `FULL`).
 * - Full-list mode works with the map hidden and exposes unmapped places cleanly.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreMapScreen(
    viewModel: ExploreViewModel,
    api: TravelDataApi,
    placeCatalogue: PlaceOfflineCatalogue?,
    airportCatalogue: AirportOfflineCatalogue? = null,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    active: Boolean,
    onOpenEntity: (String) -> Unit,
    onCheckIn: (String) -> Unit,
    initialAreaLink: ExploreAreaLink? = null,
    searchEditorObscured: Boolean = false,
    refreshOfflineQueue: suspend () -> Unit = {},
    sharedStore: ExploreStateStore? = null,
    onOpenCandidatePreview: (() -> Unit)? = null,
    ledgerFlights: LedgerFlights? = null,
