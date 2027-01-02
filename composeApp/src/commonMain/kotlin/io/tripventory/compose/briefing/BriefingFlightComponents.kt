package io.tripventory.compose.briefing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings

private val BriefingAmber = Color(0xFFF5B041)

data class UpcomingPictogramState(
    val loungeLabel: String,
    val loungeCountOrSymbol: String,
    val liquidsLabel: String,
    val liquidsValue: String,
    val sizerLabel: String,
    val sizerValue: String,
    val scaleLabel: String,
    val scaleValue: String,
    val wifiLabel: String,
    val wifiValue: String,
    val isWarning: Boolean = false,
)

/**
 * Single row of 5 custom vector pictograms for Future Flights list (TV-1198 Section 5).
 * Order: Lounge chair, Liquids drop, Baggage sizer, Baggage scale, Wi-Fi.
 * No horizontal scroll; 48dp minimum touch targets; full screen-reader labels.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpcomingFlightPictogramRow(
    state: UpcomingPictogramState,
    onOpenLounges: () -> Unit,
    onOpenLiquids: () -> Unit,
    onOpenBaggageSizer: () -> Unit,
    onOpenBaggageScale: () -> Unit,
    onOpenWifi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (state.isWarning) BriefingAmber else MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(
        modifier = modifier.fillMaxWidth().testTag("briefing-pictogram-row"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PictogramChip(BriefingVectorIcons.LoungeChair, state.loungeCountOrSymbol, state.loungeLabel, tint, "briefing-icon-lounge", onOpenLounges)
        PictogramChip(BriefingVectorIcons.LiquidsDrop, state.liquidsValue, state.liquidsLabel, tint, "briefing-icon-liquids", onOpenLiquids)
        PictogramChip(BriefingVectorIcons.BaggageSizer, state.sizerValue, state.sizerLabel, tint, "briefing-icon-sizer", onOpenBaggageSizer)
        PictogramChip(BriefingVectorIcons.BaggageScale, state.scaleValue, state.scaleLabel, tint, "briefing-icon-scale", onOpenBaggageScale)
        PictogramChip(BriefingVectorIcons.WifiSignal, state.wifiValue, state.wifiLabel, tint, "briefing-icon-wifi", onOpenWifi)
    }
}

@Composable
private fun PictogramChip(
    icon: ImageVector,
    shortValue: String,
    accessibilityLabel: String,
    tint: Color,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = accessibilityLabel }
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
        Text(
            text = shortValue,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Compact mobile-first Overview "Next flight" panel (TV-1198 Section 5B).
 * Uses sole dark theme surface with separators; renders only when a real upcoming flight exists.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NextFlightOverviewCard(
    localDateTimeLabel: String,
    routeAndFlightLabel: String,
    contextLine: String,
    primaryActionLabel: String,
    waterHintLabel: String?,
    loungeHintLabel: String?,
    airportIata: String,
    onOpenFlight: () -> Unit,
    onPrimaryAction: () -> Unit,
    onOpenWater: () -> Unit,
    onOpenLounges: () -> Unit,
    onOpenFullAirportGuide: (() -> Unit)?,
    modifier: Modifier = Modifier,
    quickFacts: UpcomingPictogramState? = null,
    onOpenQuickFact: ((BriefingGuideSection)->Unit)? = null,
) {
    val strings = LocalUiStrings.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("overview-next-flight"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onOpenFlight),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.text("briefing.next_flight"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(localDateTimeLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = routeAndFlightLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(contextLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if(quickFacts!=null&&onOpenQuickFact!=null) UpcomingFlightPictogramRow(quickFacts,
                {onOpenQuickFact(BriefingGuideSection.LOUNGE)},{onOpenQuickFact(BriefingGuideSection.SECURITY)},
                {onOpenQuickFact(BriefingGuideSection.BAGGAGE)},{onOpenQuickFact(BriefingGuideSection.BAGGAGE)},
                {onOpenQuickFact(BriefingGuideSection.WIFI)})
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = onPrimaryAction, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(primaryActionLabel, fontWeight = FontWeight.SemiBold)
                }
                if (waterHintLabel != null) {
                    TextButton(onClick = onOpenWater, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(waterHintLabel)
                    }
                }
                if (loungeHintLabel != null) {
                    TextButton(onClick = onOpenLounges, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(loungeHintLabel)
                    }
                }
            }
            if (onOpenFullAirportGuide != null) {
                TextButton(onClick = onOpenFullAirportGuide, modifier = Modifier.heightIn(min = 48.dp).testTag("overview-see-all-airport")) {
                    Text(strings.text("briefing.see_all_airport", airportIata))
                }
            }
        }
    }
}

/**
 * Single Airport Essentials block embedded inside `FlightDetailPage.kt` (TV-1198 Section 5).
 * Never duplicates live gate, weather, status, or booking ref from FlightHeaderCard / FlightLiveStateCard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AirportEssentialsCard(
    contextLine: String,
    primaryDecision: String,
    availableTerminals: List<String>,
    selectedTerminal: String?,
    isPreviewOnly: Boolean,
    secondaryHints: List<String>,
    onSelectTerminalPreview: (String) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenBaggage: () -> Unit,
    onOpenWifi: () -> Unit,
    onOpenLounges: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth().testTag("flight-airport-essentials"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(contextLine, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (isPreviewOnly) {
                    Text("Preview", style = MaterialTheme.typography.labelSmall, color = BriefingAmber)
                }
            }
            Text(primaryDecision, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (availableTerminals.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in availableTerminals) {
                        val active = t.equals(selectedTerminal, ignoreCase = true)
                        TextButton(
                            onClick = { onSelectTerminalPreview(t) },
                            modifier = Modifier.heightIn(min = 48.dp).semantics { selected = active }.testTag("essentials-terminal-$t"),
                        ) {
                            Text(
                                text = t.uppercase(),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            secondaryHints.take(2).forEach { hint ->
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp).testTag("essentials-toggle")) {
                    Text(if (expanded) "Hide shortcuts" else "More essentials")
                }
                TextButton(onClick = onOpenGuide, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Full guide")
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onOpenLounges, modifier = Modifier.heightIn(min = 48.dp)) { Text("Lounges") }
                        TextButton(onClick = onOpenBaggage, modifier = Modifier.heightIn(min = 48.dp)) { Text("Hand luggage") }
                        TextButton(onClick = onOpenWifi, modifier = Modifier.heightIn(min = 48.dp)) { Text("Wi-Fi") }
                    }
                }
            }
        }
    }
}
