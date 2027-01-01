package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.HorizontalDivider
import io.tripventory.shared.api.CountryItemDto
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.SightScoreProfile
import io.tripventory.compose.airport.AirportRunwayMap
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AirportVisitKind
import io.tripventory.shared.domain.SavedFlightFilter
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportRarityV2
import io.tripventory.shared.offline.airports.displayRarity
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

internal data class AirportPassportFacts(
    val counters: AirportCounters? = null,
    val firstVisitOn: LocalDate? = null,
    val latestVisitOn: LocalDate? = null,
    val personalOrdinal: Int? = null
)

internal data class AirportPassportData(
    val airport: AirportSnapshotEntryDto,
    val facts: AirportPassportFacts,
    val publishedScoresAvailable: Boolean = false,
    val crownJewelIata: String? = null,
)

internal fun airportPassportFacts(iata: String, flights: List<SavedFlightOption>, historyComplete: Boolean = true): AirportPassportFacts {
    val code = iata.trim().uppercase()
    if (code.isEmpty()) return AirportPassportFacts()
    fun origin(flight: SavedFlightOption) = flight.originIata?.uppercase() ?: flight.routeLabel.substringBefore(' ').uppercase()
    fun destination(flight: SavedFlightOption) = (
        flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" }
            ?: flight.destinationIata
            ?: flight.routeLabel.substringAfterLast(' ')
        ).uppercase()
    fun date(value: String?) = value?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun departureDate(flight: SavedFlightOption) = date(flight.actualDepartureLocal ?: flight.scheduledDepartureLocal)
    fun arrivalDate(flight: SavedFlightOption) = date(flight.actualArrivalLocal ?: flight.scheduledArrivalLocal)
    val firstByAirport = mutableMapOf<String, LocalDate>()
    var latestAtSelectedAirport: LocalDate? = null
    var hasUndatedTouch = false
    fun recordTouch(airport: String, day: LocalDate?) {
        if (airport.isBlank()) return
        if (day == null) {
            hasUndatedTouch = true
            return
        }
        val first = firstByAirport[airport]
        if (first == null || day < first) firstByAirport[airport] = day
        if (airport == code) {
            val latest = latestAtSelectedAirport
            if (latest == null || day > latest) latestAtSelectedAirport = day
        }
    }

    // Keep only the earliest day per airport and the selected airport's latest day.
    // Attribute each touch to its own local date, especially on overnight flights.
    for (flight in flights) {
        if (flight.status != "COMPLETED" && flight.status != "DIVERTED") continue
        recordTouch(origin(flight), departureDate(flight))
        recordTouch(destination(flight), arrivalDate(flight))
    }

    val firstVisitOn = firstByAirport[code]
    val hasFirstDayTie = firstByAirport.any { (airport, day) -> airport != code && day == firstVisitOn }
    val personalOrdinal = if (!historyComplete || firstVisitOn == null || hasUndatedTouch || hasFirstDayTie) {
        null
    } else {
        firstByAirport.values.count { it < firstVisitOn } + 1
    }
    return AirportPassportFacts(
        counters = null,
        firstVisitOn = firstVisitOn,
        latestVisitOn = latestAtSelectedAirport,
        personalOrdinal = personalOrdinal
    )
}

internal fun airportPassportUsesTwoColumns(widthDp: Float, fontScale: Float, hasCompanionCards: Boolean): Boolean =
    hasCompanionCards && widthDp / fontScale.coerceAtLeast(1f) >= 840f

internal fun airportPassportStripInline(widthDp: Float, fontScale: Float): Boolean =
    widthDp / fontScale.coerceAtLeast(1f) >= 320f

