package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.welcome_language
import io.tripventory.shared.domain.AppRoute
import org.jetbrains.compose.resources.painterResource



// The iOS host consumes the software-keyboard inset once at its root. Raw
// asPaddingValues() reads do not inherit that consumption; exclude the IME here
// only on a host that has already resized, preserving Android/Web/JVM behavior.
internal val LocalRootHandlesImeInsets = staticCompositionLocalOf { false }

@Composable
internal fun appRouteSafeInsets(): PaddingValues {
    val safeDrawing = WindowInsets.safeDrawing
    return if (LocalRootHandlesImeInsets.current) safeDrawing.exclude(WindowInsets.ime).asPaddingValues()
    else safeDrawing.asPaddingValues()
}

internal enum class AppDestination(val labelKey: String) {
    OVERVIEW(UiText.NAV_OVERVIEW),
    FLIGHTS(UiText.NAV_FLIGHTS),
    ROAD_TRIPS(UiText.NAV_ROAD_TRIPS),
    EXPLORE(UiText.NAV_EXPLORE),
    ACHIEVEMENTS(UiText.NAV_ACHIEVEMENTS),
    ALBUM(UiTextWorld.EXPLORE_TAB_ALBUM);
}

internal fun AppDestination.route(): AppRoute = when (this) {
    AppDestination.OVERVIEW -> AppRoute.Overview
    AppDestination.FLIGHTS -> AppRoute.Flights
    AppDestination.ROAD_TRIPS -> AppRoute.RoadTrips
    AppDestination.EXPLORE -> AppRoute.Explore()
    AppDestination.ALBUM -> AppRoute.StampAlbum()
    AppDestination.ACHIEVEMENTS -> AppRoute.Achievements
}

internal fun AppRoute.destination(): AppDestination = when (this) {
    AppRoute.Overview, AppRoute.MappaMundi -> AppDestination.OVERVIEW
    AppRoute.Flights, is AppRoute.FlightsCollection, is AppRoute.AircraftPassport, AppRoute.FlightImport, is AppRoute.FlightDetail, is AppRoute.FlightJourney -> AppDestination.FLIGHTS
    AppRoute.RoadTrips, AppRoute.Logbook, is AppRoute.RoadTripDetail, is AppRoute.JourneyDetail -> AppDestination.ROAD_TRIPS
    is AppRoute.Explore -> when (section?.lowercase()) {
        "visits" -> AppDestination.ROAD_TRIPS
        "countries", "collections", "ledger", "country-memories" -> AppDestination.OVERVIEW
        "album" -> AppDestination.ALBUM
        else -> AppDestination.EXPLORE
    }
    is AppRoute.StampAlbum -> AppDestination.ALBUM
    is AppRoute.EntityCard -> if (album != null) AppDestination.ALBUM else AppDestination.EXPLORE
    is AppRoute.CountryProfile -> AppDestination.EXPLORE
    AppRoute.Achievements, is AppRoute.WrappedJourney, is AppRoute.WrappedWorldmark, is AppRoute.WrappedStory -> AppDestination.ACHIEVEMENTS
    is AppRoute.FlyTogether -> AppDestination.FLIGHTS
    AppRoute.Trash, is AppRoute.TravelStory, is AppRoute.Settings, is AppRoute.SharedSnapshot, is AppRoute.LiveOdyssey -> AppDestination.OVERVIEW
}

/** Country Memories shares Overview navigation, but not its atlas, widgets or scroll state. */
internal fun AppRoute.isCountryMemoriesRoute(): Boolean =
    this is AppRoute.Explore && section.equals("country-memories", ignoreCase = true)

/** Legacy atlas widget links share Overview; the map and dedicated memories do not. */
internal fun AppRoute.showsOverviewAtlas(): Boolean =
    this == AppRoute.Overview ||
        (this is AppRoute.Explore && destination() == AppDestination.OVERVIEW && !isCountryMemoriesRoute())

/** Trips list, visits and recorded-trip detail share the same header capture. */
internal fun AppRoute.showsTripsHeaderCapture(): Boolean =
    this == AppRoute.RoadTrips || this is AppRoute.RoadTripDetail ||
        (this is AppRoute.Explore && section.equals("visits", ignoreCase = true))

internal data class AppChromeLayout(
    val focusedNarrowDetail: Boolean,
    val showGlobalHeader: Boolean,
    val showBottomNavigation: Boolean,
    val showFloatingCapture: Boolean,
    val showCaptureDock: Boolean,
    val showCaptureInDock: Boolean,
    val showFlightDetailHeaderCapture: Boolean,
    val showFlightDetailHeaderOptions: Boolean,
    val compactTopPadding: Boolean,
)

