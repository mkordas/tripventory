package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.shared.api.AcceptFounderPackTextRequestDto
import io.tripventory.shared.api.FounderPackDto
import io.tripventory.shared.api.FounderPackItemDto
import io.tripventory.shared.api.FounderPackTextDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.PlaceDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Proposed texts, closed until he asks for them. Each one is read beside what the Studio holds now and taken on its own.
 * Taking a text only makes a draft; approval and publication stay separate steps.
 */
@Composable
internal fun FounderPack(founder: FounderScope, places: TravelDataApi, onTaken: (FounderSubjectDto) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val action = rememberFounderAction(founder)
    var pack by remember { mutableStateOf<FounderPackDto?>(null) }
    FounderGroup(strings.text(UiTextFounder.PACK_TITLE), "founder-pack") {
        FounderNote(strings.text(UiTextFounder.PACK_NOTE))
        val current = pack
        if (current == null) OutlinedButton(onClick = { focus.clearFocus(force = true); action.run({ founder.api.pack() }) { pack = it } }, enabled = !action.busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("founder-pack-open")) { Text(strings.text(UiTextFounder.PACK_OPEN)) }
        else current.items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PackItem(item, places, action) { locale, request ->
                action.run({ founder.api.acceptPack(item.id, locale, request) }) { subject ->
                    scope.launch { cancellableRunCatching { founder.api.pack() }.onSuccess { pack = it } }
                    onTaken(subject)
                }
            }
        }
        action.error?.let { ErrorBanner(it) }
    }
}

@Composable
private fun PackItem(item: FounderPackItemDto, places: TravelDataApi, action: FounderAction, onTake: (String, AcceptFounderPackTextRequestDto) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var open by remember(item.id) { mutableStateOf(false) }
    var chosen by remember(item.id) { mutableStateOf<PlaceDto?>(null) }
    Column(Modifier.testTag("founder-pack-${item.id}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FounderNote(strings.text(UiTextFounder.kind(item.kind)))
        Text(item.label, style = MaterialTheme.typography.titleMedium)
        val taken = item.locales.filter { it.accepted }.joinToString(", ") { languageName(it.locale) }
        if (taken.isNotEmpty()) FounderNote(strings.text(UiTextFounder.PACK_TAKEN, taken))
        TextButton(onClick = { focus.clearFocus(force = true); open = !open }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-pack-toggle-${item.id}")) {
            Text(strings.text(if (open) UiTextFounder.TAKE_LESS else UiTextFounder.PACK_READ))
        }
        if (!open) return@Column
        if (!item.resolved) ChoosePlace(chosen, places) { chosen = it }
        item.locales.forEach { text ->
            PackText(text, enabled = !action.busy && (item.resolved || chosen != null)) { replace ->
                onTake(text.locale, AcceptFounderPackTextRequestDto(text.expectedRowVersion, replace, chosen?.geoEntityId))
            }
        }
    }
}

@Composable
private fun PackText(text: FounderPackTextDto, enabled: Boolean, onTake: (Boolean) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    Column(Modifier.testTag("founder-pack-text-${text.locale}"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(languageName(text.locale), style = MaterialTheme.typography.titleSmall)
        FounderTexts(text.texts)
        if (text.accepted) return@Column
        if (text.replaces) {
            ScreenStateNotice(strings.text(UiTextFounder.PACK_YOURS), tag = "founder-pack-replaces")
            FounderTexts(text.current)
        }
        Button(onClick = { focus.clearFocus(force = true); onTake(text.replaces) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-pack-take-${text.locale}")) {
            Text(strings.text(if (text.replaces) UiTextFounder.PACK_REPLACE else UiTextFounder.PACK_TAKE))
        }
    }
}

/** The catalogue has no single match, so only he can say which place the text is about. */
@Composable
private fun ChoosePlace(chosen: PlaceDto?, places: TravelDataApi, onChoose: (PlaceDto?) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<PlaceDto>()) }
    LaunchedEffect(query) {
        found = emptyList()
        if (query.trim().length < 2) return@LaunchedEffect
        delay(250)
        found = cancellableRunCatching { places.searchPlaces(query.trim()) }.getOrDefault(emptyList()).filter { it.entityType in STOP_TYPES }.take(6)
    }
    ScreenStateNotice(strings.text(UiTextFounder.PACK_UNRESOLVED), tag = "founder-pack-unresolved")
    chosen?.let { Text(listOfNotNull(it.name, it.countryName).joinToString(" · "), style = MaterialTheme.typography.titleSmall) }
    OutlinedTextField(query, { query = it }, label = { Text(strings.text(UiTextFounder.STOPS_SEARCH)) }, singleLine = true)
    found.forEach { place ->
        TextButton(onClick = { focus.clearFocus(force = true); onChoose(place); query = "" }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(listOfNotNull(place.name, place.countryName).joinToString(" · "))
        }
    }
}
