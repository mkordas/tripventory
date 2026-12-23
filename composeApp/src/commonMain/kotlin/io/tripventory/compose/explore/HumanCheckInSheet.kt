package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.CheckInDates
import kotlinx.datetime.LocalDate

/**
 * *Mark visited* sheet for lazy users: confirming at once saves "some time in the past" (undated, Tier E, nothing invented).
 * Optionally refine it with the tap-only [WhenPicker]. It previews what the check-in also collects (cascade, Tier B, never
 * written as rows) and, for a transboundary place, lets the user tick every country side visited: they are saved as one
 * multi-country visit.
 */
@Composable
internal fun HumanCheckInSheet(
    entity: EntityDetailDto,
    today: LocalDate,
    busy: Boolean,
    failedMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (dates: CheckInDates, countryIds: List<String>) -> Unit,
    modifier: Modifier = Modifier,
    cityEquivalent: io.tripventory.shared.api.CityEquivalentDto? = null,
    onUseEquivalent: ((attractionId: String, dates: CheckInDates, countryIds: List<String>) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    var pick by remember { mutableStateOf(WhenPick()) }
    var sides by remember { mutableStateOf(setOf<String>()) }
    var invalid by remember { mutableStateOf(false) }
    var keepPlainTown by remember(entity.id) { mutableStateOf(false) }
    val needsSide = entity.countrySides.size > 1
    val newParents = entity.cascade.filter { !it.alreadyCollected }

    val focus = LocalFocusManager.current
    fun submit() {
        focus.clearFocus(force = true)
        val resolved = CheckInDates.resolve(pick.toCheckInWhen(), today)
        if (resolved == null || (needsSide && sides.isEmpty())) { invalid = resolved == null; return }
        invalid = false
        val selectedCountryIds = entity.countrySides.map { it.id }.filter { it in sides }
        if (cityEquivalent != null && !keepPlainTown && onUseEquivalent != null) {
            onUseEquivalent(cityEquivalent.attractionGeoEntityId, resolved, selectedCountryIds)
        } else {
            onConfirm(resolved, selectedCountryIds)
        }
    }

    // Rendered in the page, not in a Dialog: a separate dialog root made Compose Web throw
    // 'layouts are not part of the same hierarchy' when focus returned to the page after saving.
    Card(modifier.fillMaxWidth().testTag("checkin-sheet")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.text(UiTextEntity.CHECKIN_TITLE, entity.name), style = MaterialTheme.typography.titleMedium)
            if (cityEquivalent != null) {
                io.tripventory.compose.story.CityEquivalentBanner(
                    cityName = entity.name,
                    equivalent = cityEquivalent,
                    justTheTown = keepPlainTown,
                    onToggleJustTheTown = { keepPlainTown = !keepPlainTown }
                )
            }
            Text(strings.text(UiTextEntity.CHECKIN_WHEN), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                pickSummary(pick, strings.text(UiTextEntity.CHECKIN_TODAY), strings.text(UiTextEntity.CHECKIN_UNDATED), strings::shortMonthName),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("checkin-summary")
            )
            WhenPicker(pick, { pick = it; invalid = false }, today, tagPrefix = "checkin", showToday = true)

            if (needsSide) {
                Text(strings.text(UiTextEntity.CHECKIN_SIDE_TITLE), style = MaterialTheme.typography.titleSmall)
                CountrySideTicks(entity.countrySides, sides) { id -> sides = if (id in sides) sides - id else sides + id }
            }
            if (newParents.isNotEmpty()) {
                Text(
                    strings.text(UiTextEntity.CHECKIN_ALSO_COLLECTS, newParents.joinToString(" · ") { it.name }),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp).testTag("checkin-cascade")
                )
            }
            if (invalid) Text(strings.text(UiTextEntity.CHECKIN_INVALID), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin-invalid"))
            failedMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin-failed")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionPill(
                    text = strings.text(UiTextEntity.CHECKIN_CONFIRM), icon = StatIcons.Check, filled = true,
                    enabled = !busy && (!needsSide || sides.isNotEmpty()), onClick = ::submit, modifier = Modifier.testTag("checkin-confirm")
                )
                TextButton(enabled = !busy, onClick = { focus.clearFocus(force = true); onDismiss() }, modifier = Modifier.testTag("checkin-cancel")) { Text(strings.text(UiTextEntity.CHECKIN_CANCEL)) }
            }
        }
    }
}
