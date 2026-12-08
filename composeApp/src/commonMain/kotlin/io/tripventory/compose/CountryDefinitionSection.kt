package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.countries.CountryCategoryCodes
import io.tripventory.shared.api.CountryProgressDto

/** What the card needs to say whether a country counts and to offer the quick changes. */
internal class CountryDefinitionUi(
    val counted: Boolean,
    /** Names of the categories the country is counted through; empty when it is not counted. */
    val countedVia: List<String>,
    val actions: List<Pair<DefinitionAction, String>>,
    val busy: Boolean,
    val failed: Boolean,
    val onApply: (DefinitionAction) -> Unit
)

internal fun UiStrings.categoryName(code: String, progress: CountryProgressDto?): String = when {
    code == CountryCategoryCodes.ISO_3166_1_ENTITY -> text(UiText.OVERVIEW_COUNT_DEPENDENT)
    else -> progress?.categoryProgress?.firstOrNull { it.code == code }?.let { text(it.nameKey) } ?: code
}

internal fun UiStrings.definitionLabel(action: DefinitionAction, progress: CountryProgressDto?): String = when (action.kind) {
    DefinitionAction.Kind.SPLIT -> text(UiText.OVERVIEW_COUNT_ACTION_SPLIT, text("country.category.iso_expanded_${action.group.orEmpty().lowercase()}"))
    DefinitionAction.Kind.MERGE -> text(UiText.OVERVIEW_COUNT_ACTION_MERGE, text("country.category.iso_expanded_${action.group.orEmpty().lowercase()}"))
    DefinitionAction.Kind.INCLUDE -> text(UiText.OVERVIEW_COUNT_ACTION_INCLUDE, categoryName(action.code.orEmpty(), progress))
    DefinitionAction.Kind.EXCLUDE -> text(UiText.OVERVIEW_COUNT_ACTION_EXCLUDE, categoryName(action.code.orEmpty(), progress))
}

/** Whether the country counts under the current definition, and one-tap changes to the definition without opening the settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryDefinitionSection(ui: CountryDefinitionUi, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val tint = if (ui.counted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.08f)).padding(12.dp).testTag("overview-country-definition"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.counted) Icon(Icons.Filled.Check, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Column {
                Text(
                    strings.text(if (ui.counted) UiText.OVERVIEW_COUNT_STATUS_COUNTED else UiText.OVERVIEW_COUNT_STATUS_NOT),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = tint,
                    modifier = Modifier.testTag("overview-country-counted")
                )
                if (ui.counted && ui.countedVia.isNotEmpty()) {
                    Text(strings.text(UiText.OVERVIEW_COUNT_VIA, ui.countedVia.joinToString(", ")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (ui.actions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ui.actions.forEach { (action, label) ->
                    AssistChip(
                        onClick = { ui.onApply(action) }, enabled = !ui.busy,
                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("overview-country-definition-${action.kind.name.lowercase()}")
                    )
                }
            }
        }
        if (ui.busy) Text(strings.text(UiText.OVERVIEW_COUNT_SAVING), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.failed) Text(strings.text(UiText.OVERVIEW_COUNT_FAILED), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    }
}
