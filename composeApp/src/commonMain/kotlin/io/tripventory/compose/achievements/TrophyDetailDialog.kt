package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalPlaceQuickActions
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.PlaceActionTarget
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.UnvisitedPlaceActionDialog
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.labelKey
import io.tripventory.shared.api.AchievementMemberDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

/**
 * Focused, atmospheric detail window opened when tapping any trophy card.
 * Shows the artwork, what to do to earn it, calm progress metrics, and the complete milestone ladder.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrophyDetailDialog(
    group: TrophyFamilyGroup,
    api: TravelDataApi,
    readCache: OfflineReadCache,
    onDismiss: () -> Unit,
    airportCatalogue: AirportOfflineCatalogue? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val quickActions = LocalPlaceQuickActions.current
    val family = group.primary.family
    val primaryTier = group.primary.tier
    val accent = TripventorySemanticColors.achievement
    val sortedTiers = family.tiers.sortedWith(
        compareBy<AchievementTierDto> { it.threshold }.thenBy { it.tier.ordinal }
    )
    val howKey = UiTextAchievements.familyHow(family.familyId)
    val howText = strings.text(howKey).takeIf { it != howKey }
    val count = family.collected
    val earned = sortedTiers.lastOrNull { it.unlocked }
    val next = primaryTier.takeUnless { it.unlocked } ?: sortedTiers.firstOrNull { !it.unlocked }
    val target = next ?: earned ?: primaryTier
    val currentAccent = (earned?.tier ?: target.tier).accent()
    val surfaceColor = MaterialTheme.colorScheme.surface

    val isCountrySet = isCountryChecklistSet(family.setId)
    val isAirportSet = isAirportChecklistSet(family.setId)
    var countries by remember(readCache, family.setId) {
        mutableStateOf(
            if (isCountrySet) readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())?.countries.orEmpty()
            else emptyList()
        )
    }
    LaunchedEffect(api, readCache, isCountrySet) {
        if (isCountrySet && countries.isEmpty()) {
            cancellableRunCatching { api.countriesProgress() }.getOrNull()?.let { progress ->
                countries = progress.countries
            }
        }
    }
    val countriesByKey = remember(countries) {
        buildMap {
            countries.forEach { item ->
                put(item.mapKey.uppercase(), item)
                item.isoAlpha3?.let { put(it.uppercase(), item) }
                item.isoAlpha2?.let { put(it.uppercase(), item) }
            }
        }
    }
    val countriesById = remember(countries) { countries.associateBy { it.geoEntityId } }
    var airportsByCode by remember(airportCatalogue, isAirportSet) {
        mutableStateOf<Map<String, AirportSnapshotEntryDto>>(emptyMap())
    }
    LaunchedEffect(airportCatalogue, isAirportSet) {
        if (isAirportSet && airportCatalogue != null) {
            val all = airportCatalogue.all()
            airportsByCode = buildMap {
                all.forEach { ap ->
                    ap.icaoCode?.let { icao -> put("${icao.uppercase()}:${ap.iataCode.uppercase()}", ap) }
                    put(ap.iataCode.uppercase(), ap)
                }
            }
        }
    }

    var pendingAction by remember(family.familyId) { mutableStateOf<PlaceActionTarget?>(null) }
    val activePending = pendingAction
    if (activePending != null && quickActions != null) {
        UnvisitedPlaceActionDialog(
            target = activePending,
            actions = quickActions,
            onDismiss = { pendingAction = null },
            onNavigateAway = {
                pendingAction = null
                onDismiss()
            },
        )
        return
    }

    val handleMemberClick: ((AchievementMemberDto, String) -> Unit)? = quickActions?.let { qa ->
        { member, label ->
            when (val resolved = resolveAchievementMemberAction(family.setId, member, countriesByKey, airportsByCode, label)) {
                is ResolvedChecklistAction.OpenCountry -> {
                    focus.clearFocus(force = true)
                    onDismiss()
                    qa.onOpenCountryProfile(resolved.mapKey)
                }
                is ResolvedChecklistAction.OpenEntity -> {
                    focus.clearFocus(force = true)
                    onDismiss()
                    qa.onOpenEntityCard(resolved.entityId, false)
                }
                is ResolvedChecklistAction.ShowPopup -> pendingAction = resolved.target
                null -> Unit
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 504.dp)
                .fillMaxWidth()
                .heightIn(max = 748.dp)
                .testTag("trophy-detail-dialog"),
            shape = RoundedCornerShape(24.dp),
            color = surfaceColor,
            border = BorderStroke(1.dp, currentAccent.copy(alpha = if (earned != null) 0.45f else 0.24f)),
            tonalElevation = 0.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatTrophyTitle(family, strings),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).testTag("trophy-detail-title"),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("trophy-detail-close")) {
                        Icon(Icons.Filled.Close, strings.text(UiTextAchievements.DETAIL_CLOSE))
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val largeText = LocalDensity.current.fontScale > 1.35f
                        FlowRow(
                            Modifier.fillMaxWidth().testTag("trophy-detail-progress"),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(if (largeText) 1f else 0.43f)
                                    .aspectRatio(1.25f)
                                    .clip(RoundedCornerShape(16.dp)),
                            ) {
                                TrophyIllustration(
                                    family.familyId,
                                    Modifier.matchParentSize(),
                                    earned = primaryTier.unlocked,
                                )
                                TierEmblem(
                                    tier = earned?.tier ?: target.tier,
                                    earned = earned != null,
                                    size = 36.dp,
                                    medallion = true,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(8.dp)
                                        .testTag("trophy-detail-emblem-${family.familyId}"),
                                )
                            }
                            Column(
                                Modifier.weight(1f).align(Alignment.CenterVertically),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (earned != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.testTag("trophy-detail-current-tier"),
                                    ) {
                                        TierEmblem(
                                            tier = earned.tier,
                                            earned = true,
                                            size = 20.dp,
                                            medallion = false,
                                        )
                                        Text(
                                            text = strings.text(earned.tier.labelKey()),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = earned.tier.accent(),
                                        )
                                    }
                                    val points = sortedTiers.filter { it.unlocked }.sumOf { it.tier.trophyBonusTp }
                                    Text(strings.text("achievements.points_earned", strings.integer(points.toLong())),
                                        style = MaterialTheme.typography.labelMedium, color = accent,
                                        modifier = Modifier.testTag("trophy-earned-points"))
                                } else {
                                    Text(
                                        if (next != null) strings.text("achievements.next_level", strings.text(next.tier.labelKey()))
                                        else "✓  ${strings.text(target.tier.labelKey())}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (count != null && target.threshold > 0) {
                                    achievementMetric(family.setId)?.let { metric ->
                                        Text(strings.text("achievements.metric.$metric"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("trophy-progress-unit"))
                                    }
                                    Text(
                                        "${strings.integer(count.toLong())} / ${formatTrophyValue(family.familyId, target.threshold, strings)}",
                                        style = tabularStyle(MaterialTheme.typography.titleLarge),
                                    )
                                    if (next != null) {
                                        TrophyMeter(target.tier, count.toFloat() / target.threshold, height = 5.dp)
                                    }
                                    Text(
                                        if (next == null) strings.text("achievements.complete")
                                        else strings.text(UiTextAchievements.DETAIL_REMAINING,
                                            formatTrophyValue(family.familyId, (next.threshold - count).coerceAtLeast(0), strings)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (next != null && earned != null) {
                            Text(
                                strings.text("achievements.earned_at", strings.text(earned.tier.labelKey()),
                                    formatTrophyValue(family.familyId, earned.threshold, strings)),
                                color = earned.tier.accent(), style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        Text(
                            text = when {
                                !family.resolved && count == null -> strings.text(UiTextAchievements.DETAIL_UNKNOWN)
                                howText != null -> howText
                                else -> strings.text(UiTextAchievements.THRESHOLD,
                                    formatTrophyValue(family.familyId, primaryTier.threshold, strings))
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("trophy-detail-how"),
                        )
                        family.monthlyFlights?.takeIf { family.setId == "FLIGHT_MONTHS" && it.size == 12 }
                            ?.let { FlightCalendar(it) }

                        if (family.checklist.isNotEmpty()) MemberChecklist(family, onMemberClick = handleMemberClick)
                        else if (family.setId in sightEditions) SightChecklist(family, api, readCache, onMemberClick = handleMemberClick)

                        // Clean borderless milestone ladder for multi-tier families
                        if (sortedTiers.isNotEmpty()) {
                            Column(
                                modifier = Modifier.testTag("trophy-detail-milestones"),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = strings.text(UiTextAchievements.DETAIL_MILESTONES),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 4.dp),
                                )
                                sortedTiers.forEach { t ->
                                    val tierAccent = t.tier.accent()
                                    val isCurrent = t == earned
                                    val isTarget = t == next
                                    val rowBackground = when {
                                        isCurrent -> tierAccent.copy(alpha = 0.14f)
                                        isTarget -> tierAccent.copy(alpha = 0.08f)
                                        t.unlocked -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.03f)
                                        else -> Color.Transparent
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(rowBackground)
                                            .testTag("trophy-detail-milestone-${t.tier.name.lowercase()}-${if (t.unlocked) "earned" else "locked"}")
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        TierEmblem(
                                            tier = t.tier,
                                            earned = t.unlocked,
                                            size = 26.dp,
                                            medallion = false,
                                        )
                                        Column(Modifier.weight(1f)) {
                                            FlowRow(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(
                                                        "${strings.text(t.tier.labelKey())} · ${formatTrophyValue(family.familyId, t.threshold, strings)}",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = if (t.unlocked || isTarget) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = if (isCurrent) tierAccent else MaterialTheme.colorScheme.onSurface,
                                                    )
                                                    if (t.unlocked) {
                                                        Icon(
                                                            imageVector = Icons.Filled.Check,
                                                            contentDescription = strings.text(UiTextAchievements.UNLOCKED),
                                                            tint = tierAccent,
                                                            modifier = Modifier.size(14.dp),
                                                        )
                                                    }
                                                }
                                                Text(
                                                    "+${strings.integer(t.tier.trophyBonusTp.toLong())} TP",
                                                    style = tabularStyle(MaterialTheme.typography.labelLarge),
                                                    color = if (t.unlocked) tierAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            if (!t.unlocked && count != null) {
                                                Text(
                                                    strings.text(UiTextAchievements.DETAIL_REMAINING,
                                                        formatTrophyValue(family.familyId, (t.threshold - count).coerceAtLeast(0), strings)),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Evidence place artwork showcase when unlocked
                        val evidence = earned?.evidenceArt.orEmpty()
                        if (evidence.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = strings.text(UiTextAchievements.DETAIL_EARNED_PLACES),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    evidence.forEach { art ->
                                        val countryKey = if (isCountrySet) countriesById[art.id]?.mapKey else null
                                        val entityId = art.id.takeIf(::looksLikeUuid)
                                        val canOpen = quickActions != null && (countryKey != null || entityId != null)
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .then(
                                                    if (canOpen) {
                                                        Modifier.clickable(role = Role.Button) {
                                                            focus.clearFocus(force = true)
                                                            onDismiss()
                                                            if (countryKey != null) quickActions?.onOpenCountryProfile(countryKey)
                                                            else if (entityId != null) quickActions?.onOpenEntityCard(entityId, false)
                                                        }
                                                    } else Modifier
                                                )
                                                .padding(2.dp),
                                        ) {
                                            PlaceArt(
                                                artKey = art.artKey,
                                                category = CollectibleCategory.fromPlaceCode(art.categoryCode),
                                                state = InkState.INKED,
                                                size = 38.dp,
                                                reducedMotion = true,
                                                contentDescription = strings.text(
                                                    UiTextAchievements.MEMBER_ART,
                                                    art.name ?: strings.text(family.titleKey)
                                                ),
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
private fun FlightCalendar(counts: List<Int>) {
    val strings = LocalUiStrings.current
    val peak = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val gold = TripventorySemanticColors.achievement
    Column(Modifier.testTag("trophy-flight-months"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text("achievements.by_month"), style = MaterialTheme.typography.titleSmall)
        counts.forEachIndexed { index, count ->
            Row(
                Modifier.fillMaxWidth().testTag("trophy-flight-month-${index + 1}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    strings.text("month.long.${index + 1}"), Modifier.weight(1.05f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Box(Modifier.weight(1.65f).height(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant)) {
                    Box(Modifier.fillMaxWidth(count.toFloat() / peak).height(7.dp).clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(gold.copy(alpha = 0.65f), TripventorySemanticColors.onAchievementContainer))))
                }
                Text(
                    strings.integer(count.toLong()), modifier = Modifier.weight(0.48f),
                    textAlign = TextAlign.End, style = tabularStyle(MaterialTheme.typography.titleSmall),
                    color = if (count > 0) gold else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** What the evaluator counts, which can differ from the activity in the badge title. */
