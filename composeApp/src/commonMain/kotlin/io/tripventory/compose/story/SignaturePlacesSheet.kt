package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.shared.api.SignaturePlaceSuggestionDto
import kotlinx.coroutines.launch

/**
 * Memory-recovery sheet for Signature Places (OD-62, §5, §10).
 * - Uses brand blue before confirmation (never green) and supports one-tap Add/Remove/Restore
 *   plus bulk Select all / Clear all.
 * - Wrapped in [DisableSelection] so Compose Web never registers popup controls with the outer
 *   selection root (`layouts are not part of the same hierarchy`), reads `LocalFocusManager.current`
 *   INSIDE `ModalBottomSheet`, and awaits `sheetState.hide()` before calling `onDismiss()`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SignaturePlacesSheet(
    suggestions: List<SignaturePlaceSuggestionDto>,
    onToggle: (suggestionKey: String) -> Unit,
    onAcceptAll: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var closing by remember { mutableStateOf(false) }

    DisableSelection {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = scheme.background,
            modifier = Modifier.testTag("signature-places-sheet")
        ) {
            val focus = LocalFocusManager.current
            fun leave() {
                if (closing) return
                closing = true
                focus.clearFocus(force = true)
                scope.launch {
                    sheetState.hide()
                    if (!sheetState.isVisible) onDismiss() else closing = false
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = strings.text(UiTextStory.SUGGESTIONS_TITLE),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = strings.text(UiTextStory.SUGGESTIONS_SUBTITLE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { focus.clearFocus(force = true); onAcceptAll() },
                        enabled = !closing,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("signature-accept-all")
                    ) { Text(strings.text(UiTextStory.SUGGESTIONS_ACCEPT_ALL)) }
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onClearAll() },
                        enabled = !closing,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("signature-clear-all")
                    ) { Text(strings.text(UiTextStory.SUGGESTIONS_CLEAR_ALL)) }
                }

                suggestions.forEach { item ->
                    val selected = item.selected && !item.rejected
                    val fallbackCategory = storyArtCategoryFor("ATTRACTION", null, item.targetName)
                    val actionLabel = when {
                        selected -> strings.text(UiTextStory.REVIEW_REMOVE)
                        item.rejected -> strings.text(UiTextStory.REVIEW_RESTORE)
                        else -> strings.text(UiTextStory.SUGGESTIONS_ADD)
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (selected) scheme.primaryContainer else scheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (selected) scheme.primary else scheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("signature-item-${item.suggestionKey}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Canonical PlaceArt (honest heritage/landmark emblem fallback when dedicated SVG vector is absent).
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = scheme.surfaceContainerHigh,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    io.tripventory.compose.art.PlaceArt(
                                        artKey = item.artSlug,
                                        category = fallbackCategory,
                                        state = if (selected) io.tripventory.compose.art.InkState.WANT else io.tripventory.compose.art.InkState.GHOST,
                                        size = 38.dp,
                                        darkTheme = true,
                                        plateBackground = false
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.targetName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurface
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    item.destinationFlagEmoji?.takeIf { it.isNotBlank() }?.let { flag ->
                                        TripFlagRow(listOf(flag), emojiSize = 14.sp)
                                    }
                                    Text(
                                        text = "${item.destinationName} · ${item.rationale}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!selected && !item.rejected) {
                                FilledTonalButton(
                                    onClick = { focus.clearFocus(force = true); onToggle(item.suggestionKey) },
                                    enabled = !closing,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("signature-toggle-${item.suggestionKey}")
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(text = actionLabel, modifier = Modifier.padding(start = 4.dp))
                                }
                            } else {
                                TextButton(
                                    onClick = { focus.clearFocus(force = true); onToggle(item.suggestionKey) },
                                    enabled = !closing,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("signature-toggle-${item.suggestionKey}")
                                ) {
                                    Text(
                                        text = actionLabel,
                                        color = if (selected) scheme.primary else scheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = ::leave,
                    enabled = !closing,
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp).heightIn(min = 48.dp).testTag("signature-done")
                ) {
                    Text(strings.text(UiTextStory.SUGGESTIONS_DONE))
                }
            }
        }
    }
}
