package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.imports.CabinetHighlight
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.DiscoveryKind

@Composable
internal fun BatchReviewHighlights(
    highlights: List<CabinetHighlight>,
    currentCabinet: Boolean,
    dto: AchievementsDto,
    placeNames: Map<String, String> = emptyMap(),
    labels: Map<String, io.tripventory.compose.imports.DiscoveryLabel> = emptyMap(),
    explanationKey: String? = null,
    explaining: Boolean = false,
    onWhy: (CabinetHighlight) -> Unit,
) {
    val strings = LocalUiStrings.current
    Column(
        Modifier.fillMaxWidth().testTag("achievements-batch-review"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = strings.text(
                if (currentCabinet) UiTextAchievements.BATCH_CURRENT
                else UiTextAchievements.BATCH_HIGHLIGHTS,
            ),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("achievements-batch-label"),
        )
        if (!currentCabinet) {
            highlights.forEach { highlight ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().testTag("achievements-batch-${highlight.key}"),
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                labels[highlight.key]?.title?.takeIf { highlight.present }
                                    ?: highlightTitle(highlight, dto, strings, placeNames),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            if (highlight.status == io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT) {
                                Text(
                                    strings.text(UiTextAchievements.BATCH_WITHDRAWN),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (highlight.status == io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN) {
                                Text(strings.text(UiTextAchievements.BATCH_UNKNOWN),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (highlight.present && explanationKey == highlight.key) {
                                val explanation = when (highlight.kind) {
                                    DiscoveryKind.FIRST_ITEM -> UiTextAchievements.BATCH_FIRST_WHY
                                    DiscoveryKind.SET_COMPLETED -> UiTextAchievements.BATCH_SET_WHY
                                    else -> null
                                }
                                explanation?.let { Text(strings.text(it), style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("achievements-batch-explanation-${highlight.key}")) }
                            }
                        }
                        if (highlight.present) {
                            TextButton(
                                enabled = !explaining,
                                onClick = { if (!explaining) onWhy(highlight) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("achievements-batch-why-${highlight.key}"),
                            ) { Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_WHY)) }
                        }
                    }
                }
            }
        }
    }
}

private fun highlightTitle(
    highlight: CabinetHighlight,
    dto: AchievementsDto,
    strings: io.tripventory.compose.UiStrings,
    placeNames: Map<String, String>,
): String = when (highlight.kind) {
    DiscoveryKind.FIRST_ITEM -> strings.text(UiTextImportCleanup.WORLD_REVEAL_FIRST_STAMP)
    DiscoveryKind.TROPHY_TIER -> dto.families.firstOrNull { it.familyId == highlight.refId }?.titleKey
        ?.let { strings.text(it) } ?: strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_TROPHY)
    DiscoveryKind.SET_COMPLETED -> dto.families.firstOrNull { it.setId == highlight.refId }?.titleKey
        ?.let { strings.text(it) } ?: strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_SET)
    DiscoveryKind.NEW_ENTITY -> placeNames[highlight.refId]
        ?: strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_PLACE)
}
