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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.shared.countryprofile.CountryProfileDto
import io.tripventory.shared.countryprofile.CountryRoutePlanner
import io.tripventory.shared.countryprofile.ItineraryStyle

/**
 * Plan section: Destination Score v1.0 component bars, itinerary style selector (Express/Essential/Deep),
 * duration chips, honest regional-inspiration notice, and 12-month seasonality spectrum.
 */
@Composable
internal fun CountryPlanSection(
    profile: CountryProfileDto,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    var style by remember { mutableStateOf(ItineraryStyle.ESSENTIAL) }
    var days by remember { mutableIntStateOf(profile.score.recommendedDaysMin ?: 5) }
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
                                .clickable { style = opt }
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
                    listOf(1, 3, 5, 7, 14).forEach { d ->
                        val active = days == d
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color(0xFF48B591).copy(alpha = 0.24f) else Color(0xFF1A2233))
                                .clickable { days = d }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "${d}d",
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
