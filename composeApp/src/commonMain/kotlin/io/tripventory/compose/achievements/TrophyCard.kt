package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.LocalUiStrings
import androidx.compose.material3.Icon
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.labelKey
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory

/** One tier of one Achievement family: title, tier badge, the threshold and whether it is unlocked. */
@Composable
internal fun TrophyCard(trophy: Trophy, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val tier = trophy.tier
    val accent = tier.tier.accent()
    Card(
        modifier = modifier.fillMaxWidth()
            .testTag("trophy-${trophy.family.familyId}-${tier.tier.name.lowercase()}"),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (tier.unlocked) accent else MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val count = trophy.family.collected
            val showProgress = !tier.unlocked && count != null && tier.threshold > 0
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                if (showProgress && count != null) {
                    CircularProgressIndicator(
                        progress = { (count.toFloat() / tier.threshold).coerceIn(0f, 1f) },
                        modifier = Modifier.size(36.dp).testTag("trophy-progress-${trophy.family.familyId}-${tier.tier.name.lowercase()}"),
                        color = if (count > 0) accent else androidx.compose.ui.graphics.Color.Transparent,
                        trackColor = MaterialTheme.colorScheme.outlineVariant,
                        strokeWidth = 3.dp,
                        strokeCap = StrokeCap.Butt,
                    )
                }
                if (tier.unlocked) {
                    RarityBadge(tier.tier)
                } else {
                    Icon(
                        imageVector = when (AchievementsLogic.domainOf(trophy.family.familyId)) {
                            VaultDomain.COUNTRIES -> StatIcons.Public
                            VaultDomain.AIRPORTS -> StatIcons.FlightTakeoff
                            VaultDomain.LANDMARKS -> StatIcons.Landscape
                            VaultDomain.CAPITALS -> StatIcons.LocationCity
                            VaultDomain.AIRCRAFT -> TripventoryIcons.Flight
                        },
                        contentDescription = strings.text(tier.tier.labelKey()),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp).testTag("rarity-badge-${tier.tier.name.lowercase()}"),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                val title = strings.text(trophy.family.titleKey)
                Text(
                    if (showProgress) title else strings.text("achievements.trophy_title_threshold", title, tier.threshold),
                    fontWeight = FontWeight.SemiBold
                )
                if (showProgress && count != null) {
                    Text("$count / ${tier.threshold}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (tier.unlocked || count == null) {
                    Text(
                        strings.text(if (tier.unlocked) UiTextAchievements.UNLOCKED else UiTextAchievements.LOCKED),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (tier.unlocked && tier.evidenceArt.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 8.dp)
                            .testTag("trophy-member-art-${trophy.family.familyId}-${tier.tier.name.lowercase()}")
                    ) {
                        tier.evidenceArt.forEach { art ->
                            PlaceArt(
                                artKey = art.artKey,
                                category = CollectibleCategory.fromPlaceCode(art.categoryCode),
                                state = InkState.INKED,
                                size = 32.dp,
                                reducedMotion = true,
                                readyTestTag = "trophy-evidence-art-${art.id}",
                                contentDescription = strings.text(
                                    UiTextAchievements.MEMBER_ART,
                                    art.name ?: strings.text(trophy.family.titleKey)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
