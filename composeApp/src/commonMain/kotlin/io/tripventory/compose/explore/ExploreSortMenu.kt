package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.ExploreSort

/** Stable result order selector shared by the synchronized map and list. */
@Composable
internal fun ExploreSortMenu(
    selected: ExploreSort,
    onSelect: (ExploreSort) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    hasPublishedScores: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val usesBrowserEditor = LocalExploreWebSearchEditor.current != null

    Box(modifier = modifier) {
        FilterChip(
            selected = selected != ExploreSort.PROMINENCE,
            onClick = {
                focusManager.clearFocus(force = true)
                onExpandedChange(true)
            },
            label = {
                Text(
                    "${strings.text(UiTextWorld.EXPLORE_SORT)}: ${strings.text(selected.label())}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-sort-toggle"),
        )
        // On Web the HTML editor is restored synchronously on dismissal. Do not
        // leave a closing popup above that live toolbar: it can consume the next
        // pointer action (for example, Show map) and select an unrelated sort.
        // Keep the native menu's normal enter/exit animation on other platforms.
        if (!usesBrowserEditor || expanded) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { onExpandedChange(false) },
            ) {
                // The popup has its own layout root. Do not register its short labels in the
                // app-wide SelectionContainer or a fast click during dismissal can cross roots.
                DisableSelection {
                    ExploreSort.entries.filter { !it.isScore || hasPublishedScores || it == selected }.forEach { sort ->
                        DropdownMenuItem(
                            text = { Text(strings.text(sort.label())) },
                            onClick = {
                                onExpandedChange(false)
                                focusManager.clearFocus(force = true)
                                onSelect(sort)
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun ExploreSort.label(): String = when (this) {
    ExploreSort.PROMINENCE -> UiTextWorld.EXPLORE_SORT_PROMINENCE
    ExploreSort.DISTANCE -> UiTextWorld.EXPLORE_SORT_DISTANCE
    ExploreSort.RARITY -> UiTextWorld.EXPLORE_SORT_RARITY
    ExploreSort.NAME -> UiTextWorld.EXPLORE_SORT_NAME
    ExploreSort.DATE_INKED -> UiTextWorld.EXPLORE_SORT_DATE_INKED
    ExploreSort.DATE_WANTED -> UiTextWorld.EXPLORE_SORT_DATE_WANTED
    ExploreSort.SCORE -> UiTextWorld.SIGHT_SCORE_TITLE
    ExploreSort.SCORE_WOW, ExploreSort.SCORE_UNIQUE, ExploreSort.SCORE_SIGNIFICANCE,
    ExploreSort.SCORE_ATMOSPHERE, ExploreSort.SCORE_EXPERIENCE -> requireNotNull(scoreDimension).labelKey()
}
