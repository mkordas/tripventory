package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.parseIsoDate
import io.tripventory.compose.explore.sourceDisplayLabel
import io.tripventory.compose.explore.urlHostLabel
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

internal enum class AirportKnowledgePolarity {
    YES,
    NO,
    WARNING,
    NEUTRAL,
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
    val polarity: AirportKnowledgePolarity = AirportKnowledgePolarity.NEUTRAL,
    val isNumeric: Boolean = false,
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
    val byCode = buildMap<String, AirportFactDto> {
        for (fact in dto.facts) {
            if (fact.code !in this) put(fact.code, fact)
        }
    }
    return AirportKnowledgeGroupKey.entries.mapNotNull { groupKey ->
        val specs = AIRPORT_KNOWLEDGE_SPECS.filter { it.group == groupKey }
        val renderedDtos = mutableListOf<AirportFactDto>()
        val facts = specs.mapNotNull { spec ->
            val fact = byCode[spec.code] ?: return@mapNotNull null
            if (fact.stale) return@mapNotNull null
            val formatted = formatFactValue(spec.kind, fact.value, fact.localizedText, strings) ?: return@mapNotNull null
            renderedDtos += fact
            val polarity = when {
                spec.kind != AirportKnowledgeValueKind.YES_NO -> AirportKnowledgePolarity.NEUTRAL
                fact.value?.trim() == "YES" && spec.code == "TRANSIT_VISA_REQUIRED" -> AirportKnowledgePolarity.WARNING
                fact.value?.trim() == "YES" -> AirportKnowledgePolarity.YES
                fact.value?.trim() == "NO" -> AirportKnowledgePolarity.NO
                else -> AirportKnowledgePolarity.NEUTRAL
            }
            AirportKnowledgeFactModel(
                code = spec.code,
                label = strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_FACT_PREFIX + spec.code.lowercase()),
                valueText = formatted,
                isMultiline = spec.kind == AirportKnowledgeValueKind.TEXT,
                polarity = polarity,
                isNumeric = spec.kind == AirportKnowledgeValueKind.MINUTES || spec.kind == AirportKnowledgeValueKind.LOUNGES,
            )
        }
        if (facts.isEmpty()) return@mapNotNull null
        val oldestVerified = renderedDtos.mapNotNull { parseIsoDate(it.verifiedOn) }.minOrNull()
        val checkedLabel = oldestVerified?.let {
            strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_CHECKED, strings.monthName(it.monthNumber), it.year)
        }
        val sourceUrls = renderedDtos.flatMap { it.sourceUrls }
            .map { it.trim() }
            .filter(::isSafeKnowledgeSourceUrl)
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

private fun isSafeKnowledgeSourceUrl(url: String): Boolean {
    if (url.any { it.isWhitespace() }) return false
    val lower = url.lowercase()
    if (!lower.startsWith("https://")) return false
    val host = urlHostLabel(url)
    return host.isNotBlank() && host != url && !host.contains('@')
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
        AirportKnowledgeValueKind.LOUNGES -> trimmed.toIntOrNull()?.takeIf { it >= 0 }?.let { count ->
            val key = when {
                count == 1 -> UiTextAviation.AIRPORT_KNOWLEDGE_UNIT_LOUNGES_ONE
                count % 10 in 2..4 && count % 100 !in 12..14 -> UiTextAviation.AIRPORT_KNOWLEDGE_UNIT_LOUNGES_FEW
                else -> UiTextAviation.AIRPORT_KNOWLEDGE_UNIT_LOUNGES_MANY
            }
            strings.text(key, count)
        }
        AirportKnowledgeValueKind.TEXT -> localizedText?.trim()?.takeIf { it.isNotEmpty() && it != trimmed }
    }
}

internal fun airportKnowledgeSourceLabels(urls: List<String>): List<Pair<String, String>> {
    val hosts = urls.map(::urlHostLabel)
    val hostCounts = hosts.groupingBy { it }.eachCount()
    return urls.mapIndexed { index, url ->
        val host = hosts[index]
        val label = if ((hostCounts[host] ?: 0) > 1) sourceDisplayLabel(url) else host
        url to label
    }
}

private fun groupIcon(group: AirportKnowledgeGroupKey): ImageVector = when (group) {
    AirportKnowledgeGroupKey.TRANSIT -> StatIcons.Repeat
    AirportKnowledgeGroupKey.REST -> StatIcons.DarkMode
    AirportKnowledgeGroupKey.LOUNGES -> StatIcons.Weekend
    AirportKnowledgeGroupKey.GETTING_THERE -> StatIcons.Train
    AirportKnowledgeGroupKey.HIGHLIGHTS -> StatIcons.EmojiEvents
    AirportKnowledgeGroupKey.PRACTICAL -> StatIcons.CheckCircle
}

