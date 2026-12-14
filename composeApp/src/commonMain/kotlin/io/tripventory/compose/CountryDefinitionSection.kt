package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.countries.CategoryComparison
import io.tripventory.compose.countries.ComparedCountry
import io.tripventory.compose.countries.CountryCategoryCodes
import io.tripventory.shared.api.CountryProgressDto

/** What the card needs to say whether a country counts and to offer the quick changes. */
internal class CountryDefinitionUi(
    val counted: Boolean,
    val actions: List<DefinitionOption>,
    val busy: Boolean,
    val failed: Boolean,
    val onApply: (DefinitionAction) -> Unit,
    /** Read-only comparison with one alternative selection; null hides the compare control. */
    val compare: CountryCompareUi? = null
)

/** The compare panel's inputs: the alternative's label, a category-name lookup and the comparison (null while not loaded). */
internal class CountryCompareUi(val alternativeLabel: String, val categoryName: (String) -> String, val comparison: CategoryComparison?)

/** A quick change with its label and the names of the countries it would add to (or remove from) the user's list. */
internal class DefinitionOption(val action: DefinitionAction, val label: String, val affected: List<String>)

internal fun UiStrings.categoryName(code: String, progress: CountryProgressDto?): String = when {
    code == CountryCategoryCodes.ISO_3166_1_ENTITY -> text(UiTextWorld.OVERVIEW_COUNT_DEPENDENT)
    else -> progress?.categoryProgress?.firstOrNull { it.code == code }?.let { text(it.nameKey) } ?: code
}

internal fun UiStrings.definitionLabel(action: DefinitionAction, progress: CountryProgressDto?): String = when (action.kind) {
    DefinitionAction.Kind.SPLIT -> text(UiTextWorld.OVERVIEW_COUNT_ACTION_SPLIT, text("country.category.iso_expanded_${action.group.orEmpty().lowercase()}"))
    DefinitionAction.Kind.MERGE -> text(UiTextWorld.OVERVIEW_COUNT_ACTION_MERGE, text("country.category.iso_expanded_${action.group.orEmpty().lowercase()}"))
    DefinitionAction.Kind.INCLUDE -> text(UiTextWorld.OVERVIEW_COUNT_ACTION_INCLUDE, categoryName(action.code.orEmpty(), progress))
    DefinitionAction.Kind.EXCLUDE -> text(UiTextWorld.OVERVIEW_COUNT_ACTION_EXCLUDE, categoryName(action.code.orEmpty(), progress))
}

/** Whether the country counts under the current definition, and one-tap changes to the definition without opening the settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryDefinitionSection(ui: CountryDefinitionUi, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val tint = if (ui.counted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 8.dp).testTag("overview-country-definition"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.counted) Icon(Icons.Filled.Check, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Column {
                Text(
                    strings.text(if (ui.counted) UiTextWorld.OVERVIEW_COUNT_STATUS_COUNTED else UiTextWorld.OVERVIEW_COUNT_STATUS_NOT),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = tint,
                    modifier = Modifier.testTag("overview-country-counted")
                )
            }
        }
        if (ui.actions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                ui.actions.forEach { option ->
                    AssistChip(
                        onClick = { ui.onApply(option.action) }, enabled = !ui.busy,
                        label = { Text(option.label, style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("overview-country-definition-${option.action.kind.name.lowercase()}")
                    )
                    // Which territories a change touches: a small link next to its chip and a short scrolling list (no floating
                    // tooltip layer, which crashed the web build).
                    if (option.affected.isNotEmpty()) {
                        var open by remember(option.action) { mutableStateOf(false) }
                        TextButton(
                            onClick = { open = !open }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp).testTag("overview-country-definition-which")
                        ) {
                            Text(if (open) strings.text(UiTextWorld.OVERVIEW_COUNT_ADDS_HIDE) else strings.text(UiTextWorld.OVERVIEW_COUNT_ADDS_SHOW, option.affected.size), style = MaterialTheme.typography.labelMedium)
                        }
                        if (open) Text(
                            strings.text(if (option.action.kind == DefinitionAction.Kind.EXCLUDE) UiTextWorld.OVERVIEW_COUNT_REMOVES else UiTextWorld.OVERVIEW_COUNT_ADDS, option.affected.joinToString(", ")),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 72.dp).verticalScroll(rememberScrollState()).testTag("overview-country-definition-affected")
                        )
                    }
                }
            }
        }
        if (ui.busy) Text(strings.text(UiTextWorld.OVERVIEW_COUNT_SAVING), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.failed) Text(strings.text(UiTextWorld.OVERVIEW_COUNT_FAILED), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        ui.compare?.let { CountryComparePanel(it, strings) }
    }
}

/**
 * Read-only comparison of the saved definition with one alternative selection. Nothing here changes a setting: it only
 * shows both totals and which countries differ, with the visited ones marked.
 */
@Composable
private fun CountryComparePanel(ui: CountryCompareUi, strings: UiStrings) {
    var open by remember { mutableStateOf(false) }
    TextButton(
        onClick = { open = !open }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.height(32.dp).testTag("overview-country-compare-toggle")
    ) {
        Text(strings.text(if (open) UiTextWorld.OVERVIEW_COUNT_COMPARE_CLOSE else UiTextWorld.OVERVIEW_COUNT_COMPARE_OPEN), style = MaterialTheme.typography.labelMedium)
    }
    if (!open) return
    val comparison = ui.comparison
    Column(Modifier.fillMaxWidth().testTag("overview-country-compare"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (comparison == null) {
            Text(
                strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_UNAVAILABLE), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("overview-country-compare-unavailable")
            )
            return@Column
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CompareTotals(strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_SAVED), comparison.saved.total, comparison.saved.visited, strings, Modifier.weight(1f), "saved")
            CompareTotals(ui.alternativeLabel, comparison.other.total, comparison.other.visited, strings, Modifier.weight(1f), "other")
        }
        if (comparison.sameCountries) {
            Text(strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_SAME), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            CompareDifferences(strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_SAVED), comparison.onlySaved, ui.categoryName, strings, "only-saved")
            CompareDifferences(ui.alternativeLabel, comparison.onlyOther, ui.categoryName, strings, "only-other")
        }
    }
}

@Composable
private fun CompareTotals(label: String, total: Int, visited: Int, strings: UiStrings, modifier: Modifier, side: String) {
    Column(modifier.testTag("overview-country-compare-$side")) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
        Text(
            strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_TOTALS, total, visited),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Countries on one side only, grouped by the category they are counted through; visited ones carry a tick. */
@Composable
private fun CompareDifferences(sideLabel: String, items: List<ComparedCountry>, categoryName: (String) -> String, strings: UiStrings, testTagSuffix: String) {
    if (items.isEmpty()) return
    Text(
        strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_ONLY, sideLabel, items.size),
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.testTag("overview-country-compare-$testTagSuffix")
    )
    items.groupBy { it.categoryCode }.forEach { (code, group) ->
        val names = group.joinToString(", ") { if (it.item.visited) "${it.item.name} ✓" else it.item.name }
        Text(
            if (code.isEmpty()) names else "${categoryName(code)}: $names",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().heightIn(max = 72.dp).verticalScroll(rememberScrollState())
        )
    }
}
