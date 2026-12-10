package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextSightAchievements
import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.EntityRefDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/**
 * Separate checklist of manually confirmed milestones for one attraction (TV-238). Confirming is the user's own claim:
 * it never creates, edits or deletes a visit, and undo only revokes the confirmation. Hidden when the attraction has no
 * published achievements.
 */
@Composable
internal fun AttractionAchievementChecklist(
    api: TravelDataApi,
    attractionId: String,
    territories: List<EntityRefDto>,
    today: LocalDate,
    onChanged: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var items by remember(attractionId) { mutableStateOf<List<AttractionAchievementDto>?>(null) }
    var loadFailed by remember(attractionId) { mutableStateOf(false) }
    var failed by remember(attractionId) { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var editing by remember(attractionId) { mutableStateOf<String?>(null) }

    LaunchedEffect(attractionId, reload) {
        try {
            items = api.attractionAchievements(attractionId); loadFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    val list = items
    if (list == null && !loadFailed) return
    if (list != null && list.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("sightach-checklist"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextSightAchievements.TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (list == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextSightAchievements.LOAD_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sightach-load-failed"))
                TextButton(onClick = { reload++ }) { Text(strings.text(UiTextSightAchievements.RETRY)) }
            }
            return@Column
        }
        val progress = achievementProgress(list)
        Text(strings.text(UiTextSightAchievements.PROGRESS, progress.confirmed, progress.total), modifier = Modifier.testTag("sightach-progress"))
        Text(strings.text(UiTextSightAchievements.SEPARATE_NOTE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (failed) Text(strings.text(UiTextSightAchievements.FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sightach-failed"))
        list.forEach { item ->
            val confirmation = item.confirmation
            Card(Modifier.fillMaxWidth().testTag("sightach-${item.slug}")) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.title, fontWeight = FontWeight.SemiBold)
                    Text(item.criterion, style = MaterialTheme.typography.bodySmall)
                    if (confirmation != null) {
                        Text(strings.text(UiTextSightAchievements.CONFIRMED), color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("sightach-confirmed-${item.slug}"))
                        observationSummary(confirmation.observation, territories, strings.text(UiTextSightAchievements.ELEVATION_VALUE, confirmation.observation.observedElevationMeters ?: 0))
                            ?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sightach-summary-${item.slug}")) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (confirmation == null) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        runCatching { api.confirmAttractionAchievement(attractionId, item.slug, AchievementObservationDto()) }
                                            .onSuccess { failed = false; reload++; onChanged() }
                                            .onFailure { if (it is CancellationException) throw it; failed = true }
                                    }
                                },
                                modifier = Modifier.testTag("sightach-confirm-${item.slug}")
                            ) { Text(strings.text(UiTextSightAchievements.CONFIRM)) }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        runCatching { api.revokeAttractionAchievement(attractionId, item.slug) }
                                            .onSuccess { failed = false; editing = null; reload++; onChanged() }
                                            .onFailure { if (it is CancellationException) throw it; failed = true }
                                    }
                                },
                                modifier = Modifier.testTag("sightach-undo-${item.slug}")
                            ) { Text(strings.text(UiTextSightAchievements.UNDO)) }
                            TextButton(onClick = { editing = if (editing == item.slug) null else item.slug }, modifier = Modifier.testTag("sightach-details-${item.slug}")) {
                                Text(strings.text(UiTextSightAchievements.DETAILS))
                            }
                        }
                    }
                    if (confirmation != null && editing == item.slug) {
                        ObservationForm(
                            initial = confirmation.observation, territories = territories, today = today, slug = item.slug,
                            onCancel = { editing = null },
                            onSave = { observation ->
                                scope.launch {
                                    runCatching { api.confirmAttractionAchievement(attractionId, item.slug, observation) }
                                        .onSuccess { failed = false; editing = null; reload++; onChanged() }
                                        .onFailure { if (it is CancellationException) throw it; failed = true }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ObservationForm(
    initial: AchievementObservationDto,
    territories: List<EntityRefDto>,
    today: LocalDate,
    slug: String,
    onCancel: () -> Unit,
    onSave: (AchievementObservationDto) -> Unit,
) {
    val strings = LocalUiStrings.current
    var date by remember(slug) { mutableStateOf(initial.observedOn.orEmpty()) }
    var elevation by remember(slug) { mutableStateOf(initial.observedElevationMeters?.toString().orEmpty()) }
    var territory by remember(slug) { mutableStateOf(initial.observedTerritoryId) }
    var invalid by remember(slug) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("sightach-form-$slug")) {
        OutlinedTextField(
            value = date, onValueChange = { date = it; invalid = false }, singleLine = true,
            label = { Text(strings.text(UiTextSightAchievements.DATE_LABEL)) }, modifier = Modifier.fillMaxWidth().testTag("sightach-date-$slug")
        )
        OutlinedTextField(
            value = elevation, onValueChange = { elevation = it; invalid = false }, singleLine = true,
            label = { Text(strings.text(UiTextSightAchievements.ELEVATION_LABEL)) }, modifier = Modifier.fillMaxWidth().testTag("sightach-elevation-$slug")
        )
        if (territories.isNotEmpty()) {
            Text(strings.text(UiTextSightAchievements.TERRITORY_LABEL), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                territories.forEach { place ->
                    FilterChip(
                        selected = territory == place.id,
                        onClick = { territory = if (territory == place.id) null else place.id },
                        label = { Text(place.name) },
                        modifier = Modifier.testTag("sightach-territory-$slug-${place.id}")
                    )
                }
            }
        }
        if (invalid) Text(strings.text(UiTextSightAchievements.INVALID), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sightach-invalid-$slug"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { buildObservation(date, elevation, territory, today)?.let(onSave) ?: run { invalid = true } },
                modifier = Modifier.testTag("sightach-save-$slug")
            ) { Text(strings.text(UiTextSightAchievements.SAVE)) }
            TextButton(onClick = onCancel) { Text(strings.text(UiTextSightAchievements.CANCEL)) }
        }
    }
}

/** One plain line with whatever the user recorded; null when they recorded nothing. */
internal fun observationSummary(observation: AchievementObservationDto, territories: List<EntityRefDto>, elevationText: String): String? {
    val parts = listOfNotNull(
        observation.observedOn,
        observation.observedTerritoryId?.let { id -> territories.firstOrNull { it.id == id }?.name },
        observation.observedElevationMeters?.let { elevationText },
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}
