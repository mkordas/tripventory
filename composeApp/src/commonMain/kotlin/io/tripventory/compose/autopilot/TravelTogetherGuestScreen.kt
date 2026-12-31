package io.tripventory.compose.autopilot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.shared.api.PublicTravelTogetherViewDto

private sealed interface GuestShareState {
    data object Loading : GuestShareState
    data class Ready(val view: PublicTravelTogetherViewDto) : GuestShareState
    data object Unavailable : GuestShareState
}

/**
 * Public read-only Travel Together guest page (`#/together/<token>`, AP17, F14).
 *
 * Security & privacy invariants:
 * - Needs no sign-in and loads ZERO account data.
 * - Token travels ONLY in the `Tripventory-Together-Token` header via [AutopilotApi.readPublicShare].
 * - Uniform unavailable state on revoked, expired, malformed, or unknown tokens (no enumeration oracle).
 * - Never exposes raw GPS coordinates or grants inherited visits/TP.
 */
@Composable
fun TravelTogetherGuestScreen(
    token: String,
    strings: UiStrings,
    onClose: () -> Unit,
    apiOverride: AutopilotApi? = null,
    modifier: Modifier = Modifier
) {
    val api = remember(apiOverride) { apiOverride ?: KtorAutopilotApi.create(accessTokens = null) }
    var state by remember(token) { mutableStateOf<GuestShareState>(GuestShareState.Loading) }

    LaunchedEffect(token, api) {
        state = GuestShareState.Loading
        state = runCatching { api.readPublicShare(token) }
            .fold(
                onSuccess = { GuestShareState.Ready(it) },
                onFailure = { GuestShareState.Unavailable }
            )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp)
            .testTag("travel-together-guest-screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.text(UiTextAutopilot.TOGETHER_TITLE),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedButton(onClick = onClose, modifier = Modifier.testTag("together-guest-close")) {
                    Text(strings.text(io.tripventory.compose.UiText.COMMON_CANCEL))
                }
            }

            when (val current = state) {
                GuestShareState.Loading -> {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.testTag("together-guest-loading"))
                            Text("Loading shared journey…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                GuestShareState.Unavailable -> {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().testTag("together-guest-unavailable")
                    ) {
                        Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Shared trip unavailable",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "This Travel Together link may have expired, been revoked by its owner, or does not exist.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                is GuestShareState.Ready -> {
                    val view = current.view
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, TripventorySemanticColors.hub.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth().testTag("together-guest-ready")
                    ) {
                        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = view.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Text(
                                    text = view.note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            Text(
                                text = "Shared summaries (${view.segmentSummaries.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (view.segmentSummaries.isEmpty()) {
                                Text(
                                    text = "No public segments have been shared yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                view.segmentSummaries.forEachIndexed { idx, summary ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        modifier = Modifier.fillMaxWidth().testTag("together-guest-seg-$idx")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(humanizeEnumToken(summary.mode), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    "${summary.startLocalDate} → ${summary.endLocalDate}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                "${summary.distanceKm} km",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = TripventorySemanticColors.hub
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Private zones and exact GPS coordinates are omitted by design.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
