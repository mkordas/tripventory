package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.overview.FirstAtlasEntry
import io.tripventory.compose.overview.firstAtlasEntryVisible
import io.tripventory.shared.domain.DashboardDisplayState
import io.tripventory.shared.domain.DashboardUiState

/** Only allocate a lazy-list item when there is a visible state or notice. */
internal fun dashboardOverviewPanelVisible(state: DashboardUiState, disconnected: Boolean = false): Boolean = when (state.displayState) {
    DashboardDisplayState.LOADING, DashboardDisplayState.ERROR_NO_CACHE, DashboardDisplayState.EMPTY -> true
    else -> state.summary?.let {
        (state.errorMessage != null && !disconnected) || (it.partialAirDistance && it.flightsMissingDistance > 0)
    } == true
}

/** Route-level lazy item shared by the first-atlas and returning-traveller layouts. */
internal fun androidx.compose.foundation.lazy.LazyListScope.overviewDashboardItem(
    dashboardState: DashboardUiState,
    strings: UiStrings,
    controller: AppSessionController,
    navigate: (io.tripventory.shared.domain.AppRoute) -> Unit,
    navigateTo: (AppDestination) -> Unit,
    firstAtlasDismissed: androidx.compose.runtime.MutableState<Boolean>,
    preferences: com.russhwolf.settings.Settings,
    accountNamespace: String,
    offersVoiceEntry: Boolean,
    viewportHeight: androidx.compose.ui.unit.Dp,
    funnelTelemetry: io.tripventory.shared.telemetry.FunnelTelemetryController,
    needsConsentPrompt: () -> Boolean,
    disconnected: Boolean,
) {
    if (dashboardOverviewPanelVisible(dashboardState, disconnected)) item {
        DashboardOverviewPanel(
            dashboardState = dashboardState,
            strings = strings,
            onRetryDashboard = { controller.launchLoads(listOf(AppLoad.DASHBOARD)) },
            onOpenPlaces = { navigateTo(AppDestination.EXPLORE) },
            onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
            onOpenFlightImport = { navigate(io.tripventory.shared.domain.AppRoute.FlightImport) },
            firstAtlasDismissed = firstAtlasDismissed.value,
            onDismissFirstAtlas = {
                firstAtlasDismissed.value = true
                preferences.putBoolean("tripventory.first_atlas.dismissed.$accountNamespace", true)
                funnelTelemetry.onOnboardingDismissed()
            },
            onStartVoiceStory = if (offersVoiceEntry) {
                { navigate(io.tripventory.shared.domain.AppRoute.TravelStory(startVoice = true)) }
            } else null,
            onStartTextStory = { navigate(io.tripventory.shared.domain.AppRoute.TravelStory()) },
            viewportHeight = viewportHeight,
            onFirstAtlasPresented = { funnelTelemetry.onOnboardingSourceChooserShown(isFirstRunFlow = true) },
            telemetryConsentSlot = {
                if (funnelTelemetry.capability.enabled && needsConsentPrompt()) {
                    io.tripventory.compose.telemetry.FunnelOnboardingConsentCard(
                        onAllow = { funnelTelemetry.optIn() },
                        onDecline = { funnelTelemetry.decline() }
                    )
                }
            }
        )
    }
}

/**
 * Dashboard states around the Overview travel card (TV-032, TV-035, TV-066): the loading and error cards, the first-run
 * invitation and the refresh and partial-distance banners. The figures, the month chart and the year choice live in the
 * travel card itself; transport activities have their own screen and are never mixed with air distance.
 */
