package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.collapse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
    val facts: AirportPassportFacts
)

internal fun airportPassportFacts(iata: String, flights: List<SavedFlightOption>, historyComplete: Boolean = true): AirportPassportFacts {
    val code = iata.trim().uppercase()
    if (code.isEmpty()) return AirportPassportFacts()
    val countedFlights = flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
    fun origin(flight: SavedFlightOption) = flight.originIata?.uppercase() ?: flight.routeLabel.substringBefore(' ').uppercase()
    fun destination(flight: SavedFlightOption) = (
        flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" }
            ?: flight.destinationIata
            ?: flight.routeLabel.substringAfterLast(' ')
        ).uppercase()
    fun date(value: String?) = value?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun departureDate(flight: SavedFlightOption) = date(flight.actualDepartureLocal ?: flight.scheduledDepartureLocal)
    fun arrivalDate(flight: SavedFlightOption) = date(flight.actualArrivalLocal ?: flight.scheduledArrivalLocal)
    // Attribute each touch to its own local date, especially on overnight flights.
    val touches = countedFlights.flatMap { flight ->
        listOf(origin(flight) to departureDate(flight), destination(flight) to arrivalDate(flight))
    }.filter { (airport, _) -> airport.isNotBlank() }
    val selectedDates = touches.filter { (airport, _) -> airport == code }.mapNotNull { it.second }
    val firstVisitOn = selectedDates.minOrNull()
    val allFirstDates = touches.groupBy({ it.first }, { it.second })
        .mapValues { (_, dates) -> dates.filterNotNull().minOrNull() }
    val hasUndatedEarlierTouch = touches.any { (airport, day) -> airport != code && day == null }
    val hasFirstDayTie = allFirstDates.any { (airport, day) -> airport != code && day == firstVisitOn }
    val personalOrdinal = if (!historyComplete || firstVisitOn == null || hasUndatedEarlierTouch ||
        touches.any { (airport, day) -> airport == code && day == null } || hasFirstDayTie
    ) null else {
        allFirstDates.values.count { it != null && it < firstVisitOn } + 1
    }
    return AirportPassportFacts(
        counters = null,
        firstVisitOn = firstVisitOn,
        latestVisitOn = selectedDates.maxOrNull(),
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
    score: (@Composable () -> Unit)? = null,
    crownJewel: (@Composable () -> Unit)? = null,
    knowledge: (@Composable () -> Unit)? = null,
    extraDetails: (@Composable () -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("airport-passport")
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
            val hasCompanionCards = score != null || crownJewel != null || knowledge != null
            val wide = airportPassportUsesTwoColumns(maxWidth.value, LocalDensity.current.fontScale, hasCompanionCards)
            Column(Modifier.fillMaxWidth().testTag("airport-passport-content"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (wide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(0.58f).testTag("airport-passport-left"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            AirportPassportHeader(profile, data)
                            AirportPassportVisits(data, onOpenFlights)
                            AirportPassportStrip(profile)
                        }
                        Column(
                            Modifier.weight(0.42f).heightIn(min = 1.dp).testTag("airport-passport-right"),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            score?.invoke()
                            crownJewel?.invoke()
                            knowledge?.invoke()
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth().testTag("airport-passport-left"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AirportPassportHeader(profile, data)
                        AirportPassportVisits(data, onOpenFlights)
                        AirportPassportStrip(profile)
                        score?.invoke()
                        crownJewel?.invoke()
                        knowledge?.invoke()
                    }
                }
                AirportPassportDetails(profile, data?.airport, strings, extraDetails)
            }
        }
    }
}

@Composable
private fun AirportPassportHeader(profile: AirportProfileDto, data: AirportPassportData?) {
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
                    Brush.linearGradient(listOf(accent.copy(alpha = 0.16f), MaterialTheme.colorScheme.surface))
                ).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.12f),
                    modifier = Modifier.testTag("airport-passport-stamp")
                ) {
                    val stamp: @Composable () -> Unit = {
                        Text(
                            airport.iataCode ?: airport.icaoCode ?: airport.sourceIdent ?: "—",
                            codeAction.padding(horizontal = 14.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    // The surrounding app allows text selection. The actionable stamp owns this hold.
                    if (iata == null) stamp() else DisableSelection { stamp() }
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val location = listOfNotNull(airport.cityName, airport.countryName)
                        .filter { it.isNotBlank() && !it.equals(airport.name, ignoreCase = true) }
                        .distinct().joinToString(" · ")
                    if (location.isNotEmpty()) {
                        Text(location, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(airport.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    data?.airport?.let { AirportRarityBadge(it) }
                    val facts = data?.facts
                    if (facts?.firstVisitOn != null && facts.latestVisitOn != null) {
                        Text(
                            strings.text(UiTextAviation.AIRPORT_PASSPORT_DATES, strings.date(facts.firstVisitOn.toString()), strings.date(facts.latestVisitOn.toString())),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("airport-passport-dates")
                        )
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
private fun AirportPassportVisits(data: AirportPassportData?, onOpenFlights: ((SavedFlightFilter) -> Unit)?) {
    val strings = LocalUiStrings.current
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
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("airport-passport-visits")
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviation.AIRPORT_PASSPORT_VISITS), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                visits.forEach { visit ->
                    FilterChip(
                        selected = false,
                        onClick = { visit.filter?.let { filter -> onOpenFlights?.invoke(filter) } },
                        enabled = visit.filter != null && onOpenFlights != null,
                        label = { Text("${visit.label} · ${visit.count}") },
                        modifier = Modifier.testTag("airport-passport-visit-${visit.key}")
                    )
                }
            }
        }
    }
}

@Composable
private fun AirportPassportStrip(profile: AirportProfileDto) {
    val strings = LocalUiStrings.current
    val airport = profile.airport
    val hasClock = remember(airport.timeZoneId) {
        airportLocalTime(Clock.System.now(), airport.timeZoneId) != null
    }
    if (!hasClock && (airport.latitude == null || airport.longitude == null)) return
    val weatherSource = rememberAirportWeatherSource()
    AutoWeatherLine(strings.text(UiTextAviation.FLIGHTD_WEATHER_TITLE), airport.latitude, airport.longitude, weatherSource, strings, "airport-passport-weather") { weather, _ ->
        val weatherLine = airportPassportWeatherLine(weather, strings)
        if (!hasClock && weatherLine == null) return@AutoWeatherLine
        Card(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().testTag("airport-passport-strip")
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(14.dp)) {
                if (weatherLine != null && hasClock &&
                    airportPassportStripInline(maxWidth.value, LocalDensity.current.fontScale)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(weatherLine, Modifier.testTag("airport-passport-weather"))
                        }
                        Column(Modifier.weight(1f)) {
                            AirportLocalTimeLine(airport.geoEntityId, airport.timeZoneId, strings)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (weatherLine != null) Text(weatherLine, Modifier.testTag("airport-passport-weather"))
                        if (hasClock) AirportLocalTimeLine(airport.geoEntityId, airport.timeZoneId, strings)
                    }
                }
            }
        }
    }
}

@Composable
private fun AirportPassportDetails(profile: AirportProfileDto, snapshot: AirportSnapshotEntryDto?, strings: UiStrings, extraDetails: (@Composable () -> Unit)?) {
    var showDetails by remember(profile.airport.geoEntityId) { mutableStateOf(false) }
    val airport = profile.airport
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().testTag("airport-passport-details")
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AirportDisclosure(strings.text(UiTextSightAchievements.DETAILS), "airport-passport-details-toggle", showDetails) {
                showDetails = it
            }
            if (showDetails) {
                Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    snapshot?.let { entry ->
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
                                        Text("FAA · $formula ↗")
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
                    extraDetails?.invoke()
                    airport.timeZoneId?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(
                        localizedAirportLifecycleStatus(strings, airport.lifecycleStatus),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (airport.latitude != null && airport.longitude != null) {
                        Text(
                            strings.text(UiTextEntity.COORDINATES, strings.decimal(airport.latitude!!, 4), strings.decimal(airport.longitude!!, 4)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            strings.text(UiTextAviation.AIRPORT_WEATHER_PRIVACY),
                            modifier = Modifier.testTag("airport-passport-weather-privacy"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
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
internal fun AirportDisclosure(label: String, tag: String, open: Boolean, onChange: (Boolean) -> Unit) {
    TextButton(
        onClick = { onChange(!open) },
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics {
            if (open) collapse { onChange(false); true } else expand { onChange(true); true }
        }
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(if (open) "−" else "+", style = MaterialTheme.typography.titleLarge)
    }
}
