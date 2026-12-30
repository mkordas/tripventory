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
import io.tripventory.compose.LocalPlaceQuickActions
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.countryprofile.CountryProfileDto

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
                        val rankText = if ((row.worldReverseRank ?: 999) < (row.worldRank ?: 999)) {
                            "#${row.worldReverseRank} smallest (of ${row.worldTotalWithData})"
                        } else {
                            "#${row.worldRank} (of ${row.worldTotalWithData})"
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = row.metricKey.replace('_', ' '),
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
                atlas.capital?.let { FactRow("Capital", it) }
                atlas.endonym?.let { FactRow(strings.text("cp.atlas.native_name"), it, nativeMapKey = profile.mapKey) }
                atlas.regionName?.let { FactRow("Region", it) }
                atlas.areaTotalKm2?.let { FactRow("Area", "${it.toLong()} km²") }
                profile.population?.let { FactRow("Population", "$it") }
                atlas.highestPointName?.let { FactRow("Highest", "$it (${atlas.highestPointMeters ?: "?"} m)") }
                atlas.meanAltitudeMeters?.let { FactRow("Mean altitude", "$it m") }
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
                }
            }
        }
    }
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
                st.lastVisitedOn?.let { FactRow("Last visited", it, accent = Color(0xFF48B591)) }
                FactRow("Country Mastery", "${st.masteryEarned} / ${st.masteryTotal}", accent = Color(0xFFDEB878))
                st.evidenceItems.forEach { ev ->
                    Text(ev, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (profile.tripContext.because != null) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                Text(
                    text = "Because: ${profile.tripContext.because}",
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