@Composable
internal fun DashboardOverviewPanel(
    dashboardState: DashboardUiState,
    strings: UiStrings,
    onRetryDashboard: () -> Unit,
    onOpenPlaces: () -> Unit,
    onOpenFlights: () -> Unit,
    onOpenFlightImport: () -> Unit,
    firstAtlasDismissed: Boolean,
    onDismissFirstAtlas: () -> Unit,
    telemetryConsentSlot: @Composable () -> Unit = {},
    onFirstAtlasPresented: () -> Unit = {},
    onStartVoiceStory: (() -> Unit)? = null,
    onStartTextStory: (() -> Unit)? = null,
    viewportHeight: androidx.compose.ui.unit.Dp = 844.dp,
    modifier: Modifier = Modifier
) {
    val disconnected = OfflineMode.disconnected.collectAsState().value
    Column(
        modifier = modifier.fillMaxWidth().testTag("dashboard-overview"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (disconnected && dashboardState.summary == null) {
            Text(strings.text(UiText.STATE_NO_COPY), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        when (dashboardState.displayState) {
            DashboardDisplayState.LOADING -> {
                LoadingState(modifier = Modifier.testTag("dashboard-loading"))
            }

            DashboardDisplayState.ERROR_NO_CACHE -> {
                RetryState(
                    error = UserFacingError(dashboardState.errorMessage ?: strings.text(UiTextWorld.DASHBOARD_ERROR)),
                    onRetry = onRetryDashboard,
                    modifier = Modifier.testTag("dashboard-error")
                )
            }

            DashboardDisplayState.EMPTY -> {
                if (firstAtlasEntryVisible(dashboardState, firstAtlasDismissed)) {
                    FirstAtlasEntry(
                        onImportFlights = onOpenFlightImport,
                        onAddFlight = onOpenFlights,
                        onMarkPlace = onOpenPlaces,
                        onSkip = onDismissFirstAtlas,
                        telemetryConsentSlot = telemetryConsentSlot,
                        onPresented = onFirstAtlasPresented,
                        onStartVoiceStory = onStartVoiceStory,
                        onStartTextStory = onStartTextStory,
                        viewportHeight = viewportHeight
                    )
                } else if (firstAtlasDismissed) {
                    DashboardEmptyActions(
                        strings = strings,
                        onOpenFlights = onOpenFlights,
                        onOpenPlaces = onOpenPlaces
                    )
                }
            }

            DashboardDisplayState.READY,
            DashboardDisplayState.PARTIAL,
            DashboardDisplayState.READY_WITH_REFRESH_ERROR,
            DashboardDisplayState.PARTIAL_WITH_REFRESH_ERROR -> {
                val summary = dashboardState.summary
                if (summary != null) {
                    if (dashboardState.errorMessage != null && !disconnected) {
                        DashboardRefreshErrorBanner(
                            strings = strings,
                            onRetry = onRetryDashboard
                        )
                    }
                    if (summary.partialAirDistance && summary.flightsMissingDistance > 0) {
                        DashboardPartialBanner(
                            missingSegments = summary.flightsMissingDistance,
                            strings = strings
                        )
                    }
                }
            }
        }
    }
}

/** After the first-atlas entry is skipped, keep the two existing ways to start recording travel. */
@Composable
private fun DashboardEmptyActions(
    strings: UiStrings,
    onOpenFlights: () -> Unit,
    onOpenPlaces: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag("dashboard-empty-actions"),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onOpenFlights,
            modifier = Modifier.testTag("dashboard-empty-add-flight")
        ) {
            Text(strings.text(UiTextWorld.DASHBOARD_OPEN_FLIGHTS))
        }
        OutlinedButton(
            onClick = onOpenPlaces,
            modifier = Modifier.testTag("dashboard-empty-open-places")
        ) {
            Text(strings.text(UiTextWorld.DASHBOARD_OPEN_PLACES))
        }
    }
}

@Composable
private fun DashboardRefreshErrorBanner(
    strings: UiStrings,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("dashboard-refresh-error")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.text(UiTextWorld.DASHBOARD_REFRESH_ERROR),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag("dashboard-retry")
            ) {
                Text(strings.text(UiTextWorld.DASHBOARD_RETRY))
            }
        }
    }
}

@Composable
private fun DashboardPartialBanner(
    missingSegments: Int,
    strings: UiStrings
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().testTag("dashboard-partial-banner")
    ) {
        Text(
            text = strings.text(UiTextWorld.DASHBOARD_PARTIAL_BANNER, missingSegments),
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