internal fun airportPassportWeatherLine(weather: AirportWeather?, strings: UiStrings): String? =
    weather?.let {
        strings.text(UiTextAviation.FLIGHTD_WEATHER_TITLE) + ": " +
            strings.text(UiTextAviation.FLIGHTD_WEATHER_LINE, it.temperatureC.toInt(), strings.text(it.conditionKey), it.windKmh.toInt())
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportPassport(
    profile: AirportProfileDto,
    data: AirportPassportData?,
    onOpenFlights: ((SavedFlightFilter) -> Unit)?,
    connections: @Composable () -> Unit,
    boardContent: @Composable () -> Unit,
    extraDetails: @Composable () -> Unit,
    knowledge: AirportKnowledgeDto? = null,
    crownJewelReason: String? = null,
    onOpenUrl: (String) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val airport = profile.airport
    val hasClock = remember(airport.timeZoneId) {
        airportLocalTime(Clock.System.now(), airport.timeZoneId) != null
    }
    val knowledgeGroups = remember(knowledge, strings.language.code) {
        buildAirportKnowledgeGroups(knowledge, strings)
    }
    val hasKnowledge = knowledgeGroups.isNotEmpty()
    val hasVisits = data?.facts?.counters?.let {
        it.flownTakeoffs > 0 || it.qualifyingStayLandings > 0 || it.transitLandings > 0 || it.groundVisits > 0
    } == true
    AutoWeatherLine(
        strings.text(UiTextAviation.FLIGHTD_WEATHER_TITLE), airport.latitude, airport.longitude,
        rememberAirportWeatherSource(), strings, "airport-passport-weather"
    ) { weather, _ ->
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-passport")) {
            val wide = airportPassportUsesTwoColumns(maxWidth.value, LocalDensity.current.fontScale, crownJewelReason != null || hasClock || weather != null || (hasVisits && hasKnowledge))
            // The complete collapsed passport has to remain scannable on a normal phone.
            // Large text and wide layouts keep their original, generous spacing.
            val compact = !wide && maxWidth.value <= 420f && LocalDensity.current.fontScale <= 1.25f
            val datesShownBelow = compact && hasVisits && data?.facts?.let { it.firstVisitOn != null && it.latestVisitOn != null } == true
            val scoreData = data?.takeIf { it.airport.geoEntityId == airport.geoEntityId }
            val wideRated = wide && scoreData?.airport?.score != null
            val identity: @Composable () -> Unit = {
                AirportPassportHeader(profile, data, compact, datesShownBelow)
                AirportPassportVisits(data, onOpenFlights, compact)
            }
            Column(Modifier.fillMaxWidth().testTag("airport-passport-content"), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 16.dp)) {
                if (wide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(0.6f).testTag("airport-passport-left"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            identity()
                            // When there is no personal history, practical airport information
                            // belongs under the identity instead of leaving an empty primary column.
                            if (crownJewelReason != null) AirportPassportStrip(profile, weather, hasClock)
                            else if (!hasVisits) AirportPassportKnowledge(knowledgeGroups, onOpenUrl, resetKey = knowledge)
                        }
                        Column(Modifier.weight(0.4f).testTag("airport-passport-right"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (crownJewelReason != null) AirportPassportCrownJewel(crownJewelReason)
                            else AirportPassportStrip(profile, weather, hasClock)
                            if (!wideRated) AirportPassportScore(scoreData)
                            if (crownJewelReason != null || hasVisits) AirportPassportKnowledge(knowledgeGroups, onOpenUrl, resetKey = knowledge)
                            if (!wideRated && !profile.hasFlightBoard) connections()
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().testTag("airport-passport-left"), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                        identity()
                        crownJewelReason?.let { AirportPassportCrownJewel(it) }
                        AirportPassportScore(scoreData)
                        AirportPassportKnowledge(knowledgeGroups, onOpenUrl, resetKey = knowledge)
                        AirportPassportStrip(profile, weather, hasClock)
                    }
                }
                // Let the chart and its criteria share one full-width card on large displays.
                // This avoids a tall, narrow sidebar with an otherwise empty primary column.
                if (wideRated) AirportPassportScore(scoreData)
                profile.runways?.let { AirportRunwayMap(airport.geoEntityId, it) }
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("airport-drawers"),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        AirportPassportDetails(profile, data?.airport, weather, strings, extraDetails)
                        if (profile.hasFlightBoard) {
                            HorizontalDivider()
                            boardContent()
                        }
                    }
                }
                if ((!wide || wideRated) && !profile.hasFlightBoard) connections()
            }
        }
    }
}

