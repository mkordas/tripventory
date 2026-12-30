package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.rememberOpenMapPoint
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.domain.RarityTier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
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
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.UiTextSightAchievements
import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.ExperienceGuideDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

// Rarity-only successors retain the same artwork as their immutable historical definitions.
private val milestoneVersionSuffix = Regex("-v[1-9][0-9]*$")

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
    experienceGuide: ExperienceGuideDto? = null,
    onOpenExperienceGuide: () -> Unit = {},
    onChanged: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val openMap = rememberOpenMapPoint()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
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
    EntitySection(
        strings.text(UiTextSightAchievements.TITLE), Modifier.testTag("sightach-checklist"),
        trailing = list?.filterNot { it.archived }?.takeIf { it.isNotEmpty() }?.let { all ->
            {
                Text(
                    strings.text(UiTextSightAchievements.TP_TOTAL, all.filter { it.countsTowardProgress }.sumOf { it.tp }, all.sumOf { it.tp }),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("sightach-tp-total")
                )
            }
        },
    ) {
        if (list == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextSightAchievements.LOAD_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sightach-load-failed"))
                TextButton(onClick = { reload++ }) { Text(strings.text(UiTextSightAchievements.RETRY)) }
            }
            return@EntitySection
        }
        val progress = achievementProgress(list)
        if (progress.total > 0) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                strings.text(UiTextSightAchievements.PROGRESS, progress.confirmed, progress.total),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("sightach-progress")
            )
            LinearProgressIndicator(
                progress = { if (progress.total == 0) 0f else progress.confirmed.toFloat() / progress.total },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Icon(StatIcons.Info, contentDescription = null, modifier = Modifier.size(16.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(strings.text(UiTextSightAchievements.SEPARATE_NOTE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        achievementPrepFactor(experienceGuide)?.let { prepFactor ->
            val warning = TripventorySemanticColors.warning
            Surface(
                onClick = onOpenExperienceGuide,
                shape = RoundedCornerShape(12.dp),
                color = warning.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, warning.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sightach-prep-hint"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(ExperienceGlyphs.factor(prepFactor.code), contentDescription = null, tint = warning, modifier = Modifier.size(18.dp))
                    Text(
                        strings.text(UiTextSightAchievements.PREP_HINT, strings.text(UiTextExperience.factorKey(prepFactor.code)), strings.text(UiTextExperience.TITLE)),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(ExperienceGlyphs.ChevronRight, contentDescription = null, tint = warning, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (failed) Text(strings.text(UiTextSightAchievements.FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sightach-failed"))
        val illustrations = rememberMilestoneArtwork(attractionId)
        list.forEach { item ->
            val confirmation = item.confirmation
            val art = illustrations[item.slug] ?: illustrations[item.slug.replace(milestoneVersionSuffix, "")]
            val accent = TripventorySemanticColors.success
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (confirmation != null) accent.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, if (confirmation != null) accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("sightach-${item.slug}")
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(60.dp, 48.dp), contentAlignment = Alignment.Center) {
                            if (art == null) {
                                StatusBadge(if (confirmation != null) StatIcons.CheckCircle else StatIcons.EmojiEvents, active = confirmation != null)
                            } else {
                                Image(
                                    imageVector = art, contentDescription = null,
                                    modifier = Modifier.size(60.dp, 48.dp).clip(RoundedCornerShape(8.dp))
                                        .testTag("sightach-art-${item.slug}"),
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            RarityTier.entries.firstOrNull { it.name == item.tier }?.let { tier ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                    if (confirmation != null && art != null) {
                                        Icon(StatIcons.CheckCircle, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                                    }
                                    RarityBadge(tier)
                                    if (!item.archived || item.countsTowardProgress) {
                                        Text(strings.text(UiTextEntity.TP, item.tp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("sightach-tp-${item.slug}"))
                                    }
                                }
                            }
                            Text(item.criterion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (item.archived) {
                                Text(
                                    strings.text(if (item.countsTowardProgress) UiTextSightAchievements.ARCHIVED else UiTextSightAchievements.SUPERSEDED),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("sightach-archived-${item.slug}")
                                )
                            }
                            if (confirmation != null) {
                                Text(strings.text(UiTextSightAchievements.CONFIRMED), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent, modifier = Modifier.padding(top = 4.dp).testTag("sightach-confirmed-${item.slug}"))
                                observationSummary(confirmation.observation, territories, strings.text(UiTextSightAchievements.ELEVATION_VALUE, confirmation.observation.observedElevationMeters ?: 0))
                                    ?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sightach-summary-${item.slug}")) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (confirmation == null && !item.archived) {
                            ActionPill(
                                text = strings.text(UiTextSightAchievements.CONFIRM), icon = StatIcons.Check, filled = true,
                                modifier = Modifier.testTag("sightach-confirm-${item.slug}"),
                                onClick = {
                                    scope.launch {
                                        runCatching { api.confirmAttractionAchievement(attractionId, item.slug, AchievementObservationDto()) }
                                            .onSuccess { failed = false; reload++; onChanged() }
                                            .onFailure { if (it is CancellationException) throw it; failed = true }
                                    }
                                },
                            )
                        } else if (confirmation != null) {
                            ActionPill(
                                text = strings.text(UiTextSightAchievements.UNDO), filled = false,
                                modifier = Modifier.testTag("sightach-undo-${item.slug}"),
                                onClick = {
                                    scope.launch {
                                        focus.clearFocus(force = true)
                                        runCatching { api.revokeAttractionAchievement(attractionId, item.slug) }
                                            .onSuccess { failed = false; editing = null; reload++; onChanged() }
                                            .onFailure { if (it is CancellationException) throw it; failed = true }
                                    }
                                },
                            )
                            if (!item.archived) TextButton(onClick = { editing = if (editing == item.slug) null else item.slug }, modifier = Modifier.testTag("sightach-details-${item.slug}")) {
                                Text(strings.text(UiTextSightAchievements.DETAILS))
                            }
                        }
                        val latitude = item.latitude
                        val longitude = item.longitude
                        if (latitude != null && longitude != null) {
                            ActionPill(
                                text = strings.text(UiTextSightAchievements.NAVIGATE), icon = StatIcons.Navigation, filled = false,
                                modifier = Modifier.testTag("sightach-navigate-${item.slug}"),
                                onClick = { openMap(latitude, longitude, item.title) },
                            )
                        }
                    }
                    confirmation?.id?.let { confirmationId ->
                        io.tripventory.compose.wrapped.MotionShareAction(
                            visible = io.tripventory.shared.domain.motion.MotionShareEligibility.confirmedExperience(true, item.archived),
                            labelKey = io.tripventory.compose.wrapped.MotionShareLabels.EXPERIENCE,
                            testTag = "sightach-share-${item.slug}",
                            launch = io.tripventory.compose.wrapped.experienceStory(confirmationId),
                        )
                    }
                    if (!item.archived && confirmation != null && editing == item.slug) {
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

/** A compact rounded action: a soft tinted fill for the main step, an outline for the rest, or [solid] for the single primary action of a dialog (never a full-width block). */
@Composable
internal fun ActionPill(
    text: String, filled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null, enabled: Boolean = true, solid: Boolean = false
) {
    val accent = MaterialTheme.colorScheme.primary
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
    val padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 0.dp)
    if (solid) {
        androidx.compose.material3.Button(
            onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50), contentPadding = padding,
            modifier = modifier.height(40.dp), content = content,
        )
    } else if (filled) {
        androidx.compose.material3.FilledTonalButton(
            onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50), contentPadding = padding,
            colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = accent.copy(alpha = 0.14f), contentColor = accent),
            modifier = modifier.height(36.dp), content = content,
        )
    } else {
        OutlinedButton(
            onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50), contentPadding = padding,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = modifier.height(36.dp), content = content,
        )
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
        io.tripventory.compose.StepDateField(
            value = date, onValueChange = { date = it; invalid = false }, label = strings.text(UiTextSightAchievements.DATE_LABEL),
            tag = "sightach-date-$slug"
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
