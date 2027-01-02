package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.Counts

/**
 * Always-visible counter line synchronized with the current map viewport (or global list) and filter.
 * Displays exact [Counts] when Explore state is known, or honest place totals when unknown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreCounterLine(
    counts: Counts,
    unmappedCount: Int,
    isGlobalScope: Boolean,
    stateKnown: Boolean,
    statusFilterPending: Boolean = false,
    showingUnmapped: Boolean,
    onToggleUnmapped: () -> Unit,
    modifier: Modifier = Modifier,
    showBulkSelect: Boolean = false,
    compactBulkSelect: Boolean = false,
    nearbyScope: Boolean = false,
    narrow: Boolean = false,
    countSourcesReady: Boolean = false,
    showInfo: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val summaryText = when {
        nearbyScope -> strings.text(UiTextWorld.EXPLORE_LENS_AROUND)
        statusFilterPending -> strings.text(UiText.STATE_UNKNOWN)
        !stateKnown && isGlobalScope ->
            strings.text(UiTextWorld.EXPLORE_COUNTER_PLACES_EVERYWHERE, strings.integer(counts.total.toLong()))
        !stateKnown ->
            strings.text(UiTextWorld.EXPLORE_COUNTER_PLACES_HERE, strings.integer(counts.total.toLong()))
        isGlobalScope && counts.want > 0 ->
            strings.text(
                UiTextWorld.EXPLORE_COUNTER_EVERYWHERE_WANTED,
                strings.integer(counts.been.toLong()),
                strings.integer(counts.total.toLong()),
                strings.integer(counts.want.toLong()),
            )
        isGlobalScope ->
            strings.text(
                UiTextWorld.EXPLORE_COUNTER_EVERYWHERE,
                strings.integer(counts.been.toLong()),
                strings.integer(counts.total.toLong()),
            )
        counts.want > 0 ->
            strings.text(
                UiTextWorld.EXPLORE_COUNTER_HERE_WANTED,
                strings.integer(counts.been.toLong()),
                strings.integer(counts.total.toLong()),
                strings.integer(counts.want.toLong()),
            )
        else ->
            strings.text(
                UiTextWorld.EXPLORE_COUNTER_HERE,
                strings.integer(counts.been.toLong()),
                strings.integer(counts.total.toLong()),
            )
    }

    val summary: @Composable (Modifier) -> Unit = { summaryModifier ->
        Text(
            text = summaryText,
            style = if (narrow) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = summaryModifier
                .testTag("explore-counter-line")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        LocalExploreActions.current?.let { session ->
            // Keep the exit available for an existing selection, but do not start a global selection from nearby results.
            if (session.selecting || !nearbyScope && stateKnown && showBulkSelect) {
                ExploreBulkSelectButton(session, compactBulkSelect)
            }
        }
    }
    FlowRow(
        modifier = modifier.fillMaxWidth().then(
            if (countSourcesReady) Modifier.testTag("explore-counter-complete") else Modifier
        ),
        horizontalArrangement = Arrangement.spacedBy(if (narrow) 0.dp else 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        // On a narrow phone a long count wraps inside its own space instead of pushing the action to a new line.
        if (narrow) Row(verticalAlignment = Alignment.CenterVertically) { summary(Modifier.weight(1f, fill = false)) }
        else summary(Modifier.align(Alignment.CenterVertically))
        if (!nearbyScope && unmappedCount > 0 && (!isGlobalScope || showingUnmapped)) {
            ExplorePill(
                selected = showingUnmapped,
                onClick = onToggleUnmapped,
                label = if (showingUnmapped) strings.text(UiTextWorld.EXPLORE_UNMAPPED_HIDE)
                    else strings.text(UiTextWorld.EXPLORE_UNMAPPED_TOGGLE, strings.integer(unmappedCount.toLong())),
                modifier = Modifier.testTag("explore-unmapped-toggle"),
            )
        }
        // With the map hidden its own (i) is gone, but the listed places still need their credit.
        if (showInfo) ExploreInfoButton()
    }
}
