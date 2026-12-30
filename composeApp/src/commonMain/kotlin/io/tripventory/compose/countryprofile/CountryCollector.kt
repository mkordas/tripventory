package io.tripventory.compose.countryprofile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AirportEstimateLabel
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.explore.InkState
import io.tripventory.compose.accent
import io.tripventory.compose.explore.ActionPill
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.domain.RarityTier

/** The collector parts of a country's canonical entity, placed inside its Country Profile. */
internal class CountryCollectorSlots(
    val entityId: String,
    /** Rarity, TP and check-in, below the country name. */
    val header: @Composable (showLogVisit: Boolean) -> Unit,
    val checkInOpen: Boolean,
    val currentInk: () -> InkState?,
    val onQuickVisitSaved: suspend (VisitEpisodeDto, CheckInDates, InkState?) -> Unit,
    val onQuickVisitQueued: suspend () -> Unit,
    /** Parent territories and the places inside, below the essentials. */
    val places: @Composable () -> Unit,
    /** Memory Hunt and the user's own visits, in My story. */
    val story: @Composable () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryCollectorHeader(
    card: EntityDetailDto,
    notice: String?,
    showLogVisit: Boolean,
    onLogVisit: () -> Unit,
    checkIn: @Composable () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val tier = RarityTier.entries.firstOrNull { it.name == card.rarityTier }
    var showDetails by remember(card.id) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, (tier?.accent() ?: MaterialTheme.colorScheme.outlineVariant).copy(alpha = 0.38f)),
        modifier = Modifier.fillMaxWidth().testTag("cp-collector"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (tier != null) {
                    Row(
                        Modifier.heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RarityBadge(tier)
                        if (card.rarityEstimated) AirportEstimateLabel()
                        card.tp?.let {
                            Text(strings.text(UiTextEntity.TP, it), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold, modifier = Modifier.testTag("entity-tp"))
                        }
                        if (!card.rarityBecause.isNullOrBlank()) IconToggleButton(
                            checked = showDetails,
                            onCheckedChange = { focus.clearFocus(force = true); showDetails = it },
                            modifier = Modifier.size(width = 40.dp, height = 48.dp).testTag("entity-rarity-details"),
                        ) {
                            Icon(Icons.Filled.Info, contentDescription = strings.text(UiTextEntity.RARITY_DETAILS), modifier = Modifier.size(18.dp),
                                tint = if (showDetails) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    Text(strings.text(UiTextEntity.NO_RARITY), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp).testTag("entity-no-rarity"))
                }
                if (showLogVisit) ActionPill(
                    text = strings.text(if (card.visited) UiTextEntity.MARK_AGAIN else UiTextEntity.MARK_VISITED),
                    icon = StatIcons.Check,
                    filled = true,
                    modifier = Modifier.testTag("entity-mark-visited"),
                    onClick = onLogVisit,
                )
            }
            if (showDetails) card.rarityBecause?.let {
                Text(strings.text(UiTextEntity.BECAUSE, it), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp).testTag("entity-because"))
            }
            notice?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("entity-notice"))
            }
            checkIn()
        }
    }
}

/** Back control of the Country Profile; [label] names the screen it returns to when that is known. */
@Composable
internal fun CountryBackButton(label: String?, focusOnArrival: Boolean, onBack: () -> Unit) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(focusOnArrival) {
        if (focusOnArrival) {
            withFrameNanos { }
            requester.requestFocus()
        }
    }
    TextButton(
        onClick = { focus.clearFocus(force = true); onBack() },
        modifier = Modifier.heightIn(min = 48.dp).focusRequester(requester).testTag("cp-back-button")
            .then(if (label == null) Modifier.semantics { contentDescription = "Back" } else Modifier),
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(20.dp))
        label?.let { Text(it, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
