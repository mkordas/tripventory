package io.tripventory.compose.founder

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.EntitySection
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderMarkDto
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
    val founder = LocalFounder.current ?: return
    var content by remember(entityId, founder) { mutableStateOf<FounderPlaceDto?>(null) }
    // Nothing is requested while disconnected. Reconnecting asks again, so a withdrawn note disappears.
    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(entityId, founder, disconnected) {
        if (!disconnected) content = cancellableRunCatching { founder.api.place(entityId) }.getOrNull()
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
    EntitySection(strings.text(UiTextFounder.TAKE_TITLE), Modifier.testTag("founder-take")) {
        FounderMarks(if (expanded) content.marks else content.marks.take(LEAD_MARKS))
        FounderTexts(lead, hideFirstLabel = lead.firstOrNull()?.field == FounderTextField.VERDICT.name)
        if (expanded) FounderTexts(rest)
        if (rest.isNotEmpty() || content.marks.size > LEAD_MARKS) {
            FounderLink(strings.text(if (expanded) UiTextFounder.TAKE_LESS else UiTextFounder.TAKE_MORE), Modifier.testTag("founder-take-more")) { expanded = !expanded }
        }
        FounderFacts(content.facts)
        FounderTextLanguage(content.locale)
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

/** "Been there · June 2026". A future plan carries no month. */
internal fun markLabel(strings: UiStrings, mark: FounderMarkDto): String {
    val month = mark.month?.takeIf { it.length >= 7 }?.let { value -> value.substring(5, 7).toIntOrNull()?.let { strings.shortMonthName(it) + " " + value.take(4) } }
    return listOfNotNull(strings.text(UiTextFounder.mark(mark.kind)), month).joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FounderMarks(marks: List<FounderMarkDto>) {
    val strings = LocalUiStrings.current
    if (marks.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("founder-marks")) {
        marks.forEach { mark ->
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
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
            Text(text.body, style = if (leading) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                fontWeight = if (leading) FontWeight.Medium else null)
        }
    }
}

@Composable
internal fun FounderFacts(facts: List<FounderFactDto>) {
    val strings = LocalUiStrings.current
    if (facts.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("founder-facts"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextFounder.FACTS_TITLE), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        facts.forEach { fact -> FounderFactLine(fact) }
    }
}

@Composable
internal fun FounderFactLine(fact: FounderFactDto) {
    val strings = LocalUiStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(listOfNotNull(strings.text(UiTextFounder.fact(fact.fact)), fact.scope.takeIf(String::isNotBlank)).joinToString(" · ") + ": " + fact.value,
            style = MaterialTheme.typography.bodyLarge)
        Text(strings.text(UiTextFounder.FACT_CHECKED, strings.date(fact.checkedOn), strings.date(fact.validUntil), fact.source),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
