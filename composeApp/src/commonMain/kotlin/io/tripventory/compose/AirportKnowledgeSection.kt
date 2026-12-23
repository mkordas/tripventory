package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto

internal enum class AirportKnowledgeGroupKey(val key: String) {
    TRANSIT("transit"),
    REST("rest"),
    LOUNGES("lounges"),
    GETTING_THERE("getting_there"),
    HIGHLIGHTS("highlights"),
    PRACTICAL("practical"),
}

private enum class AirportKnowledgeValueKind {
    YES_NO,
    MINUTES,
    LOUNGES,
    TEXT,
}

private data class AirportKnowledgeSpec(
    val code: String,
    val group: AirportKnowledgeGroupKey,
    val kind: AirportKnowledgeValueKind,
)

private val AIRPORT_KNOWLEDGE_SPECS = listOf(
    AirportKnowledgeSpec("AIRSIDE_TRANSFER", AirportKnowledgeGroupKey.TRANSIT, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("TRANSIT_VISA_REQUIRED", AirportKnowledgeGroupKey.TRANSIT, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("MIN_CONNECTION_MIN", AirportKnowledgeGroupKey.TRANSIT, AirportKnowledgeValueKind.MINUTES),
    AirportKnowledgeSpec("AIRSIDE_SLEEP_AREA", AirportKnowledgeGroupKey.REST, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("AIRSIDE_TRANSIT_HOTEL", AirportKnowledgeGroupKey.REST, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("AIRSIDE_SHOWERS", AirportKnowledgeGroupKey.REST, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("OPEN_24H", AirportKnowledgeGroupKey.REST, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("AIRSIDE_LOUNGES", AirportKnowledgeGroupKey.LOUNGES, AirportKnowledgeValueKind.LOUNGES),
    AirportKnowledgeSpec("PAY_PER_USE_LOUNGE", AirportKnowledgeGroupKey.LOUNGES, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("CITY_RAIL_LINK", AirportKnowledgeGroupKey.GETTING_THERE, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("CITY_RAIL_MIN", AirportKnowledgeGroupKey.GETTING_THERE, AirportKnowledgeValueKind.MINUTES),
    AirportKnowledgeSpec("OBSERVATION_DECK", AirportKnowledgeGroupKey.HIGHLIGHTS, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("ARCHITECTURE", AirportKnowledgeGroupKey.HIGHLIGHTS, AirportKnowledgeValueKind.TEXT),
    AirportKnowledgeSpec("SIGNATURE_AMENITY", AirportKnowledgeGroupKey.HIGHLIGHTS, AirportKnowledgeValueKind.TEXT),
    AirportKnowledgeSpec("FREE_WIFI", AirportKnowledgeGroupKey.PRACTICAL, AirportKnowledgeValueKind.YES_NO),
    AirportKnowledgeSpec("WATER_REFILL", AirportKnowledgeGroupKey.PRACTICAL, AirportKnowledgeValueKind.YES_NO),
)

internal data class AirportKnowledgeFactModel(
    val code: String,
    val label: String,
    val valueText: String,
    val isMultiline: Boolean,
)

internal data class AirportKnowledgeGroupModel(
    val group: AirportKnowledgeGroupKey,
    val heading: String,
    val facts: List<AirportKnowledgeFactModel>,
    val checkedLabel: String?,
    val sourceUrls: List<String>,
)

internal fun buildAirportKnowledgeGroups(
    dto: AirportKnowledgeDto?,
    strings: UiStrings,
): List<AirportKnowledgeGroupModel> {
    if (dto == null || dto.facts.isEmpty()) return emptyList()
    val byCode = dto.facts.associateBy { it.code }
    return AirportKnowledgeGroupKey.entries.mapNotNull { groupKey ->
        val specs = AIRPORT_KNOWLEDGE_SPECS.filter { it.group == groupKey }
        val renderedDtos = mutableListOf<AirportFactDto>()
        val facts = specs.mapNotNull { spec ->
            val fact = byCode[spec.code] ?: return@mapNotNull null
            if (fact.stale) return@mapNotNull null
            val formatted = formatFactValue(spec.kind, fact.value, fact.localizedText, strings) ?: return@mapNotNull null
            renderedDtos += fact
            AirportKnowledgeFactModel(
                code = spec.code,
                label = strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_FACT_PREFIX + spec.code.lowercase()),
                valueText = formatted,
                isMultiline = spec.kind == AirportKnowledgeValueKind.TEXT,
            )
        }
        if (facts.isEmpty()) return@mapNotNull null
        val oldestVerified = renderedDtos.mapNotNull { parseIsoDateParts(it.verifiedOn) }.minByOrNull { it.sortKey }
        val checkedLabel = oldestVerified?.let {
            strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_CHECKED, strings.monthName(it.month), it.year)
        }
        val sourceUrls = renderedDtos.flatMap { it.sourceUrls }
            .map { it.trim() }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
            .distinct()
        AirportKnowledgeGroupModel(
            group = groupKey,
            heading = strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_GROUP_PREFIX + groupKey.key),
            facts = facts,
            checkedLabel = checkedLabel,
            sourceUrls = sourceUrls,
        )
    }
}

private fun formatFactValue(
    kind: AirportKnowledgeValueKind,
    raw: String?,
    localizedText: String?,
    strings: UiStrings,
): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when (kind) {
        AirportKnowledgeValueKind.YES_NO -> when (trimmed) {
            "YES" -> strings.text(UiTextExperience.FACT_YES)
            "NO" -> strings.text(UiTextExperience.FACT_NO)
            else -> null
        }
        AirportKnowledgeValueKind.MINUTES -> trimmed.toIntOrNull()?.takeIf { it >= 0 }?.let {
            strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_UNIT_MINUTES, it)
        }
        AirportKnowledgeValueKind.LOUNGES -> trimmed.toIntOrNull()?.takeIf { it >= 0 }?.let {
            strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_UNIT_LOUNGES, it)
        }
        AirportKnowledgeValueKind.TEXT -> localizedText?.trim()?.takeIf { it.isNotEmpty() && it != trimmed }
    }
}

private data class IsoDateParts(val year: Int, val month: Int, val day: Int) {
    val sortKey: Int get() = year * 10_000 + month * 100 + day
}

private fun parseIsoDateParts(value: String): IsoDateParts? {
    val parts = value.trim().take(10).split('-').mapNotNull { it.toIntOrNull() }
    if (parts.size != 3) return null
    val (year, month, day) = parts
    if (year !in 1..9999 || month !in 1..12 || day !in 1..31) return null
    return IsoDateParts(year, month, day)
}

internal fun airportKnowledgeSourceLabel(url: String): String =
    url.removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .substringBefore('/')
        .ifBlank { url }

private fun groupIcon(group: AirportKnowledgeGroupKey): ImageVector = when (group) {
    AirportKnowledgeGroupKey.TRANSIT -> StatIcons.Repeat
    AirportKnowledgeGroupKey.REST -> StatIcons.DarkMode
    AirportKnowledgeGroupKey.LOUNGES -> StatIcons.Luggage
    AirportKnowledgeGroupKey.GETTING_THERE -> StatIcons.Train
    AirportKnowledgeGroupKey.HIGHLIGHTS -> StatIcons.EmojiEvents
    AirportKnowledgeGroupKey.PRACTICAL -> StatIcons.CheckCircle
}

@Composable
internal fun AirportPassportKnowledge(
    knowledge: AirportKnowledgeDto?,
    onOpenUrl: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val groups = remember(knowledge, strings.language.code) { buildAirportKnowledgeGroups(knowledge, strings) }
    if (groups.isEmpty()) return

    val focus = LocalFocusManager.current
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("airport-passport-knowledge"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            groups.forEachIndexed { index, group ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("airport-knowledge-group-${group.group.key}"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            groupIcon(group.group),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            group.heading,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        group.facts.forEach { fact ->
                            val tag = Modifier.testTag("airport-knowledge-fact-${fact.code.lowercase()}")
                            if (fact.isMultiline) {
                                Column(Modifier.fillMaxWidth().then(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        fact.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        fact.valueText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            } else {
                                Row(
                                    Modifier.fillMaxWidth().then(tag),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        fact.label,
                                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        fact.valueText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                    if (group.checkedLabel != null || group.sourceUrls.isNotEmpty()) {
                        var showSources by remember(group.group.key, knowledge) { mutableStateOf(false) }
                        fun toggleSources() {
                            focus.clearFocus(force = true)
                            showSources = !showSources
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("airport-knowledge-sources-toggle-${group.group.key}")
                                .clickable(role = Role.Button, onClick = ::toggleSources)
                                .semantics {
                                    if (showSources) collapse { toggleSources(); true } else expand { toggleSources(); true }
                                }
                                .heightIn(min = 48.dp)
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                StatIcons.Info,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_SOURCES),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp).rotate(if (showSources) 180f else 0f),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (showSources) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("airport-knowledge-sources-${group.group.key}"),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                group.checkedLabel?.let { checked ->
                                    Text(
                                        checked,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                group.sourceUrls.forEach { url ->
                                    TextButton(
                                        onClick = {
                                            focus.clearFocus(force = true)
                                            onOpenUrl(url)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(
                                            airportKnowledgeSourceLabel(url),
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.semantics { contentDescription = url },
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
}
