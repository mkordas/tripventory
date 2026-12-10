package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.DiscoveryPromptDto
import kotlinx.coroutines.launch

/**
 * TV-256 Discovery Inbox: dismissible Tier C questions derived from the user's flights. Answering a connection
 * prompt uses the existing stay override; everything else can only be opened or dismissed. Nothing is applied automatically.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoveryPromptsSection(
    api: FlightApi,
    refreshKey: Int,
    strings: UiStrings,
    onOpenFlight: ((String) -> Unit)? = null,
    onFlightChanged: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    onError: (String) -> Unit = {},
    onCountChanged: (Int) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var prompts by remember(api) { mutableStateOf<List<DiscoveryPromptDto>>(emptyList()) }
    var busyKey by remember(api) { mutableStateOf<String?>(null) }
    var radiusKm by remember(api) { mutableStateOf(100) }
    var nextRadiusKm by remember(api) { mutableStateOf<Int?>(null) }
    var loaded by remember(api) { mutableStateOf(false) }

    suspend fun reload() {
        runCatching { api.discoveryPrompts(radiusKm) }
            .onSuccess {
                prompts = it.prompts
                nextRadiusKm = it.nextRadiusKm
                loaded = true
                onCountChanged(it.prompts.size)
            }
            .onFailure { onError(strings.text(UiTextDiscovery.LOAD_FAILED)) }
    }

    LaunchedEffect(api, refreshKey, radiusKm) { reload() }

    // Nothing to ask and nothing wider to try (fewer than two flights, or not loaded): stay out of the way.
    if (!loaded || (prompts.isEmpty() && nextRadiusKm == null && radiusKm == 100)) return

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("discovery-prompts")
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextDiscovery.TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                strings.text(UiTextDiscovery.SUBTITLE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (prompts.isEmpty()) {
                if (radiusKm > 100) {
                    Text(
                        strings.text(UiTextDiscovery.NOTHING_MORE, radiusKm),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("discovery-nothing-more")
                    )
                }
                nextRadiusKm?.let { next ->
                    FilledTonalButton(
                        onClick = { radiusKm = next },
                        modifier = Modifier.testTag("discovery-ask-more")
                    ) { Text(strings.text(UiTextDiscovery.ASK_MORE, next)) }
                }
            }
            prompts.forEach { prompt ->
                val busy = busyKey == prompt.key
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().testTag("discovery-prompt-${prompt.kind.lowercase()}")
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(DiscoveryPromptLogic.message(strings, prompt), style = MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (DiscoveryPromptLogic.canAnswerStay(prompt)) {
                                listOf("COUNT" to UiTextDiscovery.ACTION_STAY, "TRANSIT" to UiTextDiscovery.ACTION_TRANSIT).forEach { (mode, label) ->
                                    FilledTonalButton(
                                        enabled = !busy,
                                        onClick = {
                                            busyKey = prompt.key
                                            scope.launch {
                                                runCatching { api.setFlightStayOverride(prompt.flightId, mode) }
                                                    .onSuccess {
                                                        onMessage(strings.text(UiTextDiscovery.SAVED_NOTICE))
                                                        onFlightChanged?.invoke()
                                                    }
                                                    .onFailure { onError(userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message) }
                                                reload()
                                                busyKey = null
                                            }
                                        },
                                        modifier = Modifier.testTag("discovery-answer-${mode.lowercase()}")
                                    ) { Text(strings.text(label)) }
                                }
                            } else if (onOpenFlight != null) {
                                OutlinedButton(
                                    onClick = { onOpenFlight(prompt.flightId) },
                                    modifier = Modifier.testTag("discovery-open-flight")
                                ) { Text(strings.text(UiTextDiscovery.ACTION_OPEN)) }
                            }
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    busyKey = prompt.key
                                    scope.launch {
                                        runCatching { api.dismissDiscoveryPrompt(prompt.key) }
                                            .onSuccess { onMessage(strings.text(UiTextDiscovery.DISMISSED_NOTICE)) }
                                            .onFailure { onError(userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message) }
                                        reload()
                                        busyKey = null
                                    }
                                },
                                modifier = Modifier.testTag("discovery-dismiss")
                            ) { Text(strings.text(UiTextDiscovery.ACTION_DISMISS)) }
                        }
                    }
                }
            }
        }
    }
}