internal fun achievementMetric(setId: String): String? = when (setId) {
    "UN_193_COUNTRIES", "CARRIER_COUNTRIES", "BEST_YEAR_NEW_UN_COUNTRIES",
    "UN_COUNTRIES_CAPITAL_CITY_CULTURAL_NATURAL", "UN_COUNTRIES_TWO_NON_CAPITAL_TOP_CITIES" -> "countries"
    "FLOWN_DOMESTIC_TERRITORIES", "ISO_249_TERRITORIES", "BEST_GATEWAY_FOREIGN_TERRITORIES",
    "ISO_TERRITORIES_ENTERED_THREE_MODES" -> "territories"
    "AIRPORTS_RARE_OR_BETTER", "AIRPORTS_VAULTED", "FLOWN_AIRPORTS" -> "airports"
    "AIRCRAFT_RARE_OR_BETTER", "CLASSIC_AIRCRAFT", "KNOWN_AIRCRAFT_TYPES" -> "types"
    "ISLANDS_AND_NATURE", "CURATED_PLACES_ALL_FOUR_QUARTERS", "TEN_CURATED_POINTS_IN_FIFTY_KM" -> "places"
    "COMPLETED_FLIGHTS" -> "flights"
    "FLOWN_ROUTES", "MULTI_CARRIER_ROUTES" -> "routes"
    "RECORDED_CARRIERS", "HISTORICAL_CARRIERS" -> "carriers"
    "AIRCRAFT_FAMILIES", "PROPELLER_FAMILIES" -> "families"
    "AIRCRAFT_MANUFACTURERS" -> "makers"
    "FLIGHT_MONTHS" -> "months"
    "FLIGHT_YEARS", "CONSECUTIVE_DISCOVERY_YEARS" -> "years"
    "MULTI_AIRPORT_METROS" -> "metros"
    "FLOWN_DISTANCE_KM" -> "distance"
    "FLOWN_M49_CONTINENT_PAIRS" -> "continents"
    "PARALLEL_SERVED_CITY_ROUTES" -> "cities"
    "COUNTED_PRESENCE_DECADES" -> "decades"
    "ISLANDS_ARRIVED_BY_SEA" -> "islands"
    "CONFIRMED_NATURAL_PHENOMENA" -> "phenomena"
    "CONFIRMED_NAMED_TRAILS" -> "trails"
    "CONFIRMED_NAMED_ROADS" -> "roads"
    else -> when {
        setId in sightEditions -> "places"
        setId.startsWith("UN_CONTINENT_") -> "countries"
        setId.startsWith("AIRPORT_COMPLETION_") -> "airports"
        setId.startsWith("FLOWN_AIRCRAFT_SEATS_LT_") || setId.startsWith("FLOWN_MAKER_") -> "flights"
        else -> null
    }
}
