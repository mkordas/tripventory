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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.api.SignaturePlaceSuggestionDto

/**
 * Memory-recovery sheet for Signature Places (OD-62, §5, §10).
 * Uses brand blue (`#879CF3`) before confirmation — never green — and supports one-tap remove/restore
 * plus bulk Accept all / Clear all.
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
    val focus = LocalFocusManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // This sheet owns a separate popup layout; do not register its controls with the outer selection root.
    DisableSelection {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = scheme.background,
            modifier = Modifier.testTag("signature-places-sheet")
        ) {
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
                    color = scheme.onBackground
                )
                Text(
                    text = strings.text(UiTextStory.SUGGESTIONS_SUBTITLE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { focus.clearFocus(force = true); onAcceptAll() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("signature-accept-all")
                    ) { Text(strings.text(UiTextStory.SUGGESTIONS_ACCEPT_ALL)) }
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onClearAll() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("signature-clear-all")
                    ) { Text(strings.text(UiTextStory.SUGGESTIONS_CLEAR_ALL)) }
                }

                suggestions.forEach { item ->
                    val selected = item.selected && !item.rejected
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
                            // Canonical PlaceArt (honest category fallback when dedicated SVG vector is absent).
                            Box(modifier = Modifier.size(48.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = scheme.surfaceContainerHigh,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        io.tripventory.compose.art.PlaceArt(
                                            artKey = item.artSlug,
                                            category = io.tripventory.compose.icons.CollectibleCategory.fromPlaceCode(item.categoryCode)
                                                ?: io.tripventory.compose.icons.CollectibleCategory.UNESCO,
                                            state = if (selected) io.tripventory.compose.art.InkState.WANT else io.tripventory.compose.art.InkState.GHOST,
                                            size = 38.dp,
                                            darkTheme = true,
                                            plateBackground = false
                                        )
                                    }
                                }
                                item.destinationFlagEmoji?.let { flag ->
                                    Text(
                                        text = flag,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.align(Alignment.BottomEnd)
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
                                Text(
                                    text = item.destinationName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = { focus.clearFocus(force = true); onToggle(item.suggestionKey) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("signature-toggle-${item.suggestionKey}")
                            ) {
                                Text(
                                    text = if (selected) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                                    color = if (selected) scheme.primary else scheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = { focus.clearFocus(force = true); onDismiss() },
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp).heightIn(min = 48.dp).testTag("signature-done")
                ) {
                    Text(strings.text(UiTextStory.SUGGESTIONS_DONE))
                }
            }
        }
    }
}
