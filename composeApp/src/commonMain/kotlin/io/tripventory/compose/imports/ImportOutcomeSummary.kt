package io.tripventory.compose.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextImportCleanup

/**
 * Shows an [ImportOutcome] as a row of counts (`TV-329`). The total is always shown; other buckets only when non-zero,
 * so a timed-only file shows its pending count without implying anything was completed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportOutcomeSummary(outcome: ImportOutcome, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val labels = buildList {
        add(UiTextImportCleanup.IMPORT_OUTCOME_TOTAL to outcome.total)
        add(UiTextImportCleanup.IMPORT_OUTCOME_COMPLETED to outcome.completedDateOnly)
        add(UiTextImportCleanup.IMPORT_OUTCOME_CONFIRMED to outcome.completedTimed)
        add(UiTextImportCleanup.IMPORT_OUTCOME_READY to outcome.readyToCommit)
        add(UiTextImportCleanup.IMPORT_OUTCOME_AWAITING to outcome.awaitingConfirmation)
        add(UiTextImportCleanup.IMPORT_OUTCOME_REVIEW to outcome.needsReview)
        add(UiTextImportCleanup.IMPORT_OUTCOME_UNRESOLVED to outcome.unresolved)
        add(UiTextImportCleanup.IMPORT_OUTCOME_DUPLICATES to outcome.duplicates)
        add(UiTextImportCleanup.IMPORT_OUTCOME_EXCLUDED to outcome.excluded)
    }
    FlowRow(
        modifier = modifier.testTag("import-outcome"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { index, (key, count) ->
            if (index == 0 || count > 0) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(
                        strings.text(key, count),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
