package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.tripventory.compose.countries.CategoryComparison
import io.tripventory.compose.countries.ComparedCountry
import io.tripventory.compose.countries.CountedSide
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
    DefinitionAction.Kind.INCLUDE, DefinitionAction.Kind.EXCLUDE -> text(UiTextWorld.OVERVIEW_COUNT_ACTION_INCLUDE, categoryName(action.code.orEmpty(), progress))
}

/** Whether the country counts under the current definition, and one-tap changes to the definition without opening the settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryDefinitionSection(ui: CountryDefinitionUi, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val tint = if (ui.counted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.045f)).padding(horizontal = 8.dp).testTag("overview-country-definition"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (ui.actions.isEmpty()) {
            Text(strings.text(if (ui.counted) UiTextWorld.OVERVIEW_COUNT_STATUS_COUNTED else UiTextWorld.OVERVIEW_COUNT_STATUS_NOT),
                style = MaterialTheme.typography.labelMedium, color = tint,
                modifier = Modifier.testTag("overview-country-counted"))
        }
        ui.actions.forEach { option ->
            val kind = option.action.kind
            val tag = "overview-country-definition-${kind.name.lowercase()}"
            val applyChange = { focus.clearFocus(force = true); ui.onApply(option.action) }
            if (kind == DefinitionAction.Kind.INCLUDE || kind == DefinitionAction.Kind.EXCLUDE) {
                val checked = kind == DefinitionAction.Kind.EXCLUDE
                var open by remember(option.action) { mutableStateOf(false) }
                val delta = (if (checked) "−" else "+") + option.affected.size
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (option.affected.isEmpty()) {
                        Text(option.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    } else {
                        val hint = if (open) strings.text(UiTextWorld.OVERVIEW_COUNT_ADDS_HIDE)
                            else strings.text(UiTextWorld.OVERVIEW_COUNT_ADDS_SHOW, delta)
                        Row(Modifier.weight(1f).heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClickLabel = hint) {
                                focus.clearFocus(force = true)
                                open = !open
                            }.testTag("overview-country-definition-which"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(option.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                            Text(delta, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Switch(checked = checked, onCheckedChange = { applyChange() }, enabled = !ui.busy,
                        modifier = Modifier.semantics { contentDescription = option.label }.testTag(tag))
                }
                if (open) {
                    val scroll = key(option.action) { rememberScrollState() }
                    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    Text(
                        strings.text(if (kind == DefinitionAction.Kind.EXCLUDE) UiTextWorld.OVERVIEW_COUNT_REMOVES else UiTextWorld.OVERVIEW_COUNT_ADDS,
                            option.affected.joinToString(", ")), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 64.dp)
                            .drawWithContent {
                                drawContent()
                                val maxScroll = scroll.maxValue
                                if (maxScroll in 1 until Int.MAX_VALUE && size.height >= 20.dp.toPx()) {
                                    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - 2.dp.toPx() else 2.dp.toPx()
                                    val track = size.height - 4.dp.toPx()
                                    val thumb = (track * size.height / (size.height + maxScroll)).coerceIn(16.dp.toPx(), track)
                                    val top = 2.dp.toPx() + (track - thumb) * scroll.value.toFloat() / maxScroll
                                    drawLine(thumbColor, Offset(x, top), Offset(x, top + thumb), 2.dp.toPx(), StrokeCap.Round)
                                }
                            }.padding(end = 8.dp).verticalScroll(scroll).testTag("overview-country-definition-affected"))
                }
            } else {
                TextButton(onClick = applyChange, enabled = !ui.busy, modifier = Modifier.testTag(tag)) {
                    Text(option.label)
                }
            }
        }
        if (ui.busy) Text(strings.text(UiTextWorld.OVERVIEW_COUNT_SAVING), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.failed) Text(strings.text(UiTextWorld.OVERVIEW_COUNT_FAILED), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    }
}

/**
 * Read-only comparison of the saved definition with every category switched on. Nothing here changes a setting: two tiles
 * give the totals, then the countries only one side counts, grouped by category, with visited ones marked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryComparePanel(ui: CountryCompareUi, strings: UiStrings) {
    val triggerFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var open by remember { mutableStateOf(false) }
    TextButton(
        // The comparison is read-only text. Its trigger stays mounted on both transitions.
        onClick = { triggerFocus.requestFocus(); open = !open }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 48.dp).focusRequester(triggerFocus).testTag("overview-country-compare-toggle")
    ) {
        Text(strings.text(if (open) UiTextWorld.OVERVIEW_COUNT_COMPARE_CLOSE else UiTextWorld.OVERVIEW_COUNT_COMPARE_OPEN), style = MaterialTheme.typography.labelLarge)
    }
    if (!open) return
    val comparison = ui.comparison
    Column(Modifier.fillMaxWidth().testTag("overview-country-compare"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (comparison == null) {
            Text(
                strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_UNAVAILABLE), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("overview-country-compare-unavailable")
            )
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val savedTitle = strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_SAVED)
            if (maxWidth >= COMPARE_SIDE_BY_SIDE_MIN) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CompareTile(savedTitle, comparison.saved, strings, "saved", Modifier.weight(1f))
                    CompareTile(ui.alternativeLabel, comparison.other, strings, "other", Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CompareTile(savedTitle, comparison.saved, strings, "saved", Modifier.fillMaxWidth())
                    CompareTile(ui.alternativeLabel, comparison.other, strings, "other", Modifier.fillMaxWidth())
                }
            }
        }
        if (comparison.sameCountries) {
            Text(
                strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_SAME), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("overview-country-compare-same")
            )
        } else {
            CompareDifferences(
                strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_ONLY_OTHER), MaterialTheme.colorScheme.tertiary,
                comparison.onlyOther, ui.categoryName, strings, "only-other"
            )
        }
    }
}

/** One side's total: the title, a large country count and how many of them are visited. */
@Composable
private fun CompareTile(title: String, side: CountedSide, strings: UiStrings, testTagSuffix: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("overview-country-compare-$testTagSuffix"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${side.total}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_COUNTRIES), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_VISITED, side.visited), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Countries counted on one side only: a heading with its count, then one sub-heading per category and the names as chips.
 * Visited names carry a tick; long groups show a fixed number of names and say how many more there are.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompareDifferences(
    title: String, accent: Color, items: List<ComparedCountry>, categoryName: (String) -> String, strings: UiStrings, testTagSuffix: String
) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("overview-country-compare-$testTagSuffix"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = accent)
            Text(
                "${items.size}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accent,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 1.dp)
            )
        }
        // Several category codes can share one name (two "dependent territories" groups): merge them under that heading.
        items.groupBy { if (it.categoryCode.isEmpty()) "" else categoryName(it.categoryCode).replaceFirstChar { c -> c.uppercase() } }
            .forEach { (heading, group) ->
            if (heading.isNotEmpty()) {
                Text(heading, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                group.take(COMPARE_NAMES_PER_GROUP).forEach { country ->
                    Text(
                        if (country.item.visited) "${country.item.name} ✓" else country.item.name,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.10f)).padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                if (group.size > COMPARE_NAMES_PER_GROUP) {
                    Text(
                        strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_MORE, group.size - COMPARE_NAMES_PER_GROUP),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

private val COMPARE_SIDE_BY_SIDE_MIN = 480.dp
private const val COMPARE_NAMES_PER_GROUP = 12
