package io.tripventory.compose.autopilot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.shared.autopilot.AutopilotProfile

/**
 * Trips entry card wired strictly to the account-scoped [AutopilotAccountController].
 * Global `AutopilotUiState` singleton and hardcoded trip titles have been removed.
 * Opening the cockpit displays the full-screen root overlay mounted via [AutopilotRootOverlay].
 */
@Composable
fun AutopilotTripsEntry(
    strings: UiStrings,
    isWebPlatform: Boolean = true,
    modifier: Modifier = Modifier
) {
    val controller = LocalAutopilotController.current ?: return
    val offline = io.tripventory.compose.LocalOffline.current
    LaunchedEffect(controller, offline) {
        if (!offline) controller.ensureLoaded()
    }
    val selectedProfile = runCatching { AutopilotProfile.valueOf(controller.prefs.profile) }
        .getOrDefault(AutopilotProfile.SMART)

    Column(modifier = modifier.fillMaxWidth()) {
        AutopilotHubCard(
            strings = strings,
            isWebPlatform = isWebPlatform,
            isActive = controller.isRecordingActive,
            isPaused = controller.isPaused,
            selectedProfile = selectedProfile,
            consents = controller.consents,
            onSelectProfile = controller::selectProfile,
            onSaveConsents = controller::saveConsentsAndStart,
            onOpenLiveTrip = controller::openCockpit,
            onTogglePause = controller::togglePause,
            onFinish = controller::finishTrip
        )
        Spacer(Modifier.height(12.dp))
    }
}
