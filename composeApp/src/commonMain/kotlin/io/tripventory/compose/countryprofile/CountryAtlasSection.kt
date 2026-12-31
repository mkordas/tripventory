package io.tripventory.compose.countryprofile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalUriHandler
import io.tripventory.compose.GoogleTranslateAttributionBadge
import io.tripventory.compose.LocalPlaceQuickActions
import io.tripventory.compose.UiTextSettings
import io.tripventory.shared.resources.GoogleTranslateAttribution
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.countryprofile.CountryProfileDto

private const val VISITED_EVIDENCE = "Recorded in your visited countries catalogue"

internal fun regionSlug(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

/** Atlas records & superlatives section + My story evidence section. */
@Composable
internal fun CountryAtlasSection(
    profile: CountryProfileDto,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val atlas = profile.atlas

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Superlatives (up to 3 computed competition ranks)
        if (atlas.superlatives.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = strings.text(UiTextCountryProfile.ATLAS_SUPERLATIVES),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    atlas.superlatives.forEach { row ->
                        val total = row.worldTotalWithData.toString()
                        val rankText = if ((row.worldReverseRank ?: 999) < (row.worldRank ?: 999)) {
                            strings.text("cp.atlas.rank_smallest", row.worldReverseRank.toString(), total)
                        } else {
                            strings.text("cp.atlas.rank", row.worldRank.toString(), total)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = strings.text("cp.atlas.metric.${row.metricKey}"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = rankText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFDEB878),
                            )
                        }
                    }
                }
            }
        }

        // Core facts table
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                atlas.capital?.let { FactRow(strings.text("cp.atlas.capital"), it) }
                atlas.endonym?.let { FactRow(strings.text("cp.atlas.native_name"), it, nativeMapKey = profile.mapKey) }
                atlas.regionName?.let { FactRow(strings.text("cp.atlas.region"), strings.text("cp.region.${regionSlug(it)}")) }
                atlas.areaTotalKm2?.let { FactRow(strings.text("cp.atlas.area"), "${strings.decimal(it, 0)} km²") }
                profile.population?.let { FactRow(strings.text("cp.atlas.population"), strings.decimal(it.toDouble(), 0)) }
                atlas.highestPointName?.let { FactRow(strings.text("cp.atlas.highest"), "$it (${atlas.highestPointMeters ?: "?"} m)") }
                atlas.meanAltitudeMeters?.let { FactRow(strings.text("cp.atlas.mean_altitude"), "$it m") }
                if (atlas.memorableFact != null) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.06f), modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = atlas.memorableFact!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD6FF),
                    )
                    atlas.memorableFactSource?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (profile.machineTranslated) CountryTranslationBadge()
                }
            }
        }
    }
}

/** Required attribution next to Google-translated public country copy. */
@Composable
internal fun CountryTranslationBadge() {
    val uriHandler = LocalUriHandler.current
    GoogleTranslateAttributionBadge(
        contentDescription = LocalUiStrings.current.text(UiTextSettings.ABOUT_GOOGLE_BADGE_A11Y),
        tag = "cp-google-badge",
        onClick = { runCatching { uriHandler.openUri(GoogleTranslateAttribution.GOOGLE_TRANSLATE_URL) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryStorySection(
    profile: CountryProfileDto,
    modifier: Modifier = Modifier,
    onAddVisit: (() -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val quickActions = LocalPlaceQuickActions.current
    val st = profile.story
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = strings.text(UiTextCountryProfile.STORY_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (!st.visited) {
                Text(
                    text = strings.text(UiTextCountryProfile.STORY_UNVISITED),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onAddVisit != null || quickActions != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        onAddVisit?.let { addVisit ->
                            FilledTonalButton(
                                onClick = addVisit,
                                modifier = Modifier.testTag("cp-story-add-visit"),
                            ) {
                                Text(strings.text(UiTextCountryProfile.VISIT_ADD))
                            }
                        }
                        quickActions?.let { qa ->
                            OutlinedButton(onClick = qa.onAddFlight) {
                                Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT))
                            }
                            OutlinedButton(onClick = qa.onAddTrip) {
                                Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP))
                            }
                        }
                    }
                }
            } else {
                st.lastVisitedOn?.let { FactRow(strings.text("cp.atlas.last_visited"), it, accent = Color(0xFF48B591)) }
                FactRow(strings.text("cp.atlas.mastery"), "${st.masteryEarned} / ${st.masteryTotal}", accent = Color(0xFFDEB878))
                st.evidenceItems.forEach { ev ->
                    // The server's one fixed evidence sentence is UI copy, not data.
                    Text(if (ev == VISITED_EVIDENCE) strings.text("cp.atlas.visited_evidence") else ev, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (profile.tripContext.because != null) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                Text(
                    text = strings.text("cp.atlas.because", profile.tripContext.because.orEmpty()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FactRow(label: String, value: String, accent: Color = Color.Unspecified, nativeMapKey: String? = null) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = if (nativeMapKey != null) countryNativeText(nativeMapKey, value) else AnnotatedString(value),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = if (accent != Color.Unspecified) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}
