package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.PlaceActionTarget
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.UnescoProgressCache
import io.tripventory.compose.explore.rememberUnescoReader
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementMemberDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer

/** Outcome of tapping a checklist chip inside an achievement detail dialog. */
internal sealed interface ResolvedChecklistAction {
    data class OpenCountry(val mapKey: String) : ResolvedChecklistAction
    data class OpenEntity(val entityId: String) : ResolvedChecklistAction
    data class ShowPopup(val target: PlaceActionTarget) : ResolvedChecklistAction
}

internal fun isCountryChecklistSet(setId: String): Boolean =
    setId.startsWith("UN_CONTINENT_") || setId in setOf("UN_193_COUNTRIES", "ISO_249_TERRITORIES")

internal fun isAirportChecklistSet(setId: String): Boolean =
    setId.startsWith("AIRPORT_COMPLETION_")

internal fun looksLikeUuid(value: String): Boolean =
    value.length == 36 && value.withIndex().all { (i, c) ->
        if (i in intArrayOf(8, 13, 18, 23)) c == '-' else c.isDigit() || c.lowercaseChar() in 'a'..'f'
    }

/** Pure resolver mapping an achievement checklist member tap to its destination or action popup. */
internal fun resolveAchievementMemberAction(
    setId: String,
    member: AchievementMemberDto,
    countriesByKey: Map<String, CountryItemDto>,
    airportsByIataOrKey: Map<String, AirportSnapshotEntryDto>,
    displayLabel: String,
): ResolvedChecklistAction? = when {
    isCountryChecklistSet(setId) -> {
        if (member.collected) ResolvedChecklistAction.OpenCountry(member.code)
        else ResolvedChecklistAction.ShowPopup(
            PlaceActionTarget.Country(
                mapKey = member.code,
                name = displayLabel,
                countryItem = countriesByKey[member.code.uppercase()],
            )
        )
    }
    isAirportChecklistSet(setId) -> {
        val iata = member.code.substringAfter(':').uppercase()
        val airport = airportsByIataOrKey[member.code.uppercase()] ?: airportsByIataOrKey[iata]
        if (member.collected) {
            if (airport != null) ResolvedChecklistAction.OpenEntity(airport.geoEntityId)
            else ResolvedChecklistAction.ShowPopup(PlaceActionTarget.Airport(iata, displayLabel, null))
        } else {
            ResolvedChecklistAction.ShowPopup(PlaceActionTarget.Airport(iata, airport?.name ?: iata, airport))
        }
    }
    setId in sightEditions || setId in journeyExperienceSets -> {
        val entityId = member.entityId ?: member.code.takeIf(::looksLikeUuid)
        when {
            entityId == null -> null
            member.collected -> ResolvedChecklistAction.OpenEntity(entityId)
            else -> ResolvedChecklistAction.ShowPopup(PlaceActionTarget.Sight(entityId, displayLabel))
        }
    }
    setId == "MULTI_AIRPORT_METROS" || setId == "FLOWN_M49_CONTINENT_PAIRS" -> {
        if (member.collected) null
        else ResolvedChecklistAction.ShowPopup(PlaceActionTarget.FlightGoal(displayLabel))
    }
    else -> null
}

private val journeyExperienceSets = setOf(
    "ISLANDS_ARRIVED_BY_SEA",
    "CONFIRMED_NAMED_TRAILS",
    "CONFIRMED_NAMED_ROADS",
    "CONFIRMED_NATURAL_PHENOMENA",
)