/** Slot 3. Without a catalogue row the score is unknown, so nothing is claimed either way. */
@Composable
internal fun AirportPassportScore(data: AirportPassportData?) {
    if (data == null) return
    val strings = LocalUiStrings.current
    val published = data.airport.score
    if (published == null) {
        // An old or unqualified public catalogue still offers useful airport facts, not proof of no rating.
        val known = data.publishedScoresAvailable
        Text(
            strings.text(UiTextAviation.AIRPORT_SCORE_TITLE) + " · " + strings.text(
                if (known) UiTextAviation.AIRPORT_SCORE_UNRATED else UiTextAviation.AIRPORT_SCORE_UNKNOWN
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(if (known) "airport-passport-unrated" else "airport-passport-score-unknown")
        )
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("airport-passport-score"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviation.AIRPORT_SCORE_TITLE), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            SightScoreProfile(
                score = published.score,
                heading = strings.text(
                    UiTextAviation.AIRPORT_SCORE_RANK,
                    strings.integer(published.rank.toLong()),
                    strings.integer(published.rankedCount.toLong())
                ),
                airport = true
            )
        }
    }
}

@Composable
private fun AirportPassportCrownJewel(reason: String) {
    val strings = LocalUiStrings.current
    Card(
        modifier = Modifier.fillMaxWidth().testTag("airport-passport-crown-jewel"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(strings.text(UiTextAviation.SET_CROWN_JEWELS), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AirportPassportHeader(profile: AirportProfileDto, data: AirportPassportData?, compact: Boolean, datesShownBelow: Boolean) {
    val strings = LocalUiStrings.current
    val airport = profile.airport
    val accent = airportRarityAccent(data?.airport ?: AirportSnapshotEntryDto(
        geoEntityId = airport.geoEntityId,
        iataCode = airport.iataCode.orEmpty(),
        name = airport.name,
        lifecycleStatus = airport.lifecycleStatus
    ))
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("airport-passport-header")
    ) {
        val iata = airport.iataCode?.takeIf { it.length == 3 && it.all { letter -> letter in 'A'..'Z' } }
        val header: @Composable (Modifier, HoldCopyFeedback?) -> Unit = { codeAction, copied ->
            Column(
                Modifier.fillMaxWidth().background(
                    Brush.linearGradient(listOf(accent.copy(alpha = 0.18f), MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)))
                ).padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 10.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
            ) {
                Row(Modifier.fillMaxWidth().testTag("airport-passport-stamp"), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    val stamp: @Composable () -> Unit = {
                        Text(
                            iata ?: airport.icaoCode ?: airport.sourceIdent ?: "—",
                            codeAction.heightIn(min = 48.dp).padding(end = 4.dp),
                            style = if (iata != null) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (iata == null) stamp() else DisableSelection { stamp() }
                    if (iata != null && LocalDensity.current.fontScale <= 1.25f) {
                        PassportFlightPath(Modifier.fillMaxWidth(0.75f))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)) {
                    val location = listOfNotNull(airport.cityName, airport.countryName)
                        .filter { it.isNotBlank() && !it.equals(airport.name, ignoreCase = true) }
                        .distinct().joinToString(" · ")
                    if (location.isNotEmpty()) {
                        val openCountryProfile = io.tripventory.compose.countryprofile.LocalOpenCountryProfile.current
                        val flagKey = airport.countryFlag?.mapKey
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = if (openCountryProfile != null && flagKey != null) {
                                Modifier.clickable { openCountryProfile(flagKey) }.testTag("airport-passport-country-link")
                            } else Modifier,
                        ) {
                            airport.countryFlag?.let { flag ->
                                CountryFlag(
                                    CountryItemDto(geoEntityId = flag.geoEntityId, name = flag.name, mapKey = flag.mapKey,
                                        isoAlpha2 = flag.isoAlpha2, flagEmoji = flag.flagEmoji, flagAssetKey = flag.flagAssetKey),
                                    modifier = Modifier.size(28.dp, 20.dp), emojiSize = MaterialTheme.typography.titleMedium.fontSize
                                )
                            }
                            Text(location, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text(airport.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val facts = data?.facts
                    val snap = data?.airport ?: AirportSnapshotEntryDto(
                        geoEntityId = airport.geoEntityId,
                        iataCode = airport.iataCode.orEmpty(),
                        icaoCode = airport.icaoCode,
                        name = airport.name,
                        lifecycleStatus = airport.lifecycleStatus,
                    )
                    if (snap.displayRarity() != null) {
                        AirportRarityBadge(snap)
                    }
                    facts?.personalOrdinal?.let { ordinal ->
                        Text(
                            strings.text(UiTextAviation.AIRPORT_PASSPORT_ORDINAL, ordinal),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("airport-passport-ordinal")
                        )
                    }
                    if (!datesShownBelow && (facts?.firstVisitOn != null || facts?.latestVisitOn != null)) {
                        val dateLine = listOfNotNull(
                            facts.firstVisitOn?.let { "${strings.text(io.tripventory.compose.aviation.UiTextAviationCollection.PASSPORT_AIRPORT_FIRST)} $it" },
                            facts.latestVisitOn?.takeIf { it != facts.firstVisitOn }?.let { "${strings.text(io.tripventory.compose.aviation.UiTextAviationCollection.PASSPORT_AIRPORT_LATEST)} $it" },
                        ).joinToString(" · ")
                        if (dateLine.isNotEmpty()) {
                            Text(
                                dateLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("airport-passport-dates"),
                            )
                        }
                    }
                    val albumIds = remember(snap) { io.tripventory.shared.flight.AviationAlbums.albumIdsForAirportEntry(snap) }
                    if (albumIds.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.testTag("airport-passport-albums"),
                        ) {
                            val journal = io.tripventory.compose.aviation.LocalJournal.current
                            albumIds.forEach { albumId ->
                                Surface(
                                    modifier = if (journal == null) Modifier else Modifier.clickable {
                                        journal.open("airports")
                                        journal.album = albumId
                                    },
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Text(
                                        strings.text(albumId.titleKey),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            copied?.let { result ->
                Text(
                    strings.text(when (result) {
                        HoldCopyFeedback.HoldHint -> HOLD_TO_COPY_HINT
                        HoldCopyFeedback.Copied -> UiTextAviation.AIRPORT_IATA_COPIED
                        HoldCopyFeedback.Failed -> UiTextAviation.AIRPORT_IATA_COPY_FAILED
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result == HoldCopyFeedback.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                        .testTag("airport-copy-iata-result").semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (iata == null) {
            header(Modifier, null)
        } else {
            androidx.compose.runtime.key(airport.geoEntityId, iata) {
                HoldToCopyCode(iata, strings.text(UiTextAviation.AIRPORT_COPY_IATA), "airport-copy-iata", content = header)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportPassportVisits(data: AirportPassportData?, onOpenFlights: ((SavedFlightFilter) -> Unit)?, compact: Boolean) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val counters = data?.facts?.counters ?: return
    val iata = data.airport.iataCode
    val visits = listOfNotNull(
        counters.flownTakeoffs.takeIf { it > 0 }?.let {
            AirportPassportVisit("takeoff", strings.text(UiTextAviation.AIRPORT_STAT_TAKEOFFS), it, iata?.let { code ->
                SavedFlightFilter(from = code, statuses = setOf("COMPLETED", "DIVERTED"))
            })
        },
        counters.qualifyingStayLandings.takeIf { it > 0 }?.let {
            AirportPassportVisit("stay", strings.text(UiTextAviation.AIRPORT_STAT_STAYS), it, iata?.let { code ->
                SavedFlightFilter(to = code, statuses = setOf("COMPLETED", "DIVERTED"), airportVisitKind = AirportVisitKind.STAY)
            })
        },
        counters.transitLandings.takeIf { it > 0 }?.let {
            AirportPassportVisit("transit", strings.text(UiTextAviation.AIRPORT_STAT_TRANSITS), it, iata?.let { code ->
                SavedFlightFilter(to = code, statuses = setOf("COMPLETED", "DIVERTED"), airportVisitKind = AirportVisitKind.TRANSIT)
            })
        },
        counters.groundVisits.takeIf { it > 0 }?.let {
            AirportPassportVisit("ground", strings.text(UiTextAviation.AIRPORT_STAT_GROUND), it, null)
        }
    )
    if (visits.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-passport-visits")) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            effectiveWidth >= 600f -> minOf(4, visits.size)
            effectiveWidth >= 272f -> 2
            else -> 1
        }
        val total = visits.sumOf { it.count.toLong() }
        val tileWidth = (maxWidth - 12.dp * (columns - 1).toFloat()) / columns.toFloat()
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
            Text(strings.text(UiTextAviation.AIRPORT_PASSPORT_VISITS), style = MaterialTheme.typography.titleMedium)
            val first = data.facts.firstVisitOn
            val latest = data.facts.latestVisitOn
            if (first != null && latest != null) {
                Column(Modifier.testTag("airport-passport-dates")) {
                    Text(strings.text(UiTextAviation.AIRPORT_PASSPORT_FIRST, strings.date(first.toString())),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (first != latest) {
                        Text(strings.text(UiTextAviation.AIRPORT_PASSPORT_LATEST, strings.date(latest.toString())),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visits.forEach { visit ->
                    val action = if (visit.filter != null && onOpenFlights != null) {
                        Modifier.clickable(role = Role.Button) {
                            focus.clearFocus(force = true)
                            onOpenFlights(visit.filter)
                        }
                    } else Modifier
                    Column(
                        Modifier.width(tileWidth).testTag("airport-passport-visit-${visit.key}").then(action)
                            .heightIn(min = 48.dp).padding(vertical = if (compact) 2.dp else 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(visit.count.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            val glyph = when (visit.key) {
                                "takeoff" -> StatIcons.FlightTakeoff
                                "stay" -> StatIcons.FlightLand
                                "transit" -> StatIcons.Repeat
                                else -> StatIcons.Place
                            }
                            Icon(glyph, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                        AirportMeter(visit.count.toFloat() / total.toFloat())
                        Text(visit.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PassportFlightPath(modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    Box(modifier.heightIn(min = 48.dp).clearAndSetSemantics {}) {
        Canvas(Modifier.matchParentSize().padding(end = 22.dp)) {
            val route = Path().apply {
                moveTo(4.dp.toPx(), size.height * 0.75f)
                cubicTo(size.width * 0.35f, 0f, size.width * 0.65f, size.height * 0.7f, size.width, size.height * 0.3f)
            }
            drawPath(route, ink.copy(alpha = 0.8f), style = Stroke(
                width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
            ))
            drawCircle(ink, 3.dp.toPx(), Offset(4.dp.toPx(), size.height * 0.75f))
        }
        Icon(TripventoryIcons.Flight, null, Modifier.align(Alignment.TopEnd).size(24.dp).rotate(60f), tint = ink)
    }
}

@Composable
private fun AirportPassportStrip(profile: AirportProfileDto, weather: AirportWeather?, hasClock: Boolean) {
    if (!hasClock && weather == null) return
    val strings = LocalUiStrings.current
    val airport = profile.airport
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-passport-strip")) {
        val forecast: @Composable () -> Unit = {
            if (weather != null) {
                Row(Modifier.testTag("airport-passport-weather"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    WeatherIllustration(weather.conditionKey, weather.isDay, iconSize = 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text("${weather.temperatureC.toInt()}°C", style = MaterialTheme.typography.headlineSmall)
                        Text(strings.text(weather.conditionKey), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        val clock: @Composable () -> Unit = {
            if (hasClock) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(TripventoryIcons.Schedule, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    AirportLocalTimeLine(airport.geoEntityId, airport.timeZoneId, strings)
                }
            }
        }
        if (hasClock && weather != null && airportPassportStripInline(maxWidth.value, LocalDensity.current.fontScale)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) { forecast() }
                Column(Modifier.weight(1f)) { clock() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                forecast()
                clock()
            }
        }
    }
}

@Composable
internal fun AirportMeter(fraction: Float) {
    val ink = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f)
    Canvas(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(4.dp)) {
        drawRect(track)
        drawRect(ink, size = size.copy(width = size.width * fraction.coerceIn(0f, 1f)))
    }
}

@Composable
private fun AirportFact(icon: ImageVector, label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
private fun AirportPassportDetails(
    profile: AirportProfileDto,
    snapshot: AirportSnapshotEntryDto?,
    weather: AirportWeather?,
    strings: UiStrings,
    extraDetails: @Composable () -> Unit
) {
    var showDetails by remember(profile.airport.geoEntityId) { mutableStateOf(false) }
    val airport = profile.airport
    Column(Modifier.fillMaxWidth().testTag("airport-passport-details")) {
        AirportDisclosure(strings.text(UiTextSightAchievements.DETAILS), "airport-passport-details-toggle", showDetails, StatIcons.Info) {
            showDetails = it
        }
        if (!showDetails) return@Column
        HorizontalDivider()
        val traffic: @Composable () -> Unit = {
            snapshot?.let { entry ->
                AirportRarityBadge(entry, tagSuffix = "-details")
                val reason = entry.displayRarity().explanation
                if (reason != null && reason.name.isEstimatedRarityExplanation()) {
                    profile.enplanements?.takeIf { profile.passengerStatistics == null }?.let { figure ->
                        val estimate = AirportRarityV2.estimatedPassengers(figure.boardings)
                        val multiplier = AirportRarityV2.ESTIMATED_PASSENGERS_PER_ENPLANEMENT
                        val formula = "${figure.year} · ${figure.boardings} × $multiplier ≈ $estimate"
                        val source = figure.sourceUrl?.takeIf { it.startsWith("https://www.faa.gov/") }
                        val tag = Modifier.testTag("airport-estimate-figures-${entry.iataCode}")
                        if (source != null) {
                            val handler = androidx.compose.ui.platform.LocalUriHandler.current
                            TextButton(modifier = tag, onClick = { runCatching { handler.openUri(source) } }) {
                                Text("FAA · $formula")
                            }
                        } else {
                            Text(formula, modifier = tag, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        strings.text(UiTextAviation.AIRPORT_RARITY_EXPLAIN_PREFIX + reason.name),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("airport-rarity-explanation-${entry.iataCode}")
                    )
                }
            }
            extraDetails()
        }
        val conditions: @Composable () -> Unit = {
            if (weather != null) {
                AirportPair(
                    first = { WindReading(weather, strings, Modifier.fillMaxWidth(), showGusts = true) },
                    second = {
                        weather.humidityPercent?.let { humidity ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HumidityIllustration()
                                Column(Modifier.weight(1f)) {
                                    Text(strings.text(UiTextAviation.AIRPORT_WEATHER_HUMIDITY), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${strings.decimal(humidity, 0)}%", Modifier.testTag("airport-weather-humidity"), style = MaterialTheme.typography.titleLarge)
                                    AirportMeter(humidity.toFloat() / 100f)
                                }
                            }
                        }
                    },
                    hasSecond = weather.humidityPercent != null
                )
            }
        }
        val operations: @Composable () -> Unit = {
            AirportPair(
                first = {
                    AirportFact(TripventoryIcons.Flight, strings.text(UiTextAviation.AIRPORT_PASSPORT_STATUS)) {
                        Text(localizedAirportLifecycleStatus(strings, airport.lifecycleStatus), style = MaterialTheme.typography.titleMedium)
                    }
                },
                second = {
                    airport.timeZoneId?.let { zone ->
                        AirportFact(StatIcons.Public, strings.text(UiTextAviation.AIRPORT_PASSPORT_ZONE)) {
                            Text(zone, style = MaterialTheme.typography.titleMedium)
                            AirportLocalTimeLine(airport.geoEntityId, zone, strings, detailed = true)
                        }
                    }
                },
                hasSecond = airport.timeZoneId != null
            )
        }
        val location: @Composable () -> Unit = {
            if (airport.latitude != null && airport.longitude != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(StatIcons.Place, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(strings.text(UiTextEntity.COORDINATES, strings.decimal(airport.latitude!!, 4), strings.decimal(airport.longitude!!, 4)),
                        style = MaterialTheme.typography.bodyMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(StatIcons.Shield, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(strings.text(UiTextAviation.AIRPORT_WEATHER_PRIVACY),
                        modifier = Modifier.testTag("airport-passport-weather-privacy"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (effectiveWidth >= 600f && (snapshot != null || profile.passengerStatistics != null)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(0.42f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        traffic()
                        operations()
                    }
                    Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        conditions()
                        location()
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    traffic()
                    conditions()
                    operations()
                    location()
                }
            }
        }
    }
}

@Composable
private fun AirportPair(first: @Composable () -> Unit, second: @Composable () -> Unit, hasSecond: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (hasSecond && effectiveWidth >= 284f) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) { first() }
                Column(Modifier.weight(1f)) { second() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                first()
                if (hasSecond) second()
            }
        }
    }
}

private data class AirportPassportVisit(
    val key: String,
    val label: String,
    val count: Int,
    val filter: SavedFlightFilter?
)

@Composable
internal fun AirportDisclosure(
    label: String,
    tag: String,
    open: Boolean,
    icon: ImageVector,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleSmall,
    textColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    iconTint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    chevronTint: androidx.compose.ui.graphics.Color = androidx.compose.material3.LocalContentColor.current,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp,
    chevronSize: androidx.compose.ui.unit.Dp = 20.dp,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
    verticalPadding: androidx.compose.ui.unit.Dp = 8.dp,
    minHeight: androidx.compose.ui.unit.Dp = 48.dp,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.ui.graphics.RectangleShape,
    stateDescription: String? = null,
    onChange: (Boolean) -> Unit,
) {
    val focus = LocalFocusManager.current
    fun toggle() {
        focus.clearFocus(force = true)
        onChange(!open)
    }
    Row(
        Modifier.fillMaxWidth()
            .let { if (shape != androidx.compose.ui.graphics.RectangleShape) it.clip(shape) else it }
            .testTag(tag)
            .clickable(role = Role.Button, onClick = ::toggle)
            .semantics {
                stateDescription?.let { this.stateDescription = it }
                if (open) collapse { toggle(); true } else expand { toggle(); true }
            }
            .heightIn(min = minHeight)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(if (horizontalPadding == 0.dp) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(iconSize), tint = iconTint)
        Text(label, Modifier.weight(1f), style = textStyle, color = textColor)
        Icon(
            Icons.Filled.KeyboardArrowDown,
            null,
            Modifier.size(chevronSize).rotate(if (open) 180f else 0f),
            tint = chevronTint,
        )
    }
}
