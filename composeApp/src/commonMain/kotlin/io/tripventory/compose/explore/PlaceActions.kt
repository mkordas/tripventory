package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.InkState

/**
 * Shared Been / Want controls. Been opens the existing check-in; Want only changes intent.
 * List rows pass `detailed = false`. The entity page shows the optional fulfilment link and dream history.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceActions(
    model: PlaceActionModel,
    placeId: String,
    placeName: String,
    enabled: Boolean,
    detailed: Boolean,
    beenTestTag: String? = null,
    /** Entity card already knows a saved visit; keep the Been label in step with that card. */
    visitedOnCard: Boolean = false,
    closedHistory: List<io.tripventory.shared.api.WantEpisodeDto> = emptyList(),
    onBeen: () -> Unit,
    onWant: () -> Unit,
    onLink: (String) -> Unit,
    onUnlink: () -> Unit,
    onDeleteHistory: (String) -> Unit,
    onRetryConflict: (String) -> Unit,
    onDiscardConflict: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val stateLabel = when (model.ink) {
        InkState.GHOST -> strings.text(UiTextWorld.EXPLORE_STATE_NOT_BEEN)
        InkState.WANT -> strings.text(UiTextWorld.EXPLORE_STATE_WANT)
        InkState.INKED -> strings.text(UiTextWorld.EXPLORE_STATE_INKED)
        InkState.GO_AGAIN -> strings.text(UiTextWorld.EXPLORE_STATE_GO_AGAIN)
    }
    val beenKnown = model.been || visitedOnCard
    val beenLabel = strings.text(if (beenKnown) UiTextEntity.MARK_AGAIN else UiTextEntity.MARK_VISITED)
    val wantLabel = strings.text(
        if (model.wantControl == WantControl.GO_AGAIN || visitedOnCard) UiTextWorld.EXPLORE_STATE_GO_AGAIN else UiTextWorld.EXPLORE_STATE_WANT,
    )
    val wantDescription = if (model.wantSelected) strings.text(UiTextWorld.EXPLORE_ACTION_CLEAR_WANT) else wantLabel
    Column(
        modifier = modifier.semantics { contentDescription = "$placeName. $stateLabel" }.testTag("explore-actions-$placeId"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val stacked = LocalDensity.current.fontScale >= 1.5f
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (stacked || beenKnown) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val actionModifier = if (!detailed || stacked) Modifier.weight(1f) else Modifier
            if (!beenKnown) {
                ActionButton(
                    text = beenLabel,
                    selected = false,
                    primary = detailed,
                    icon = StatIcons.Place,
                    activeColor = TripventorySemanticColors.success,
                    enabled = enabled,
                    tag = beenTestTag ?: "explore-been-$placeId",
                    description = "$beenLabel. $stateLabel",
                    modifier = actionModifier,
                    onClick = {
                        focus.clearFocus(force = true)
                        onBeen()
                    },
                )
            }
            ActionButton(
                text = wantLabel,
                selected = model.wantSelected,
                primary = detailed && beenKnown,
                icon = if (model.wantSelected) StatIcons.Check else if (beenKnown) StatIcons.Repeat else StatIcons.Flag,
                activeColor = TripventorySemanticColors.warning,
                enabled = enabled && !model.wantBlocked,
                tag = "explore-want-$placeId",
                description = "$wantDescription. $stateLabel",
                modifier = actionModifier,
                onClick = {
                    focus.clearFocus(force = true)
                    onWant()
                },
            )
        }
        if (model.beenUncertain) {
            Text(
                text = strings.text(UiText.STATE_UNKNOWN),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("explore-been-uncertain-$placeId"),
            )
        }
        if (model.conflictIds.isNotEmpty()) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_ACTION_CONFLICT),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("explore-want-conflict-$placeId"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                model.conflictIds.forEach { conflictId ->
                    if (conflictId in model.retryableConflictIds) {
                        TextButton(
                            onClick = {
                                focus.clearFocus(force = true)
                                onRetryConflict(conflictId)
                            },
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-want-retry-$conflictId"),
                        ) { Text(strings.text(UiText.STATE_RETRY)) }
                    }
                    TextButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            onDiscardConflict(conflictId)
                        },
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-want-discard-$conflictId"),
                    ) { Text(strings.text(UiText.DISCARD_QUEUED)) }
                }
            }
        }
        if (detailed && model.offerFulfilmentLink) {
            model.linkableVisits.forEach { visit ->
                val label = visit.on?.let { "${strings.text(UiTextWorld.EXPLORE_ACTION_COUNT_VISIT)} · $it" }
                    ?: strings.text(UiTextWorld.EXPLORE_ACTION_COUNT_VISIT)
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        onLink(visit.evidenceId)
                    },
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-want-link-${visit.evidenceId}"),
                ) { Text(label) }
            }
        }
        if (detailed && model.offerUnlink) {
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    onUnlink()
                },
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-want-unlink-$placeId"),
            ) { Text(strings.text(UiTextWorld.EXPLORE_ACTION_KEEP_OPEN)) }
        }
        if (detailed) {
            closedHistory.forEach { episode ->
                val episodeId = episode.episodeId
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        onDeleteHistory(episodeId)
                    },
                    enabled = enabled && !model.wantBlocked && !episodeId.startsWith("pending:"),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-want-history-$episodeId"),
                ) { Text("${strings.text(UiTextWorld.EXPLORE_ACTION_REMOVE_DREAM)} · ${if (episode.wantedTimeUncertain) episode.wantedAt.take(10) else episode.wantedAt.take(16).replace('T', ' ')}") }
            }
        }
    }
}

@Composable
private fun ActionButton(
    text: String,
    selected: Boolean,
    icon: ImageVector,
    activeColor: Color,
    enabled: Boolean,
    tag: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val buttonModifier = modifier
        .heightIn(min = 48.dp)
        .semantics {
            this.selected = selected
            contentDescription = description
        }
        .testTag(tag)
    val label: @Composable RowScope.() -> Unit = {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
    }
    val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    val shape = RoundedCornerShape(12.dp)
    if (primary && !selected) {
        androidx.compose.material3.Button(
            onClick = onClick, enabled = enabled, shape = shape,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            modifier = buttonModifier, content = label,
        )
    } else if (selected) {
        FilledTonalButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = padding,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = activeColor.copy(alpha = 0.14f),
                contentColor = activeColor,
            ),
            modifier = buttonModifier,
            content = label,
        )
    } else {
        TextButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = padding,
            modifier = buttonModifier,
            content = label,
        )
    }
}
