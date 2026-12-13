package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.LastMemberDto

/** Names of the contributing sets, localized by key with a plain-name fallback; extra sets collapse into "+N more". */
internal fun lastMemberSetLine(row: LastMemberDto, strings: UiStrings): String {
    val names = row.sets.map { set -> set.nameKey?.let { key -> strings.text(key).takeIf { it != key } } ?: set.name }
    val extra = row.setCount - names.size
    return if (extra > 0) names.joinToString(", ") + " " + strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_MORE, extra)
    else names.joinToString(", ")
}

/** "One away from finishing": entities that would complete one or more started sets; each row opens the entity card. */
@Composable
internal fun LastMemberShelf(rows: List<LastMemberDto>, onOpen: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    if (rows.isEmpty()) return
    val strings = LocalUiStrings.current
    Column(modifier = modifier.fillMaxWidth().testTag("explore-last-members"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_TITLE),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold
        )
        rows.forEach { row ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("explore-last-member-${row.geoEntityId}")
                    .let { if (onOpen != null) it.clickable(role = Role.Button) { onOpen(row.geoEntityId) } else it }
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(row.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_SETS, row.setCount),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        lastMemberSetLine(row, strings),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
