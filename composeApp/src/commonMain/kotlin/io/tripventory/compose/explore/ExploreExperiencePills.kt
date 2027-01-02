package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.experience.MonthWindow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal enum class ExploreExperiencePillKind {
    WORLD_JOURNEY,
    MAJOR_DETOUR,
    BOOK_AHEAD,
    CROWDED_PEAK,
    BEST_NOW,
}

internal fun currentUtcMonth(): Int =
    Clock.System.now().toLocalDateTime(TimeZone.UTC).monthNumber

internal fun resolveExploreExperiencePills(
    experience: ExperienceSummaryDto?,
    currentUtcMonth: Int,
): List<ExploreExperiencePillKind> {
    if (experience == null) return emptyList()
    return buildList {
        when (experience.detourWorthiness) {
            DetourWorthiness.WORLD_JOURNEY -> add(ExploreExperiencePillKind.WORLD_JOURNEY)
            DetourWorthiness.MAJOR_DETOUR -> add(ExploreExperiencePillKind.MAJOR_DETOUR)
            else -> Unit
        }
        if (experience.advanceBookingRequired == true) add(ExploreExperiencePillKind.BOOK_AHEAD)
        if (experience.highCrowdRisk == true) add(ExploreExperiencePillKind.CROWDED_PEAK)
        if (currentUtcMonth in 1..12 && MonthWindow.containsMonth(experience.bestMonthsMask, currentUtcMonth)) {
            add(ExploreExperiencePillKind.BEST_NOW)
        }
    }.take(2)
}

private data class ExperiencePillStyle(
    val label: String,
    val icon: ImageVector,
    val background: Color,
    val foreground: Color,
    val border: Color,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreExperiencePillRow(
    experience: ExperienceSummaryDto?,
    currentUtcMonth: Int,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    iconsOnly: Boolean = false,
) {
    val pills = resolveExploreExperiencePills(experience, currentUtcMonth)
    if (pills.isEmpty()) return
    val strings = LocalUiStrings.current

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        pills.forEach { pill ->
            val style = when (pill) {
                ExploreExperiencePillKind.WORLD_JOURNEY -> ExperiencePillStyle(
                    label = strings.text(UiTextExperience.detourKey(DetourWorthiness.WORLD_JOURNEY)),
                    icon = StatIcons.Explore,
                    background = TripventorySemanticColors.achievementContainer,
                    foreground = TripventorySemanticColors.onAchievementContainer,
                    border = TripventorySemanticColors.achievement.copy(alpha = 0.40f),
                )
                ExploreExperiencePillKind.MAJOR_DETOUR -> ExperiencePillStyle(
                    label = strings.text(UiTextExperience.detourKey(DetourWorthiness.MAJOR_DETOUR)),
                    icon = StatIcons.Explore,
                    background = TripventorySemanticColors.successContainer,
                    foreground = TripventorySemanticColors.onSuccessContainer,
                    border = TripventorySemanticColors.success.copy(alpha = 0.40f),
                )
                ExploreExperiencePillKind.BOOK_AHEAD -> ExperiencePillStyle(
                    label = strings.text(UiTextExperience.PREVIEW_BOOK_AHEAD),
                    icon = ExperienceGlyphs.Ticket,
                    background = TripventorySemanticColors.warning.copy(alpha = 0.14f),
                    foreground = TripventorySemanticColors.warning,
                    border = TripventorySemanticColors.warning.copy(alpha = 0.35f),
                )
                ExploreExperiencePillKind.CROWDED_PEAK -> ExperiencePillStyle(
                    label = strings.text(UiTextExperience.PREVIEW_CROWDED_PEAK),
                    icon = StatIcons.Groups,
                    background = TripventorySemanticColors.warning.copy(alpha = 0.14f),
                    foreground = TripventorySemanticColors.warning,
                    border = TripventorySemanticColors.warning.copy(alpha = 0.35f),
                )
                ExploreExperiencePillKind.BEST_NOW -> ExperiencePillStyle(
                    label = strings.text(UiTextExperience.PREVIEW_BEST_NOW),
                    icon = StatIcons.CalendarMonth,
                    background = TripventorySemanticColors.successContainer,
                    foreground = TripventorySemanticColors.onSuccessContainer,
                    border = TripventorySemanticColors.success.copy(alpha = 0.40f),
                )
            }
            if (iconsOnly) {
                Icon(style.icon, style.label, Modifier.size(15.dp).testTag("$tagPrefix-pill-${pill.name.lowercase()}"),
                    tint = style.foreground)
            } else Surface(
                shape = RoundedCornerShape(50),
                color = style.background,
                border = BorderStroke(1.dp, style.border),
                modifier = Modifier.testTag("$tagPrefix-pill-${pill.name.lowercase()}"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = style.icon,
                        contentDescription = null,
                        tint = style.foreground,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = style.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = style.foreground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