/**
 * Resolves shared shell chrome for the active route and viewport width.
 *
 * On narrow flight and place detail routes, suppress redundant global header, bottom navigation
 * and Quick Capture chrome so actual detail content dominates the first viewport while preserving
 * sync-conflict alerts and a reliable local back exit.
 */
internal fun resolveAppChromeLayout(
    route: AppRoute,
    expandedLayout: Boolean,
    hasSyncConflicts: Boolean,
    inWrappedStudio: Boolean,
    bodyWidthDp: Float,
    mainContentMaxWidthDp: Float,
): AppChromeLayout {
    val isSettings = route is AppRoute.Settings
    val isLogbook = route == AppRoute.Logbook
    val inFlightJourney = route is AppRoute.FlightJourney
    val isStoryTaskRoute = route == AppRoute.MappaMundi || route is AppRoute.TravelStory || route is AppRoute.JourneyDetail
    val selectedDestination = route.destination()
    val isExploreMapPhone = !expandedLayout &&
        selectedDestination == AppDestination.EXPLORE &&
        (route as? AppRoute.Explore)?.let {
            it.section == null || it.section.equals("map", ignoreCase = true)
        } == true
    val focusedNarrowDetail = !expandedLayout && (
        route == AppRoute.FlightImport ||
            route is AppRoute.FlightDetail ||
            route is AppRoute.AircraftPassport ||
            route is AppRoute.EntityCard ||
            route is AppRoute.CountryProfile
    )
    val captureInHeader = route.showsOverviewAtlas() || isLogbook || inFlightJourney ||
        route is AppRoute.StampAlbum ||
        route == AppRoute.Flights ||
        route is AppRoute.FlightsCollection ||
        route.showsTripsHeaderCapture() ||
        route == AppRoute.Achievements ||
        route is AppRoute.FlightDetail ||
        route is AppRoute.AircraftPassport ||
        route is AppRoute.CountryProfile ||
        selectedDestination == AppDestination.EXPLORE
    val suppressCapture = route == AppRoute.FlightImport || inWrappedStudio || focusedNarrowDetail || inFlightJourney || isStoryTaskRoute
    val showCaptureDock = !isSettings && (
        hasSyncConflicts || (!suppressCapture && !captureInHeader && bodyWidthDp < mainContentMaxWidthDp + 128f)
    )
    val showCaptureInDock = !suppressCapture && !captureInHeader
    val showFloatingCapture = !isSettings && !showCaptureDock && !captureInHeader && !suppressCapture
    return AppChromeLayout(
        focusedNarrowDetail = focusedNarrowDetail,
        showGlobalHeader = route != AppRoute.FlightImport && !isLogbook && !inFlightJourney && !isStoryTaskRoute && route !is AppRoute.FlightDetail && route !is AppRoute.AircraftPassport && route !is AppRoute.CountryProfile && !isExploreMapPhone && !focusedNarrowDetail,
        showBottomNavigation = !expandedLayout && !isSettings && !focusedNarrowDetail && !inFlightJourney && !isStoryTaskRoute,
        showFloatingCapture = showFloatingCapture,
        showCaptureDock = showCaptureDock,
        showCaptureInDock = showCaptureInDock,
        showFlightDetailHeaderCapture = route is AppRoute.FlightDetail && expandedLayout,
        showFlightDetailHeaderOptions = false,
        compactTopPadding = isLogbook || route == AppRoute.Flights || route is AppRoute.FlightsCollection || isExploreMapPhone || focusedNarrowDetail,
    )
}


internal data class AppListLayout(
    val compactTrips: Boolean,
    val padding: PaddingValues,
    val itemSpacing: Dp,
)

// Shared main-list spacing and safe-area treatment must agree with the shell chrome.
internal fun resolveAppListLayout(
    route: AppRoute,
    expandedLayout: Boolean,
    chrome: AppChromeLayout,
    isFirstRunOverview: Boolean,
    isExploreMapPhone: Boolean,
    safeInsets: PaddingValues,
): AppListLayout {
    val compactTrips = route == AppRoute.RoadTrips && !expandedLayout
    val horizontalPadding = when {
        compactTrips -> 14.dp
        isFirstRunOverview -> 0.dp
        chrome.focusedNarrowDetail -> 16.dp
        else -> 20.dp
    }
    // The shell column already clears the top inset for every route.
    val topPadding = if (compactTrips || chrome.compactTopPadding || isFirstRunOverview) 8.dp else 20.dp
    val bottomPadding = 20.dp +
        if (chrome.focusedNarrowDetail && !chrome.showCaptureDock) safeInsets.calculateBottomPadding() else 0.dp
    return AppListLayout(
        compactTrips = compactTrips,
        padding = PaddingValues(start = horizontalPadding, top = topPadding, end = horizontalPadding, bottom = bottomPadding),
        itemSpacing = if (compactTrips || route == AppRoute.Flights || isExploreMapPhone || chrome.focusedNarrowDetail || isFirstRunOverview) 8.dp else 16.dp,
    )
}

