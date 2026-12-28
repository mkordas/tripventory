package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.tripventory.shared.telemetry.FunnelTelemetryController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The signed-in account under the Overview title, with sign-out. */
@Composable
internal fun OverviewAccountRow(
    account: GoogleAccount?,
    provider: GoogleAuthProvider,
    funnelTelemetry: FunnelTelemetryController,
    scope: CoroutineScope,
    eraseMotion: suspend () -> Unit,
    onSignedOut: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(account?.email ?: account?.displayName ?: strings.text(UiText.AUTH_GOOGLE_ACCOUNT), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = {
            val boundary = funnelTelemetry.beginAccountBoundary()
            scope.launch {
                funnelTelemetry.withAccountBoundary(boundary) {
                    try {
                        runCatching { eraseMotion() }
                    } finally {
                        try { provider.signOut() } finally { onSignedOut() }
                    }
                }
            }
        }) { Text(strings.text(UiText.AUTH_SIGN_OUT)) }
    }
}
