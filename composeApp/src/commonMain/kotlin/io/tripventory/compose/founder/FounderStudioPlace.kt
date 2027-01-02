package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.StepMonthField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.explore.SightScoreBadge
import io.tripventory.shared.api.CheckFounderFactRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderStudioPlaceDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.RevokeFounderFactRequestDto
import io.tripventory.shared.api.SetFounderMarkRequestDto
import io.tripventory.shared.domain.AppRoute

private const val RATING_GUIDE_URL = "https://github.com/mkordas/tripventory/blob/main/docs/research/top-1000/RATING_GUIDE.md"
private val FACT_CODES = listOf("PARKING_PRICE", "TICKET_PRICE", "OPENING_HOURS", "ACCESS_ROUTE", "TRAIL_CONDITION", "LOUNGE_ACCESS", "TRANSFER_TIME")

/** One place under review: the read-only score, the evidence, the note, the labels and the checked facts. */
@Composable
internal fun FounderStudioPlaceScreen(founder: FounderScope, placeId: String, places: TravelDataApi) {
    val strings = LocalUiStrings.current
    FounderLoader("studio-place" to placeId, { founder.api.studioPlace(placeId) }) { place, replace, reload ->
        Column(Modifier.testTag("founder-studio-place"), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Text(place.name, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            ReadOnlyRating(place, places)
            Text(strings.text(if (place.visitProven) UiTextFounder.VISIT_YES else UiTextFounder.VISIT_NO), style = MaterialTheme.typography.bodyMedium)
            if (place.transitOnly) FounderNote(strings.text(UiTextFounder.VISIT_TRANSIT), Modifier.testTag("founder-transit"))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                FounderEditor(
                    founder, place.subject ?: FounderSubjectDto("", FounderSubjectKind.PLACE_TAKE.name, geoEntityId = placeId), places, showPreview = maxWidth.value >= 840f,
                    ensure = { place.subject ?: founder.api.create(CreateFounderSubjectRequestDto(FounderSubjectKind.PLACE_TAKE.name, geoEntityId = placeId)) },
                    onChange = { replace(place.copy(subject = it)) }, onConflict = reload, draftKey = "place:$placeId",
                    published = FounderPlaceDto(placeId, marks = place.marks.filter { mark -> !mark.needsAttestation && (place.visitProven || !needsVisit(mark.kind)) }, facts = place.facts.map { it.fact }),
                )
            }
            Marks(founder, place, replace)
            Facts(founder, place, replace, reload)
            val queue = founder.studioQueue
            queue.getOrNull(queue.indexOf(placeId) + 1)?.takeIf { it != placeId }?.let { next ->
                OutlinedButton(onClick = { founder.navigate(AppRoute.Founder(FounderSection.STUDIO.segment, next)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-next")) {
                    Text(strings.text(UiTextFounder.QUEUE_NEXT))
                }
            }
        }
    }
}

private fun needsVisit(kind: String) = FounderMarkKind.entries.firstOrNull { it.name == kind }?.needsVisit != false

/** The same published score every traveller sees, from the same endpoint. Changing it happens in the repository. */
@Composable
private fun ReadOnlyRating(place: FounderStudioPlaceDto, places: TravelDataApi) {
    val strings = LocalUiStrings.current
    val links = LocalUriHandler.current
    var score by remember(place.geoEntityId) { mutableStateOf<PublishedSightScore?>(null) }
    LaunchedEffect(place.geoEntityId) { score = cancellableRunCatching { places.entityDetail(place.geoEntityId)?.publishedScore }.getOrNull() }
    FounderGroup(strings.text(UiTextFounder.RATING_TITLE), "founder-rating") {
        score?.let { SightScoreBadge(it.score, airport = place.entityType == "AIRPORT") } ?: Text(strings.text(UiTextFounder.RATING_NONE), style = MaterialTheme.typography.bodyLarge)
        SelectionContainer { FounderNote(place.ratingKey?.let { strings.text(UiTextFounder.RATING_HANDOFF, it) } ?: strings.text(UiTextFounder.RATING_NO_KEY)) }
        FounderLink(strings.text(UiTextFounder.RATING_OPEN)) { links.openUri(RATING_GUIDE_URL) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Marks(founder: FounderScope, place: FounderStudioPlaceDto, replace: (FounderStudioPlaceDto) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val action = rememberFounderAction(place.geoEntityId)
    var month by remember(place.geoEntityId) { mutableStateOf("") }
    var detail by remember(place.geoEntityId) { mutableStateOf("") }
    var attested by remember(place.geoEntityId) { mutableStateOf(false) }
    val active = place.marks.associateBy { it.kind }
    FounderGroup(strings.text(UiTextFounder.MARKS_TITLE), "founder-marks-editor") {
        StepMonthField(month, { month = it }, strings.text(UiTextFounder.MARKS_MONTH), "founder-mark-month")
        OutlinedTextField(detail, { detail = it }, label = { Text(strings.text(UiTextFounder.MARKS_DETAIL)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("founder-mark-detail"))
        // A visit alone never proves a hike, a flight of the drone or time in a terminal.
        CheckRow(strings.text(UiTextFounder.MARKS_ATTEST), attested, "founder-mark-attest") { attested = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FounderMarkKind.entries.filter { it != FounderMarkKind.AIRPORT_TESTED || place.entityType == "AIRPORT" }.forEach { kind ->
                val mark = active[kind.name]
                val dated = month.takeIf { it.isNotBlank() && kind != FounderMarkKind.ON_MY_RADAR }
                FilterChip(
                    selected = mark != null, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-mark-${kind.name.lowercase()}"),
                    // A label that claims a visit stays unavailable until the founder's own history proves it.
                    enabled = !action.busy && (mark != null || (place.visitProven || !kind.needsVisit) && (dated != null || !kind.needsMonth) && (attested || !kind.needsAttestation)),
                    label = { Text(mark?.let { markLabel(strings, it) } ?: strings.text(UiTextFounder.mark(kind.name))) },
                    onClick = {
                        focus.clearFocus(force = true)
                        action.run({ founder.api.setMark(place.geoEntityId, SetFounderMarkRequestDto(
                            kind.name, mark == null, dated.takeIf { mark == null }, attested = mark == null && kind.needsAttestation && attested,
                            detail = detail.trim().takeIf { mark == null && kind.needsAttestation && it.isNotEmpty() },
                        )) }) { attested = false; detail = ""; replace(it) }
                    },
                )
            }
        }
        if (place.marks.any { it.needsAttestation }) FounderNote(strings.text(UiTextFounder.MARKS_WAITING))
        action.error?.let { ErrorBanner(it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(founder: FounderScope, place: FounderStudioPlaceDto, replace: (FounderStudioPlaceDto) -> Unit, reload: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val action = rememberFounderAction(place.geoEntityId)
    val empty = FounderFactDto(FACT_CODES.first(), value = "", source = "", checkedOn = "", validUntil = "")
    var form by remember(place.geoEntityId) { mutableStateOf<FounderFactDto?>(null) }
    FounderGroup(strings.text(UiTextFounder.FACTS_TITLE), "founder-facts-editor") {
        place.facts.forEach { item ->
            FounderFactLine(item.fact)
            FounderLink(strings.text(UiTextFounder.FACTS_REVOKE), enabled = !action.busy) {
                action.run({ founder.api.revokeFact(item.id, RevokeFounderFactRequestDto("WITHDRAWN")) }) { reload() }
            }
        }
        val fact = form
        if (fact == null) {
            OutlinedButton(onClick = { focus.clearFocus(force = true); form = empty }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-fact-add")) { Text(strings.text(UiTextFounder.FACTS_ADD)) }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FACT_CODES.forEach { code ->
                    FilterChip(selected = fact.fact == code, onClick = { form = fact.copy(fact = code) }, label = { Text(strings.text(UiTextFounder.fact(code))) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            listOf(
                Triple(UiTextFounder.FACTS_VALUE, fact.value) { text: String -> form = fact.copy(value = text) },
                Triple(UiTextFounder.FACTS_SCOPE, fact.scope) { text: String -> form = fact.copy(scope = text) },
                Triple(UiTextFounder.FACTS_SOURCE, fact.source) { text: String -> form = fact.copy(source = text) },
            ).forEach { (label, value, change) -> OutlinedTextField(value, change, label = { Text(strings.text(label)) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            StepDateField(fact.checkedOn, { form = fact.copy(checkedOn = it) }, strings.text(UiTextFounder.FACTS_CHECKED_ON), "founder-fact-checked", optional = false)
            StepDateField(fact.validUntil, { form = fact.copy(validUntil = it) }, strings.text(UiTextFounder.FACTS_VALID_UNTIL), "founder-fact-valid", allowFuture = true, optional = false, showToday = false)
            Button(
                enabled = !action.busy && listOf(fact.value, fact.source, fact.checkedOn, fact.validUntil).all(String::isNotBlank),
                modifier = Modifier.heightIn(min = 48.dp).testTag("founder-fact-save"),
                onClick = { focus.clearFocus(force = true); action.run({ founder.api.checkFact(place.geoEntityId, CheckFounderFactRequestDto(fact)) }) { form = null; replace(it) } },
            ) { Text(strings.text(UiTextFounder.FACTS_SAVE)) }
        }
        action.error?.let { ErrorBanner(it) }
    }
}