@Composable
internal fun AppDestinationIcon(destination: AppDestination) {
    when (destination) {
        AppDestination.OVERVIEW -> androidx.compose.material3.Icon(TripventoryIcons.Dashboard, contentDescription = null)
        AppDestination.FLIGHTS -> androidx.compose.material3.Icon(TripventoryIcons.Flight, contentDescription = null)
        AppDestination.ROAD_TRIPS -> androidx.compose.material3.Icon(TripventoryIcons.Route, contentDescription = null)
        AppDestination.EXPLORE -> androidx.compose.material3.Icon(TripventoryIcons.Public, contentDescription = null)
        AppDestination.ALBUM -> androidx.compose.material3.Icon(TripventoryIcons.Album, contentDescription = null)
        AppDestination.ACHIEVEMENTS -> androidx.compose.material3.Icon(TripventoryIcons.Trophy, contentDescription = null)
    }
}

@Composable
internal fun LanguagePicker(
    selectedCode: String,
    displayLanguage: UiLanguage,
    strings: UiStrings,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        val current = if (selectedCode == UiLanguages.SYSTEM) strings.text(UiText.LANGUAGE_SYSTEM) else displayLanguage.nativeName
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.testTag("welcome-language"),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Icon(painterResource(Res.drawable.welcome_language), "${strings.text(UiText.LANGUAGE)}: $current")
            Spacer(Modifier.width(8.dp))
            Text(displayLanguage.code.uppercase(), style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {androidx.compose.foundation.text.selection.DisableSelection {
            DropdownMenuItem(
                text = { Text(strings.text(UiText.LANGUAGE_SYSTEM)) },
                onClick = { onSelected(UiLanguages.SYSTEM); expanded = false }
            )
            UiLanguages.supported.forEach { language ->
                DropdownMenuItem(
                    text = { Text(language.nativeName) },
                    onClick = { onSelected(language.code); expanded = false }
                )
            }
        }}
    }
}

@Composable
internal fun MessageCard(message: String, strings: UiStrings, isError: Boolean, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(message, modifier = Modifier.weight(1f), color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = onDismiss) { Text(uiText(UiText.DISMISS)) }
        }
    }
}


@Composable
internal fun TripsViewPicker(visits: Boolean, navigate: (AppRoute) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.foundation.layout.Row(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        listOf(false, true).forEach { history ->
            androidx.compose.material3.FilterChip(
                selected = visits == history,
                onClick = {
                    focus.clearFocus(force = true)
                    navigate(if (history) AppRoute.Explore("visits") else AppRoute.RoadTrips)
                },
                label = { Text(strings.text(if (history) UiTextWorld.VISIT_HISTORY else UiTextWorld.TRIPS_TAB_JOURNEYS)) },
                modifier = Modifier.testTag(if (history) "trips-visits" else "trips-journeys"),
            )
        }
    }
}

/** Trailing Quick Capture and Settings actions in the global header, keeping sibling route order and semantics identical. */
@Composable
internal fun GlobalHeaderActions(
    route: AppRoute,
    selectedDestination: AppDestination,
    expandedLayout: Boolean,
    inWrappedStudio: Boolean,
    isFirstRunOverview: Boolean,
    strings: UiStrings,
    onQuickCapture: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (selectedDestination == AppDestination.EXPLORE) {
            FilledTonalButton(
                onClick = onQuickCapture,
                modifier = Modifier.heightIn(min = 48.dp)
                    .testTag("global-quick-capture"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.text(UiTextQuickCapture.ACTION),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
        if (route is AppRoute.StampAlbum || route == AppRoute.Flights || route.showsTripsHeaderCapture() ||
            (route == AppRoute.Achievements && !inWrappedStudio)) {
            IconButton(
                onClick = onQuickCapture,
                modifier = Modifier.testTag("global-quick-capture")
            ) {
                Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
            }
        }
        if (route.showsOverviewAtlas() && !isFirstRunOverview) {
            OverviewQuickCaptureAction(strings, onQuickCapture)
        }
        if (!expandedLayout) {
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("navigation-options")
            ) {
                Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
            }
        }
    }
}
