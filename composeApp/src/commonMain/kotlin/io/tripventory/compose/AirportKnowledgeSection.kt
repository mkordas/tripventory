package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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

/** Match both response identities to the selected physical airport; an IATA code can be reassigned. */
internal fun airportBriefingForIdentity(knowledge: AirportKnowledgeDto?, expectedId: String, iata: String?): io.tripventory.shared.api.AirportBriefingDto? =
    knowledge?.briefing?.takeIf { iata != null && knowledge?.airportId == expectedId && it.airportId == expectedId && it.iata == iata }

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
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportBriefingDetailsBlock(
    briefing: io.tripventory.shared.api.AirportBriefingDto?,
    modifier: Modifier = Modifier,
    onOpenUrl: (String) -> Unit = {},
    loungeAction: (@Composable (io.tripventory.shared.api.LoungeProfileDto) -> Unit)? = null,
    wifiAction: (@Composable (io.tripventory.shared.api.WifiNetworkDto) -> Unit)? = null,
    section:io.tripventory.compose.briefing.BriefingGuideSection=io.tripventory.compose.briefing.BriefingGuideSection.ALL,
    flightGuide:Boolean=false,
) {
    if (briefing == null) return
    if (!briefingHasPracticalDetails(briefing)) return

    val strings = LocalUiStrings.current
    fun includes(value:io.tripventory.compose.briefing.BriefingGuideSection)=section==io.tripventory.compose.briefing.BriefingGuideSection.ALL||section==value
    val activeTerminals = briefing.terminals.filter { it.active && it.id != "unspecified" }
    val terminals = activeTerminals.map { it.id }
    var selectedTerminal by remember(briefing.airportId, terminals) { mutableStateOf("all") }
    var selectedBorderZone by remember(briefing.airportId) { mutableStateOf("unknown") }

    fun matches(t: String?): Boolean =
        selectedTerminal == "all" || t.equals(selectedTerminal, ignoreCase = true) || t.equals("all", ignoreCase = true)

    fun terminalLabel(id: String): String = when {
        id.equals("all", true) -> strings.text("briefing.all_terminals")
        else -> activeTerminals.firstOrNull { it.id.equals(id, true) }?.name ?: strings.text("airport.unknown")
    }
    fun enumLabel(category: String, key: String, supported: Set<String>): String =
        key.lowercase().takeIf { it in supported }?.let { strings.text("briefing.$category.$it") } ?: strings.text("airport.unknown")
    fun volume(ml: Int): String = if (ml >= 1000 && ml % 1000 == 0) "${ml / 1000} L" else "$ml ml"
    fun yesNo(value: Boolean): String = strings.text(if (value) UiTextExperience.FACT_YES else UiTextExperience.FACT_NO)

    Surface(
        modifier = modifier.fillMaxWidth().testTag("airport-briefing-details"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = strings.text("briefing.airport_title", briefing.iata),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (terminals.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("all") + terminals).forEach { term ->
                        val active = term.equals(selectedTerminal, ignoreCase = true)
                        Text(
                            text = if (term == "all") strings.text("briefing.all_terminals") else activeTerminals.firstOrNull { it.id == term }?.name ?: term.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("briefing-terminal-$term")
                                .semantics { this.selected = active }
                                .clickable(role = Role.Button) { selectedTerminal = term }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                }
            }
            if(flightGuide && includes(io.tripventory.compose.briefing.BriefingGuideSection.LOUNGE) && briefing.loungeProfiles.isNotEmpty()) {
                Text(strings.text("briefing.quick.confirm_zone"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    listOf("unknown","schengen","non_schengen").forEach { zone ->
                        Text(strings.text(if(zone=="unknown") "airport.unknown" else "briefing.zone.$zone"),style=MaterialTheme.typography.labelMedium,
                            color=if(selectedBorderZone==zone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight=if(selectedBorderZone==zone)FontWeight.Bold else FontWeight.Normal,
                            modifier=Modifier.heightIn(min=48.dp).testTag("briefing-border-$zone").semantics{selected=selectedBorderZone==zone}
                                .clickable(role=Role.Button){selectedBorderZone=zone}.padding(horizontal=8.dp,vertical=12.dp))
                    }
                }
            }
            val water = if(includes(io.tripventory.compose.briefing.BriefingGuideSection.WATER))
                io.tripventory.compose.briefing.waterRefillDetails(briefing, departureOnly = flightGuide, selectedTerminal = selectedTerminal) else emptyList()
            if(water.isNotEmpty()) {
                Text(strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_FACT_PREFIX+"water_refill"),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                water.forEach { detail ->
                    val place = detail.place
                    val placeFields = detail.placeFields
                    val exact = place?.takeIf { "terminal" in placeFields && it.terminal != "unspecified" }
                    val details = listOfNotNull(exact?.let{terminalLabel(it.terminal)},place?.gateOrLandmark?.takeIf{"gateOrLandmark" in placeFields},
                        place?.securitySide?.takeIf{"securitySide" in placeFields}?.let{enumLabel("quick.side",it,setOf("airside","landside"))})
                    Text(if(details.isNotEmpty())details.joinToString(" · ") else strings.text("briefing.quick.water_location_unknown"),style=MaterialTheme.typography.bodySmall)
                    BriefingSourceLinks(briefing,detail.evidenceIds,strings,onOpenUrl)
                }
            } else if (flightGuide && section == io.tripventory.compose.briefing.BriefingGuideSection.WATER) {
                Text(strings.text("briefing.quick.no_confirmed_water"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val sec = briefing.securityRules.filter { includes(io.tripventory.compose.briefing.BriefingGuideSection.SECURITY)&&matches(it.terminal)&&
                (!flightGuide||it.direction in setOf("DEPARTURES","ALL")) }
            if (sec.isNotEmpty()) {
                Text(strings.text("briefing.group.before_flight") + " · " + strings.text("briefing.security.title"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                sec.forEach { r ->
                    val queue = enumLabel("queue", r.queue, setOf("standard", "ct_lanes", "ber_runway"))
                    val direction=enumLabel("quick.direction",r.direction,setOf("departures","arrivals","transit","all"))
                    Text(listOfNotNull(terminalLabel(r.terminal), queue.takeUnless { r.queue.equals("ALL", true) }, direction).joinToString(" · "), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    val limit = r.containerLimitMl?.let(::volume) ?: strings.text("airport.unknown")
                    val conditionalBase = !r.queue.equals("ALL", true) && !r.notesEn.isNullOrBlank() && r.additionalContainerLimitMl == null
                    Text("${strings.text(if (conditionalBase) "briefing.security.conditional_limit" else "briefing.security.per_container")}: $limit", style = MaterialTheme.typography.bodySmall)
                    r.additionalContainerLimitMl?.let { extra ->
                        val count = r.additionalContainerCount
                        if (count != null) Text("${strings.text("briefing.security.conditional_limit")}: $count × ${volume(extra)}", style = MaterialTheme.typography.bodySmall)
                    }
                    r.notesEn?.takeIf { it.isNotBlank() }?.let { Text("${strings.text("briefing.source_note_en")}: $it", style = MaterialTheme.typography.bodySmall) }
                    r.totalLimitMl?.let { Text("${strings.text("briefing.security.total_limit")}: ${volume(it)}", style = MaterialTheme.typography.bodySmall) }
                    r.bagCapacityMl?.let { Text("${strings.text("briefing.security.bag_capacity")}: ${volume(it)}", style = MaterialTheme.typography.bodySmall) }
                    listOf("transparent_bag" to r.requiresTransparentBag, "remove_liquids" to r.removeLiquids, "remove_electronics" to r.removeElectronics).forEach { (key, value) ->
                        value?.let { Text("${strings.text("briefing.security.$key")}: ${yesNo(it)}", style = MaterialTheme.typography.bodySmall) }
                    }
                    BriefingSourceLinks(briefing, r.evidenceIds, strings, onOpenUrl)
                }
            }
            val wifi = briefing.wifiNetworks.filter { includes(io.tripventory.compose.briefing.BriefingGuideSection.WIFI)&&matches(it.terminal) }
            if (wifi.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Text(strings.text("briefing.group.at_airport") + " · " + strings.text("briefing.wifi.title"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                wifi.forEach { w ->
                    Text(w.ssid ?: w.networkLabel ?: strings.text("airport.unknown"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    w.isFree?.let { Text(strings.text(if (it) "briefing.free" else "briefing.paid"), style = MaterialTheme.typography.bodySmall) }
                    val login = enumLabel("wifi.policy", w.passwordPolicy, setOf("none", "public_shared", "personal_code", "sms_otp", "email_required"))
                    Text("${strings.text("briefing.wifi.login")}: $login", style = MaterialTheme.typography.bodySmall)
                    if (w.passwordPolicy == "PUBLIC_SHARED") {
                        w.publicPassword?.takeIf { it.isNotBlank() }?.let { Text("${strings.text("briefing.wifi.password")}: $it", style = MaterialTheme.typography.bodySmall) }
                    }
                    val ads = enumLabel("wifi.ads", w.adsType, setOf("none", "banner", "mandatory_video", "recurring"))
                    Text("${strings.text("briefing.wifi.ads")}: $ads", style = MaterialTheme.typography.bodySmall)
                    w.loginStepsEn?.takeIf { it.isNotBlank() }?.let { Text("${strings.text("briefing.source_note_en")}: $it", style = MaterialTheme.typography.bodySmall) }
                    w.ssidNoteEn?.takeIf { it.isNotBlank() }?.let { Text("${strings.text("briefing.source_note_en")}: $it", style = MaterialTheme.typography.bodySmall) }
                    BriefingSourceLinks(briefing, w.evidenceIds, strings, onOpenUrl)
                    androidx.compose.runtime.key(w.networkId) { wifiAction?.invoke(w) }
                }
            }
            val lounges = briefing.loungeProfiles.filter { includes(io.tripventory.compose.briefing.BriefingGuideSection.LOUNGE)&&matches(it.terminal)&&
                (!flightGuide||selectedBorderZone=="unknown"||it.borderZone.equals(selectedBorderZone,true)||it.borderZone=="MIXED") }
            if (lounges.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Text(strings.text("briefing.group.rest"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                lounges.forEach { l ->
                    val border = enumLabel("zone", l.borderZone, setOf("schengen", "non_schengen", "mixed"))
                    Text(l.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text("${terminalLabel(l.terminal)} · $border", style = MaterialTheme.typography.bodySmall)
                    Text("${strings.text("briefing.lounge.hours")}: ${l.hoursLocal ?: strings.text("airport.unknown")}", style = MaterialTheme.typography.bodySmall)
                    BriefingSourceLinks(briefing, l.evidenceIds, strings, onOpenUrl)
                    androidx.compose.runtime.key(l.branchId) { loungeAction?.invoke(l) }
                }
            }
            if(flightGuide && section==io.tripventory.compose.briefing.BriefingGuideSection.LOUNGE && lounges.isEmpty())
                Text(strings.text("briefing.quick.no_confirmed_lounge"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(flightGuide && section==io.tripventory.compose.briefing.BriefingGuideSection.SECURITY && sec.isEmpty())
                Text(strings.text("briefing.quick.no_confirmed_rule"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(flightGuide && section==io.tripventory.compose.briefing.BriefingGuideSection.WIFI && wifi.isEmpty())
                Text(strings.text("briefing.quick.no_confirmed_wifi"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val trs = briefing.terminalTransfers.filter { section==io.tripventory.compose.briefing.BriefingGuideSection.ALL&&(selectedTerminal == "all" || it.fromTerminal.equals(selectedTerminal, true) || it.toTerminal.equals(selectedTerminal, true)) }
            if (trs.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Text(strings.text("briefing.group.transit"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                trs.forEach { tr ->
                    val freq = if (tr.status == "ACTIVE") tr.frequencyDayMin?.let { strings.text("briefing.transfer.day_minutes", it) } else null
                    val status = enumLabel("transfer.status", tr.status, setOf("active", "suspended"))
                    val mode = enumLabel("mode", tr.mode, setOf("shuttle_bus", "people_mover"))
                    Text("${terminalLabel(tr.fromTerminal)} → ${terminalLabel(tr.toTerminal)} · $mode", style = MaterialTheme.typography.titleSmall)
                    Text(freq ?: status, style = MaterialTheme.typography.bodySmall)
                    if (tr.status == "ACTIVE") {
                        tr.frequencyNightMin?.let { minutes ->
                            val night = strings.text("briefing.transfer.night_minutes", minutes)
                            Text(listOfNotNull(night, tr.nightWindowLocal).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        tr.boardingPoint?.takeIf { it.isNotBlank() }?.let { Text("${strings.text("briefing.transfer.boarding")}: $it", style = MaterialTheme.typography.bodySmall) }
                        tr.freeOfCharge?.let { Text(strings.text(if (it) "briefing.free" else "briefing.paid"), style = MaterialTheme.typography.bodySmall) }
                        tr.requiresRecheckSecurity?.let { Text("${strings.text("briefing.transfer.recheck")}: ${yesNo(it)}", style = MaterialTheme.typography.bodySmall) }
                    }
                    tr.notesEn?.takeIf { it.isNotBlank() }?.let { Text("${strings.text("briefing.source_note_en")}: $it", style = MaterialTheme.typography.bodySmall) }
                    tr.typicalMinutes?.takeIf { tr.status == "ACTIVE" }?.let { Text(strings.text("briefing.transfer.typical", it), style = MaterialTheme.typography.bodySmall) }
                    tr.maxWaitMinutes?.takeIf { tr.status == "ACTIVE" }?.let { Text(strings.text("briefing.transfer.max_wait", it), style = MaterialTheme.typography.bodySmall) }
                    BriefingSourceLinks(briefing, tr.evidenceIds, strings, onOpenUrl)
                }
            }
            if (sec.isEmpty() && wifi.isEmpty() && lounges.isEmpty() && trs.isEmpty() && water.isEmpty() && section==io.tripventory.compose.briefing.BriefingGuideSection.ALL) {
                Text(strings.text("briefing.terminal_empty"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun briefingHasPracticalDetails(briefing: io.tripventory.shared.api.AirportBriefingDto): Boolean =
    briefing.securityRules.isNotEmpty() || briefing.loungeProfiles.isNotEmpty() ||
        briefing.wifiNetworks.isNotEmpty() || briefing.terminalTransfers.isNotEmpty() || io.tripventory.compose.briefing.verifiedWaterServices(briefing).isNotEmpty()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BriefingSourceLinks(briefing: io.tripventory.shared.api.AirportBriefingDto, ids: List<String>, strings: UiStrings, onOpenUrl: (String) -> Unit) {
    val sources = briefing.evidence.filter { it.id in ids && isSafeKnowledgeSourceUrl(it.url) }.distinctBy { it.url }
    val verified = sources.mapNotNull { parseIsoDate(it.verifiedOn) }.minOrNull()
    verified?.let { Text(strings.text(UiTextAviation.AIRPORT_KNOWLEDGE_CHECKED, strings.monthName(it.monthNumber), it.year), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sources.forEach { source ->
            Text(sourceDisplayLabel(source.url), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onOpenUrl(source.url) }.padding(vertical = 12.dp))
        }
    }
}