@Composable
internal fun MemberChecklist(
    family: AchievementFamilyDto,
    onMemberClick: ((AchievementMemberDto, String) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val countries = isCountryChecklistSet(family.setId)
    val (done, missing) = remember(family.checklist) { family.checklist.partition { it.collected } }
    Column(Modifier.testTag("achievement-checklist"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (missing.isNotEmpty()) MemberGroup(
            strings.text(if (countries) "achievements.to_visit" else "achievements.missing"),
            missing,
            family.setId,
            onMemberClick,
        )
        if (done.isNotEmpty()) MemberGroup(
            strings.text(if (countries) "achievements.visited" else "achievements.done"),
            done,
            family.setId,
            onMemberClick,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberGroup(
    title: String,
    members: List<AchievementMemberDto>,
    setId: String,
    onMemberClick: ((AchievementMemberDto, String) -> Unit)?,
) {
    val strings = LocalUiStrings.current
    val palette = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val success = TripventorySemanticColors.onSuccessContainer
    val successBorder = TripventorySemanticColors.success
    var limit by remember(members) { mutableStateOf(12) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "$title · ${members.size}",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            members.take(limit).forEach { member ->
                val state = strings.text(if (member.collected) "achievements.done" else "achievements.missing")
                val label = if (setId == "FLOWN_M49_CONTINENT_PAIRS") {
                    member.code.split(':').joinToString(" ↔ ") { strings.text("explore.continent_${it.lowercase()}") }
                } else member.label
                val clickable = onMemberClick != null && !(member.collected && (setId == "MULTI_AIRPORT_METROS" || setId == "FLOWN_M49_CONTINENT_PAIRS"))
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val shape = RoundedCornerShape(12.dp)
                val container = if (member.collected) {
                    TripventorySemanticColors.successContainer
                } else if (hovered && clickable) {
                    palette.surfaceContainerHighest
                } else {
                    palette.onSurface.copy(alpha = 0.06f)
                }
                val border = when {
                    member.collected && hovered && clickable -> successBorder.copy(alpha = 0.72f)
                    member.collected -> successBorder.copy(alpha = 0.36f)
                    hovered && clickable -> palette.primary.copy(alpha = 0.55f)
                    else -> palette.outlineVariant.copy(alpha = 0.55f)
                }
                Surface(
                    shape = shape,
                    color = container,
                    border = BorderStroke(1.dp, border),
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(shape)
                        .then(
                            if (clickable) {
                                Modifier
                                    .hoverable(interaction)
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                        role = Role.Button,
                                    ) {
                                        focus.clearFocus(force = true)
                                        onMemberClick.invoke(member, label)
                                    }
                            } else Modifier
                        )
                        .testTag("achievement-member-${member.code}")
                        .semantics(mergeDescendants = true) { stateDescription = state },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (member.collected) {
                            Icon(Icons.Filled.Check, null, Modifier.size(15.dp), tint = success)
                        } else {
                            Box(
                                Modifier.size(12.dp)
                                    .border(1.25.dp, if (hovered && clickable) palette.primary else palette.onSurfaceVariant, CircleShape)
                            )
                        }
                        Text(
                            label,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (member.collected) FontWeight.Medium else FontWeight.Normal,
                            color = if (member.collected) success else palette.onSurface,
                        )
                    }
                }
            }
        }
        if (members.size > limit) {
            TextButton(onClick = { limit += 24 }) {
                Text(strings.text("explore.set_show_more", members.size - limit))
            }
        }
    }
}

internal val sightEditions = setOf("WORLD_ICONS_250", "UNESCO_SITES", "UNESCO_NATURAL", "UNESCO_CULTURAL", "UNESCO_MIXED")

/** Don't infer missing visits from a partial catalogue or one inconsistent with the score. */
internal fun matchingSights(family: AchievementFamilyDto, rows: List<SightCatalogItemDto>): List<AchievementMemberDto> {
    if (family.setId !in sightEditions) return emptyList()
    val members = when (family.setId) {
        "WORLD_ICONS_250" -> rows
        else -> {
            if (!UnescoProgressCache.isCompleteRoster(rows)) return emptyList()
            rows.filter { family.setId == "UNESCO_SITES" || "UNESCO_${it.unescoKind}" == family.setId }
        }
    }
    if (members.size != family.total || members.distinctBy { it.geoEntityId }.size != members.size) return emptyList()
    val visited = members.filter { it.visited }.mapTo(hashSetOf()) { it.geoEntityId }
    if (visited.size != family.collected || family.tiers.any { !visited.containsAll(it.evidenceIds) }) return emptyList()
    return members.map { AchievementMemberDto(it.geoEntityId, it.name, it.visited, entityId = it.geoEntityId) }
}

@Composable
internal fun SightChecklist(
    family: AchievementFamilyDto,
    api: TravelDataApi,
    readCache: OfflineReadCache,
    onMemberClick: ((AchievementMemberDto, String) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val language = strings.language.code
    var open by remember(family) { mutableStateOf(false) }
    var items by remember(family, api, readCache, language) { mutableStateOf<List<AchievementMemberDto>?>(null) }
    TextButton(onClick = { open = !open }, modifier = Modifier.testTag("achievement-places-toggle")) {
        Text(strings.text(if (open) "overview.flags_show_less" else "achievements.places"))
    }
    if (!open) return
    val icons = family.setId == "WORLD_ICONS_250"
    val reader = rememberUnescoReader(api, readCache, language)
    val disconnected by OfflineMode.disconnected.collectAsState()
    val frame = privateHistoryFrame(readCache, listOf(OfflineReadCache.KEY_UNESCO_SIGHTS))
    val observed by reader.state.collectAsState()
    var unescoSettled by remember(reader) { mutableStateOf(false) }
    LaunchedEffect(family, api, readCache, language, reader, disconnected) {
        if (icons) {
            if (!items.isNullOrEmpty()) return@LaunchedEffect
            val rows = (if (disconnected) null else cancellableRunCatching { api.listTopSights() }.getOrNull())
                ?: readCache.load(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer()))
            items = matchingSights(family, rows.orEmpty())
        } else {
            try { reader.refresh(foreground = true) } finally { unescoSettled = true }
        }
    }
    val list = if (icons) items else {
        val saved = reader.visible(observed).snapshot.takeUnless { frame.denied }
        if (saved == null && !unescoSettled && !frame.denied) null else matchingSights(family, saved?.items.orEmpty())
    }
    when {
        list == null -> Text(strings.text("common.state.loading"))
        list.isEmpty() -> Text(strings.text("achievements.detail_unknown"))
        else -> MemberChecklist(family.copy(checklist = list), onMemberClick = onMemberClick)
    }
}
