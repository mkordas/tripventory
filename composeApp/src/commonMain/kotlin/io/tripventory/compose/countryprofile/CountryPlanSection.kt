package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalPlaceQuickActions
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.PlaceActionTarget
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.UnvisitedPlaceActionDialog
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.countryprofile.CountryProfileDto
import io.tripventory.shared.countryprofile.CountryRoutePlanner
import io.tripventory.shared.countryprofile.ItineraryStyle
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

/**
 * Plan section: Destination Score v1.0 component bars, itinerary style selector (Express/Essential/Deep),
 * duration chips, honest regional-inspiration notice, and 12-month seasonality spectrum.
 */
@Composable
internal fun CountryPlanSection(
    profile: CountryProfileDto,
    modifier: Modifier = Modifier,
    airportCatalogue: AirportOfflineCatalogue? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val quickActions = LocalPlaceQuickActions.current
    var airportsByIata by remember(airportCatalogue, profile.mapKey) {
        mutableStateOf<Map<String, AirportSnapshotEntryDto>>(emptyMap())
    }
    LaunchedEffect(airportCatalogue, profile.gateways) {
        if (airportCatalogue != null && profile.gateways.isNotEmpty()) {
            airportsByIata = airportCatalogue.all().associateBy { it.iataCode.uppercase() }
        }
    }
    var pendingAirport by remember(profile.mapKey) { mutableStateOf<PlaceActionTarget.Airport?>(null) }
    val activeAirport = pendingAirport
    if (activeAirport != null && quickActions != null) {
        UnvisitedPlaceActionDialog(
            target = activeAirport,
            actions = quickActions,
            onDismiss = { pendingAirport = null },
        )
    }
    var style by remember(profile.mapKey) { mutableStateOf(ItineraryStyle.ESSENTIAL) }
    val short = profile.score.recommendedDaysMin ?: 3
    val deep = profile.score.recommendedDaysMax ?: 14
    val standard = (short + deep) / 2
    var days by remember(profile.mapKey) { mutableIntStateOf(standard) }
    val itinerary = remember(profile.highlights, days, style) {
        CountryRoutePlanner.build(profile.highlights, days, style)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Destination Score v1.0 transparent component breakdown
        val sc = profile.score
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${strings.text(UiTextCountryProfile.SCORE_DEST)} · ${sc.version}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                ScoreBar("Signature (45%)", sc.signatureScore, Color(0xFF879CF3))
                ScoreBar("Best Day (30%)", sc.bestDayScore, Color(0xFF48B591))
                ScoreBar("Depth (15%)", sc.depthScore, Color(0xFFDEB878))
                ScoreBar("Diversity (10%)", sc.diversityScore, Color(0xFFA78BFA))
                if (sc.singleIconFloorApplied) {
                    Text(
                        text = "Single-icon floor applied (S ≥ 9.5 & B ≥ 9.0 → min S − 1.0)",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFDEB878),
                    )
                }
                if (sc.count95Plus > 0 || sc.count90Plus > 0 || sc.count85Plus > 0 || sc.unreviewedCount > 0) {
                    val parts = buildList {
                        if (sc.count95Plus > 0) add("9.5+: ${sc.count95Plus}")
                        if (sc.count90Plus > 0) add("9+: ${sc.count90Plus}")
                        if (sc.count85Plus > 0) add("8.5+: ${sc.count85Plus}")
                        if (sc.unreviewedCount > 0) add("${sc.unreviewedCount} queued")
                    }
                    Text(
                        text = parts.joinToString("  ·  "),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFCBD6FF),
                    )
                }
            }
        }

        // Itinerary builder controls
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ItineraryStyle.EXPRESS to strings.text(UiTextCountryProfile.PLAN_EXPRESS),
                        ItineraryStyle.ESSENTIAL to strings.text(UiTextCountryProfile.PLAN_ESSENTIAL),
                        ItineraryStyle.DEEP_DIVE to strings.text(UiTextCountryProfile.PLAN_DEEP),
                    ).forEach { (opt, label) ->
                        val active = style == opt
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color(0xFF879CF3).copy(alpha = 0.25f) else Color(0xFF1A2233))
                                .clickable {
                                    style = opt
                                    days = when (opt) {
                                        ItineraryStyle.EXPRESS -> short
                                        ItineraryStyle.ESSENTIAL -> standard
                                        ItineraryStyle.DEEP_DIVE -> deep
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) Color(0xFFCBD6FF) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(short, standard, deep).distinct().forEach { d ->
                        val active = days == d
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color(0xFF48B591).copy(alpha = 0.24f) else Color(0xFF1A2233))
                                .clickable { days = d }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "$d ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) Color(0xFF7BE0BE) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    text = strings.text(UiTextCountryProfile.PLAN_INSPIRATION),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFB96D),
                )
                if (itinerary.plan.isEmpty()) {
                    Text(
                        text = profile.score.signatureHighlightTitle ?: strings.text(UiTextCountryProfile.UNKNOWN),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    itinerary.plan.forEachIndexed { idx, dayPlan ->
                        if (idx > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                        Text(
                            text = "Day ${dayPlan.dayNumber}: ${dayPlan.highlightTitles.joinToString(" · ")}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        // 12-month seasonality spectrum (when present)
        if (profile.seasonality.size == 12) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("12-month spectrum", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Canvas(modifier = Modifier.fillMaxWidth().height(72.dp)) {
                        val barW = size.width / 12f
                        val maxT = profile.seasonality.mapNotNull { it.tempMaxC }.maxOrNull()?.coerceAtLeast(10.0) ?: 30.0
                        profile.seasonality.sortedBy { it.month }.forEachIndexed { idx, m ->
                            val t = (m.tempMaxC ?: 10.0).coerceAtLeast(2.0)
                            val frac = (t / maxT).toFloat().coerceIn(0.18f, 1f)
                            val color = when {
                                m.recommended -> Color(0xFF48B591)
                                m.caution -> Color(0xFFFFB96D)
                                else -> Color(0xFF879CF3).copy(alpha = 0.55f)
                            }
                            val h = size.height * frac
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(idx * barW + 3f, size.height - h),
                                size = Size((barW - 6f).coerceAtLeast(4f), h),
                                cornerRadius = CornerRadius(4f),
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D").forEach { lbl ->
                            Text(lbl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Gateway airports (when commercial airports exist in the catalogue)
        if (profile.gateways.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Gateway airports",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    profile.gateways.forEachIndexed { idx, gw ->
                        if (idx > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                        val snapshot = airportsByIata[gw.iata.uppercase()]
                        val canTap = quickActions != null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (canTap) {
                                        Modifier.clickable(role = Role.Button) {
                                            focus.clearFocus(force = true)
                                            if (gw.visited && snapshot != null) {
                                                quickActions?.onOpenEntityCard(snapshot.geoEntityId, false)
                                            } else {
                                                pendingAirport = PlaceActionTarget.Airport(
                                                    iata = gw.iata,
                                                    name = snapshot?.name ?: gw.name,
                                                    airport = snapshot,
                                                )
                                            }
                                        }
                                    } else Modifier
                                )
                                .padding(vertical = 6.dp, horizontal = 4.dp)
                                .testTag("cp-gateway-${gw.iata}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (gw.visited) Color(0xFF48B591).copy(alpha = 0.2f)
                                            else Color(0xFF879CF3).copy(alpha = 0.2f)
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = gw.iata,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (gw.visited) Color(0xFFA9E9D1) else Color(0xFFCBD6FF),
                                    )
                                }
                                Text(
                                    text = gw.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                gw.annualPassengers?.let { pax ->
                                    val label = when {
                                        pax >= 1_000_000 -> "${(kotlin.math.round(pax / 100_000.0) / 10.0)}M"
                                        pax >= 1_000 -> "${(pax / 1_000)}k"
                                        else -> "$pax"
                                    }
                                    Text(
                                        text = gw.passengerYear?.let { "$label ($it)" } ?: label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (canTap) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreBar(label: String, value: Double?, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = value?.let { "${(kotlin.math.round(it * 10) / 10.0)}" } ?: "—",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Color(0xFF1A2233)),
        ) {
            if (value != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((value / 10.0).toFloat().coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(color),
                )
            }
        }
    }
}
