package io.tripventory.compose.founder

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderMarkDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField

/** A card shows at most this many labels before "Read more". */
private const val LEAD_MARKS = 2

/**
 * Michał's published note about one place. It takes no room while it loads, offline, or when nothing is published,
 * and it never shows a score: that stays in the score section.
 */
@Composable
internal fun FounderPlacePanel(entityId: String) {
    val founder = LocalFounder.current?.takeIf { !it.hidden } ?: return
    // Drop the composed result on disconnect as well as preventing requests. A withdrawn
    // note must not survive the reconnect while a fresh response is still in flight.
    val disconnected by OfflineMode.disconnected.collectAsState()
    if (disconnected) return
    var content by remember(entityId, founder) { mutableStateOf<FounderPlaceDto?>(null) }
    LaunchedEffect(entityId, founder) {
        content = cancellableRunCatching { founder.api.place(entityId) }.getOrNull()
    }
    content?.takeUnless { it.isEmpty }?.let { FounderTake(it) }
}

@Composable
internal fun FounderTake(content: FounderPlaceDto) {
    val strings = LocalUiStrings.current
    val present = content.texts.associateBy { it.field }
    val lead = FounderTextField.lead(present.keys).mapNotNull(present::get)
    val rest = content.texts.filter { it !in lead }
    var expanded by remember(content) { mutableStateOf(false) }
    FounderPanel(strings.text(UiTextFounder.TAKE_TITLE), Modifier.testTag("founder-take")) {
        FounderMarks(if (expanded) content.marks else content.marks.take(LEAD_MARKS))
        // Flying rules change without notice, so the label never reads as permission.
        if (content.marks.any { it.kind == FounderMarkKind.DRONE_TESTED.name }) FounderNote(strings.text(UiTextFounder.DRONE_NOTE))
        FounderTexts(lead, hideFirstLabel = lead.firstOrNull()?.let { FounderTextField.opens(it.field) } == true)
        if (expanded) FounderTexts(rest)
        if (rest.isNotEmpty() || content.marks.size > LEAD_MARKS) {
            FounderLink(strings.text(if (expanded) UiTextFounder.TAKE_LESS else UiTextFounder.TAKE_MORE), Modifier.testTag("founder-take-more")) { expanded = !expanded }
        }
        FounderFacts(content.facts)
        FounderTextLanguage(content.locale)
    }
}

/** A signed editorial card: the monogram and a gold edge set the founder's words apart from catalogue facts. */
@Composable
private fun FounderPanel(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val gold = MaterialTheme.colorScheme.tertiary
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, Brush.verticalGradient(listOf(gold.copy(alpha = 0.6f), gold.copy(alpha = 0.08f)))),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FounderMonogram(44.dp)
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            content()
        }
    }
}

/** Names the language of a text that is not in the reader's own language. */
@Composable
internal fun FounderTextLanguage(locale: String?) {
    val strings = LocalUiStrings.current
    if (locale == null || locale == strings.language.code) return
    Text(strings.text(UiTextFounder.TEXT_LANGUAGE, languageName(locale)),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun languageName(locale: String): String = UiLanguages.supported.firstOrNull { it.code == locale }?.nativeName ?: locale

/** "June 2026" from an ISO date or month. */
private fun monthName(strings: UiStrings, value: String): String? =
    value.takeIf { it.length >= 7 }?.let { it.substring(5, 7).toIntOrNull()?.let { month -> strings.shortMonthName(month) + " " + it.take(4) } }

/** "Visited · June 2026". A future plan carries no month. */
internal fun markLabel(strings: UiStrings, mark: FounderMarkDto): String {
    val month = mark.month?.let { monthName(strings, it) }
    val name = if (mark.editorial) UiTextFounder.MARK_EDITORIAL else if (mark.transit) UiTextFounder.MARK_TRANSIT else UiTextFounder.mark(mark.kind)
    return listOfNotNull(strings.text(name), mark.detail, month).joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FounderMarks(marks: List<FounderMarkDto>) {
    val strings = LocalUiStrings.current
    if (marks.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("founder-marks")) {
        marks.forEach { mark ->
            // His pick is the one label that carries the authorship colour. The words still say what each label means.
            val pick = mark.kind == FounderMarkKind.FOUNDERS_PICK.name
            Surface(shape = RoundedCornerShape(50), color = if (pick) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (pick) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface) {
                Text(markLabel(strings, mark), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun FounderTexts(texts: List<FounderTextDto>, hideFirstLabel: Boolean = false) {
    val strings = LocalUiStrings.current
    texts.forEachIndexed { index, text ->
        val leading = index == 0 && hideFirstLabel
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!leading) Text(strings.text(UiTextFounder.field(text.field)), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { heading() })
            if (leading) Text(text.body, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 4.dp)) else FounderProse(text.body)
        }
    }
}

@Composable
internal fun FounderFacts(facts: List<FounderFactDto>) {
    val strings = LocalUiStrings.current
    if (facts.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium).padding(16.dp).testTag("founder-facts"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (facts.all { it.verified }) Icon(Icons.Filled.CheckCircle, contentDescription = null, Modifier.size(18.dp), tint = TripventorySemanticColors.success)
            Text(strings.text(if (facts.all { it.verified }) UiTextFounder.FACTS_TITLE else UiTextFounder.FACTS_OBSERVED), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        }
        facts.forEach { fact -> FounderFactLine(fact) }
    }
}

@Composable
internal fun FounderFactLine(fact: FounderFactDto) {
    val strings = LocalUiStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(listOfNotNull(strings.text(UiTextFounder.fact(fact.fact)), fact.scope.takeIf(String::isNotBlank)).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(fact.value, style = MaterialTheme.typography.titleLarge)
        Text(if (fact.verified) strings.text(UiTextFounder.FACT_CHECKED, strings.date(fact.checkedOn), strings.date(fact.validUntil), fact.source)
            else strings.text(UiTextFounder.FACT_OBSERVED, monthName(strings, fact.checkedOn).orEmpty(), fact.source),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
