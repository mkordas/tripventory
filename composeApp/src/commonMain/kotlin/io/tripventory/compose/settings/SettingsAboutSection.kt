package io.tripventory.compose.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextSettings
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val APP_VERSION = "0.10.2"
private const val ATTRIBUTIONS_RESOURCE_PATH = "files/legal/attributions.json"
private val attributionsJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class LegalAttributionSource(
    val id: String,
    val name: String,
    val license: String,
    val attribution: String = "",
    val licenseUrl: String? = null,
    val sourceUrl: String? = null
)

@Serializable
private data class LegalAttributionRegister(
    val sources: List<LegalAttributionSource> = emptyList()
)

internal fun parseAttributionsJson(raw: String): List<LegalAttributionSource> =
    runCatching { attributionsJson.decodeFromString(LegalAttributionRegister.serializer(), raw).sources }
        .getOrDefault(emptyList())

/**
 * Settings -> About (TV-1021): app version plus bundled open-source and data licences from TV-1008 when present.
 */
@Composable
internal fun SettingsAboutSection(
    appVersion: String = APP_VERSION,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    var sources by remember { mutableStateOf<List<LegalAttributionSource>?>(null) }

    LaunchedEffect(Unit) {
        sources = runCatching {
            parseAttributionsJson(readBundledResourceBytes(ATTRIBUTIONS_RESOURCE_PATH).decodeToString())
        }.getOrDefault(emptyList())
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("settings-about-section"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.text(UiTextSettings.ABOUT_VERSION_LABEL),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = appVersion,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("settings-about-version")
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = strings.text(UiTextSettings.ABOUT_LICENCES_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = strings.text(UiTextSettings.ABOUT_LICENCES_INTRO),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        val loaded = sources
        if (loaded != null && loaded.isEmpty()) {
            Text(
                text = strings.text(UiTextSettings.ABOUT_LICENCES_EMPTY),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("settings-about-licences-empty")
            )
        } else if (!loaded.isNullOrEmpty()) {
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth().testTag("settings-about-licences")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    loaded.forEachIndexed { index, source ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("settings-licence-${source.id}"),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = source.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = source.license,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (source.attribution.isNotBlank()) {
                                Text(
                                    text = source.attribution,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (index < loaded.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}