@Composable
internal fun AirportPassportKnowledge(
    groups: List<AirportKnowledgeGroupModel>,
    onOpenUrl: (String) -> Unit,
    resetKey: Any? = null,
) {
    if (groups.isEmpty()) return

    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val accent = MaterialTheme.colorScheme.primary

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
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("airport-knowledge-group-${group.group.key}"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                groupIcon(group.group),
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                                tint = accent,
                            )
                        }
                        Text(
                            group.heading,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(start = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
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
                                BoxWithConstraints(Modifier.fillMaxWidth().then(tag)) {
                                    val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                                    if (effectiveWidth >= 260f) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                fact.label,
                                                modifier = Modifier.weight(1f).padding(end = 12.dp),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            AirportKnowledgeValueBadge(fact)
                                        }
                                    } else {
                                        Column(
                                            Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                fact.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            AirportKnowledgeValueBadge(fact)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (group.checkedLabel != null || group.sourceUrls.isNotEmpty()) {
                        var showSources by remember(group.group.key, resetKey) { mutableStateOf(false) }
                        val sourceItems = remember(group.sourceUrls) { airportKnowledgeSourceLabels(group.sourceUrls) }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AirportDisclosure(
                                label = strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_SOURCES),
                                tag = "airport-knowledge-sources-toggle-${group.group.key}",
                                open = showSources,
                                icon = StatIcons.Info,
                                onChange = { showSources = it },
                                textStyle = MaterialTheme.typography.labelMedium,
                                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                                chevronTint = MaterialTheme.colorScheme.onSurfaceVariant,
                                iconSize = 15.dp,
                                chevronSize = 18.dp,
                                horizontalPadding = 8.dp,
                                verticalPadding = 0.dp,
                                minHeight = 48.dp,
                                shape = RoundedCornerShape(8.dp),
                            )
                            if (showSources) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 8.dp, end = 8.dp, top = 2.dp)
                                        .testTag("airport-knowledge-sources-${group.group.key}"),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    group.checkedLabel?.let { checked ->
                                        Text(
                                            checked,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    sourceItems.forEach { (url, label) ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable(role = Role.Button) {
                                                    focus.clearFocus(force = true)
                                                    onOpenUrl(url)
                                                }
                                                .heightIn(min = 48.dp)
                                                .padding(vertical = 4.dp)
                                                .semantics(mergeDescendants = true) {
                                                    contentDescription = "$label, $url"
                                                },
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                label,
                                                modifier = Modifier.weight(1f, fill = false),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Icon(
                                                StatIcons.OpenInNew,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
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
}

@Composable
private fun AirportKnowledgeValueBadge(fact: AirportKnowledgeFactModel) {
    val success = TripventorySemanticColors.success
    val warning = TripventorySemanticColors.warning
    when (fact.polarity) {
        AirportKnowledgePolarity.YES -> {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(success.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    StatIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = success,
                )
                Text(
                    fact.valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = success,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        AirportKnowledgePolarity.WARNING -> {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(warning.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    StatIcons.Info,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = warning,
                )
                Text(
                    fact.valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = warning,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        AirportKnowledgePolarity.NO -> {
            Text(
                fact.valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
            )
        }
        AirportKnowledgePolarity.NEUTRAL -> {
            Text(
                fact.valueText,
                style = if (fact.isNumeric) {
                    MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * Optional detailed Airport Briefing block for Airport Passport slot 5 (TV-1198).
 * Groups structured records into Before flight, At the airport, Rest & lounges, and Transit & connections.
 */
@Composable
internal fun AirportBriefingDetailsBlock(
    briefing: io.tripventory.shared.api.AirportBriefingDto?,
    modifier: Modifier = Modifier,
) {
    if (briefing == null) return
    val hasDetails = briefing.securityRules.isNotEmpty() ||
        briefing.loungeProfiles.isNotEmpty() ||
        briefing.wifiNetworks.isNotEmpty() ||
        briefing.terminalTransfers.isNotEmpty() ||
        briefing.baggageForumSignals.isNotEmpty()
    if (!hasDetails) return

    var selectedTerminal by remember(briefing.iata) { mutableStateOf("all") }
    val terminals = briefing.terminals.filter { it.active && it.id != "unspecified" }.map { it.id }

    fun matches(t: String?): Boolean =
        selectedTerminal == "all" || t.isNullOrBlank() || t.equals(selectedTerminal, ignoreCase = true) || t.equals("all", ignoreCase = true)

    Surface(
        modifier = modifier.fillMaxWidth().testTag("airport-briefing-details"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Airport Briefing · ${briefing.iata}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (terminals.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("all") + terminals).forEach { term ->
                        val active = term.equals(selectedTerminal, ignoreCase = true)
                        Text(
                            text = if (term == "all") "All" else term.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics { this.selected = active }
                                .clickable(role = Role.Button) { selectedTerminal = term }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                }
            }
            val sec = briefing.securityRules.filter { matches(it.terminal) }
            if (sec.isNotEmpty()) {
                Text("Before flight · Security", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                sec.forEach { r ->
                    val lim = r.containerLimitMl?.let { if (it >= 1000 && it % 1000 == 0) "${it / 1000} L" else "$it ml" } ?: "Unknown"
                    Text("${r.terminal.uppercase()} · ${r.queue}: $lim", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            val wifi = briefing.wifiNetworks.filter { matches(it.terminal) }
            if (wifi.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Text("At the airport · Wi-Fi", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                wifi.forEach { w ->
                    Text(w.ssid ?: (w.networkLabel ?: w.networkId), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            val lounges = briefing.loungeProfiles.filter { matches(it.terminal) }
            if (lounges.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Text("Rest & lounges", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                lounges.forEach { l ->
                    Text("${l.name} (${l.terminal.uppercase()} · ${l.borderZone})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            val trs = briefing.terminalTransfers.filter { selectedTerminal == "all" || it.fromTerminal.equals(selectedTerminal, true) || it.toTerminal.equals(selectedTerminal, true) }
            if (trs.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Text("Transit & connections", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                trs.forEach { tr ->
                    val freq = tr.frequencyDayMin?.let { "every $it min" } ?: tr.status
                    Text("${tr.fromTerminal.uppercase()} → ${tr.toTerminal.uppercase()} · ${tr.mode} ($freq)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
