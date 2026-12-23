package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.UiTextSettings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.PersonalSightWeights
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.evaluateCombined

/** Navigation callback to open the global Personal fit Settings destination (`#/settings/personal-fit`). */
internal val LocalOpenPersonalFitSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Compact Tripventory emblem symbolizing personalized travel scoring (no verbose label needed). */
internal object PersonalFitEmblem {
    val Mark: ImageVector by lazy {
        ImageVector.Builder(
            name = "Tripventory.PersonalFitEmblem",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(
                "M12 2.5L14.4 8.6L20.5 11L14.4 13.4L12 19.5L9.6 13.4L3.5 11L9.6 8.6Z" +
                    "M18.8 15.8L19.6 17.8L21.6 18.6L19.6 19.4L18.8 21.4L18 19.4L16 18.6L18 17.8Z"
            ),
            fill = SolidColor(Color.Black),
        ).build()
    }
}

/**
 * Compact default score pill showing the personal score when interests are active
 * (otherwise the universal score) paired only with the visual [PersonalFitEmblem].
 * Maintains a 48 dp minimum touch target around a visually compact pill.
 */
@Composable
internal fun PersonalScorePill(
    score: SightScore,
    personalInterests: Set<TravelerInterestPreset>,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val personalized = personalInterests.isNotEmpty()
    val displayTenths = remember(score, personalInterests) {
        if (!personalized) score.displayedTenths()
        else ExperienceFitEvaluator.evaluateCombined(personalInterests, score, null).personalScoreTenths
            ?: score.displayedTenths()
    }
    val deltaTenths = displayTenths - score.displayedTenths()
    val formatted = strings.decimal(displayTenths / 10.0, 1)
    val a11yLabel = if (personalized) {
        "${strings.text(UiTextExperience.PERSONAL_FIT)} · $formatted"
    } else {
        "${strings.text(UiTextWorld.SIGHT_SCORE_TITLE)} · $formatted"
    }
    val accent = if (personalized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val containerColor = if (personalized) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    }
    val borderColor = if (personalized) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.36f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)
    }

    Box(
        modifier = modifier
            .heightIn(min = if (onClick != null) 48.dp else 0.dp)
            .widthIn(min = if (onClick != null) 48.dp else 0.dp)
            .clip(RoundedCornerShape(50))
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .semantics { contentDescription = a11yLabel }
            .testTag(tag),
        contentAlignment = Alignment.CenterStart,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = PersonalFitEmblem.Mark,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = accent,
                )
                Text(
                    text = formatted,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = if (personalized) MaterialTheme.colorScheme.onSurface else accent,
                    maxLines = 1,
                    softWrap = false,
                )
                if (personalized && deltaTenths != 0) {
                    val sign = if (deltaTenths > 0) "+" else ""
                    Text(
                        text = "$sign${strings.decimal(deltaTenths / 10.0, 1)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = if (deltaTenths > 0) TripventorySemanticColors.success else TripventorySemanticColors.warning,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * Compact trigger pill used on collections/hubs to inspect or quickly adjust global personal fit.
 * Maintains a 48 dp minimum touch target around a visually compact emblem pill.
 */
@Composable
internal fun PersonalFitAdjustEmblem(
    activeCount: Int,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val active = activeCount > 0
    val accent = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val a11yLabel = if (active) {
        "${strings.text(UiTextExperience.SCORE_ADJUST)} ($activeCount)"
    } else {
        strings.text(UiTextExperience.SCORE_ADJUST)
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = a11yLabel }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = if (active) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                1.dp,
                if (active) accent.copy(alpha = 0.36f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PersonalFitEmblem.Mark, contentDescription = null, modifier = Modifier.size(14.dp), tint = accent)
                if (active) {
                    Text(
                        activeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                }
            }
        }
    }
}

/**
 * Score details & quick-adjustment modal opened by clicking a [PersonalScorePill] or [PersonalFitAdjustEmblem].
 * Exposes the personal breakdown, the universal score reference, instant global preset toggles,
 * and a navigable link to `#/settings/personal-fit`.
 */
@Composable
internal fun PersonalFitDetailDialog(
    title: String?,
    score: SightScore?,
    personalInterests: Set<TravelerInterestPreset>,
    preferredCurrency: String?,
    onToggleInterest: (TravelerInterestPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val openSettings = LocalOpenPersonalFitSettings.current
    val fit = remember(personalInterests, score) {
        if (personalInterests.isEmpty() || score == null) null
        else ExperienceFitEvaluator.evaluateCombined(personalInterests, score, null)
    }
    // The app-wide SelectionContainer must never register selectable text in a separate dialog root.
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        PersonalFitEmblem.Mark,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        title ?: strings.text(UiTextSettings.GROUP_PERSONAL_FIT),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            text = {
                val dialogFocus = LocalFocusManager.current
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("personal-fit-detail-dialog"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (score != null) {
                        fit?.personalScoreTenths?.let { personalTenths ->
                            val rawWeights = (0..4).map { index ->
                                (personalInterests.sumOf { it.rawImportance[index] } * 2 + personalInterests.size) /
                                    (2 * personalInterests.size)
                            }
                            PersonalFitGaugeCard(personalTenths, score, PersonalSightWeights.normalize(rawWeights))
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("personal-fit-universal-score"),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    strings.text(UiTextExperience.SCORE_UNIVERSAL),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    score.display(strings),
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                    Text(
                        strings.text(UiTextExperience.SCORE_ADJUST),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ExperienceInterestGrid(personalInterests) { preset ->
                        if (preset in personalInterests) dialogFocus.clearFocus(force = true)
                        onToggleInterest(preset)
                    }
                    val currencyLabel = preferredCurrency?.let {
                        "${strings.text(UiTextSettings.PERSONAL_FIT_CURRENCY)}: $it · ${strings.text(UiTextExperience.CURRENCY_IN_SETTINGS)}"
                    } ?: strings.text(UiTextExperience.CURRENCY_IN_SETTINGS)
                    Text(
                        currencyLabel,
                        modifier = Modifier
                            .let {
                                if (openSettings != null) it.clickable(role = Role.Button) {
                                    dialogFocus.clearFocus(force = true)
                                    onDismiss()
                                    openSettings()
                                } else it
                            }
                            .testTag("personal-fit-dialog-settings-link"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (openSettings != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                val dialogFocus = LocalFocusManager.current
                TextButton(
                    onClick = { dialogFocus.clearFocus(force = true); onDismiss() },
                    modifier = Modifier.testTag("personal-fit-dialog-done"),
                ) {
                    Text(strings.text(UiText.DONE))
                }
            },
        )
    }
}
