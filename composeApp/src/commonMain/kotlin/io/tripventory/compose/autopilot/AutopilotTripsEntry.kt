package io.tripventory.compose.autopilot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.autopilot.AutopilotConsentMatrix
import io.tripventory.shared.autopilot.AutopilotProfile
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.RadarCandidate

/** Shared lightweight reactive UI holder keeping Trips, Overview, and Settings synchronized without bloating App.kt. */
object AutopilotUiState {
    var active by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var showLiveCockpit by mutableStateOf(false)
    var selectedProfile by mutableStateOf(AutopilotProfile.SMART)
    var consents by mutableStateOf(AutopilotConsentMatrix())
    var prefs by mutableStateOf(AutopilotPreferencesDto())
    var tripTitle by mutableStateOf("Lake Garda & Alps")
    var suppressedCount by mutableStateOf(0)
    var lastExportJson by mutableStateOf<String?>(null)
    var lastTogetherNote by mutableStateOf<String?>(null)
    var incognitoPreset by mutableStateOf<IncognitoPreset?>(null)

    /** Reset all session-visible state on sign-out / account switch. */
    fun resetForSignOut() {
        active = false
        paused = false
        showLiveCockpit = false
        consents = AutopilotConsentMatrix()
        prefs = AutopilotPreferencesDto()
        lastExportJson = null
        lastTogetherNote = null
        incognitoPreset = null
    }
}

@Composable
fun AutopilotTripsEntry(
    strings: UiStrings,
    isWebPlatform: Boolean = true,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        AutopilotHubCard(
            strings = strings,
            isWebPlatform = isWebPlatform,
            isActive = AutopilotUiState.active,
            isPaused = AutopilotUiState.paused,
            selectedProfile = AutopilotUiState.selectedProfile,
            consents = AutopilotUiState.consents,
            onSelectProfile = { AutopilotUiState.selectedProfile = it },
            onSaveConsents = { matrix ->
                AutopilotUiState.consents = matrix
                if (matrix.anyActive) {
                    AutopilotUiState.active = true
                    AutopilotUiState.paused = false
                }
            },
            onOpenLiveTrip = { AutopilotUiState.showLiveCockpit = true },
            onTogglePause = { AutopilotUiState.paused = !AutopilotUiState.paused },
            onFinish = {
                AutopilotUiState.active = false
                AutopilotUiState.paused = false
                AutopilotUiState.showLiveCockpit = false
            }
        )
        if (AutopilotUiState.showLiveCockpit) {
            Spacer(Modifier.height(12.dp))
            LiveTripScreen(
                strings = strings,
                tripTitle = AutopilotUiState.tripTitle,
                isLive = AutopilotUiState.active,
                isPaused = AutopilotUiState.paused,
                segments = emptyList<AutopilotSegment>(),
                samples = emptyList<AutopilotSample>(),
                discoveries = emptyList<ConfirmedDiscoveryFact>(),
                nearbyCandidates = emptyList<RadarCandidate>(),
                onTogglePause = { AutopilotUiState.paused = !AutopilotUiState.paused },
                onBack = { AutopilotUiState.showLiveCockpit = false },
                onSaveWant = {},
                onUndoDiscovery = {},
                onExportReelJson = { AutopilotUiState.lastExportJson = it },
                onCreateTogetherLink = { AutopilotUiState.lastTogetherNote = "ONLY_ME -> Expiring link requested" },
                onSplitSegment = {},
                onMergePrevious = {},
                onTogglePrivate = {},
                modifier = Modifier.fillMaxWidth().height(560.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}
