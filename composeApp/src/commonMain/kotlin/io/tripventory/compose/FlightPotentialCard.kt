package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightPotentialBriefingDto
import io.tripventory.shared.api.FlightPotentialBriefingValueDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightPotentialSetProgressDto
import io.tripventory.shared.api.FlightPotentialVariantDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class FlightPotentialRowKind { COUNTRY, AIRPORT, SET_PROGRESS }

internal enum class FlightPotentialBriefingRowKind {
    DISTANCE,
    DURATION,
    CLOCK_CHANGE,
    CROSSING,
    DESTINATION_RARITY,
    DESTINATION_PASSENGERS,
    DESTINATION_SPECIAL_APPROACH,
    FIRST_AIRCRAFT_TYPE,
    FIRST_COUNTRY,
    FIRST_AIRPORT,
}

internal data class FlightPotentialBriefingRow(
    val kind: FlightPotentialBriefingRowKind,
    val text: String,
    val rarity: RarityTier? = null,
)

internal data class FlightPotentialAirportChange(
    val airportId: String,
    val iataCode: String?,
    val name: String?,
    val beforeStates: List<String>,
    val afterStates: List<String>,
)

internal data class FlightPotentialSetOutline(
    val systemCode: String?,
    val beforeCollected: Int,
    val afterCollected: Int,
    val total: Int?,
    val state: String,
)

internal data class FlightPotentialRow(
    val kind: FlightPotentialRowKind,
    val gainedCountries: Int = 0,
    val lostCountries: Int = 0,
    val airports: List<FlightPotentialAirportChange> = emptyList(),
    val setProgress: List<FlightPotentialSetOutline> = emptyList(),
)

internal fun flightPotentialRows(variant: FlightPotentialVariantDto): List<FlightPotentialRow> = buildList {
    val gained = variant.countries.count { !it.beforeCounted && it.afterCounted }
    val lost = variant.countries.count { it.beforeCounted && !it.afterCounted }
    if (gained > 0 || lost > 0) add(FlightPotentialRow(FlightPotentialRowKind.COUNTRY, gained, lost))
    if (variant.airports.isNotEmpty()) {
        add(
            FlightPotentialRow(
                kind = FlightPotentialRowKind.AIRPORT,
                airports = variant.airports.map { FlightPotentialAirportChange(it.airportId, it.iataCode, it.name, it.beforeStates, it.afterStates) },
            )
        )
    }
    if (variant.setProgress.isNotEmpty()) {
        add(
            FlightPotentialRow(
                kind = FlightPotentialRowKind.SET_PROGRESS,
                setProgress = variant.setProgress.map(::setOutline),
            )
        )
    }
}

/** A cached planned row can already be completed on the server. Wait for the authoritative history. */
internal fun shouldLoadFlightPotential(status: String, availability: FlightHistoryAvailability): Boolean =
    status == "PLANNED" && availability == FlightHistoryAvailability.READY

internal fun canUseBriefingFallback(error: Throwable?): Boolean =
    error != null && isRetryableForOffline(error)

internal fun isCurrentFlightPotential(
    response: FlightPotentialDto,
    flightId: String,
    rowVersion: Long,
): Boolean = response.flightId == flightId && response.version == rowVersion

private fun setOutline(progress: FlightPotentialSetProgressDto) = FlightPotentialSetOutline(
    systemCode = progress.systemCode,
    beforeCollected = progress.beforeCollected,
    afterCollected = progress.afterCollected,
    total = progress.total,
    state = progress.state,
)

internal fun flightPotentialBriefingRows(
    briefing: FlightPotentialBriefingDto,
    strings: UiStrings,
    selectedAircraftTypeCode: String?,
): List<FlightPotentialBriefingRow> = buildList {
    add(briefingRow(FlightPotentialBriefingRowKind.DISTANCE, briefingText(briefing.distanceKilometers, strings, UiTextAviation.FLIGHTD_BRIEFING_DISTANCE_LABEL) {
        val distance = strings.decimal(briefing.distanceKilometers.value ?: 0.0, decimals = 0)
        val share = briefing.distanceEarthSharePercent.value?.takeIf { briefing.distanceEarthSharePercent.state == "KNOWN" }
        if (share != null) strings.text(UiTextAviation.FLIGHTD_BRIEFING_DISTANCE, distance, strings.decimal(share))
        else strings.text(UiTextAviation.FLIGHTD_BRIEFING_DISTANCE_ONLY, distance)
    }))
    add(briefingRow(FlightPotentialBriefingRowKind.DURATION, briefingText(briefing.scheduledDurationMinutes, strings, UiTextAviation.FLIGHTD_BRIEFING_DURATION_LABEL) {
        strings.text(UiTextAviation.FLIGHTD_BRIEFING_DURATION, durationLabel(briefing.scheduledDurationMinutes.value ?: 0, strings))
    }))
    add(briefingRow(FlightPotentialBriefingRowKind.CLOCK_CHANGE, clockChangeText(briefing.clockChangeMinutes, strings)))
    add(briefingRow(FlightPotentialBriefingRowKind.CROSSING, crossingText(briefing, strings)))
    val rarity = briefing.destinationRarityTier.value?.takeIf { briefing.destinationRarityTier.state == "KNOWN" }
        ?.let { code -> RarityTier.entries.firstOrNull { entry -> entry.name == code } }
    add(FlightPotentialBriefingRow(
        FlightPotentialBriefingRowKind.DESTINATION_RARITY,
        if (rarity != null) strings.text(UiTextAviation.FLIGHTD_BRIEFING_RARITY_LABEL)
        else unknownBriefing(UiTextAviation.FLIGHTD_BRIEFING_RARITY_LABEL, strings),
        rarity,
    ))
    when (briefing.destinationAnnualPassengers.state) {
        "KNOWN" -> add(briefingRow(FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS, strings.text(
            UiTextAviation.FLIGHTD_BRIEFING_PASSENGERS,
            briefing.destinationAnnualPassengers.value?.let(strings::integer)
                ?: strings.text(UiTextAviation.FLIGHTD_BRIEFING_UNKNOWN),
        )))
        "UNKNOWN" -> add(briefingRow(
            FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS,
            strings.text(UiTextAviation.FLIGHTD_BRIEFING_PASSENGERS, strings.text(UiTextAviation.FLIGHTD_BRIEFING_UNKNOWN)),
        ))
    }
    when (briefing.destinationSpecialApproach.state) {
        "KNOWN" -> if (!briefing.destinationSpecialApproach.value.isNullOrBlank()) {
            add(briefingRow(FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH, specialApproachText(
                briefing.destinationSpecialApproach.value.orEmpty(),
                strings,
            )))
        }
        "UNKNOWN" -> add(briefingRow(
            FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH,
            unknownBriefing(UiTextAviation.FLIGHTD_BRIEFING_APPROACH_LABEL, strings),
        ))
    }
    val selectedAircraft = selectedAircraftTypeCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
    add(briefingRow(FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE, if (selectedAircraft == null) {
        strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRCRAFT_UNKNOWN)
    } else {
        booleanBriefingText(
            briefing.firstAircraftType,
            strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRCRAFT, selectedAircraft),
            strings,
        )
    }))
    add(briefingRow(FlightPotentialBriefingRowKind.FIRST_COUNTRY, booleanBriefingText(
        briefing.firstCountry,
        strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_COUNTRY),
        strings,
    )))
    add(briefingRow(FlightPotentialBriefingRowKind.FIRST_AIRPORT, booleanBriefingText(
        briefing.firstAirport,
        strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRPORT),
        strings,
    )))
}

private fun briefingRow(kind: FlightPotentialBriefingRowKind, text: String) =
    FlightPotentialBriefingRow(kind, text)

private fun <T> briefingText(
    value: FlightPotentialBriefingValueDto<T>,
    strings: UiStrings,
    labelKey: String,
    knownText: () -> String,
): String = if (value.state == "KNOWN" && value.value != null) knownText() else unknownBriefing(labelKey, strings)

private fun unknownBriefing(labelKey: String, strings: UiStrings): String =
    strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_UNKNOWN, strings.text(labelKey))

private fun clockChangeText(value: FlightPotentialBriefingValueDto<Long>, strings: UiStrings): String {
    val minutes = value.value
    return when {
        value.state == "NOT_APPLICABLE" -> strings.text(UiTextAviation.FLIGHTD_BRIEFING_CLOCK_NONE)
        value.state != "KNOWN" || minutes == null -> unknownBriefing(UiTextAviation.FLIGHTD_BRIEFING_CLOCK_LABEL, strings)
        minutes == 0L -> strings.text(UiTextAviation.FLIGHTD_BRIEFING_CLOCK_NONE)
        minutes > 0 -> strings.text(UiTextAviation.FLIGHTD_BRIEFING_CLOCK_AHEAD, durationLabel(minutes, strings))
        else -> strings.text(UiTextAviation.FLIGHTD_BRIEFING_CLOCK_BEHIND, durationLabel(kotlin.math.abs(minutes), strings))
    }
}

private fun crossingText(briefing: FlightPotentialBriefingDto, strings: UiStrings): String {
    if (briefing.crossesEquator.state != "KNOWN" || briefing.crossesDateLine.state != "KNOWN") {
        return unknownBriefing(UiTextAviation.FLIGHTD_BRIEFING_CROSSING_LABEL, strings)
    }
    val crossings = buildList {
        if (briefing.crossesEquator.value == true) add(strings.text(UiTextAviation.FLIGHTD_BRIEFING_EQUATOR))
        if (briefing.crossesDateLine.value == true) add(strings.text(UiTextAviation.FLIGHTD_BRIEFING_DATE_LINE))
    }
    return if (crossings.isEmpty()) {
        strings.text(UiTextAviation.FLIGHTD_BRIEFING_NO_CROSSING)
    } else {
        crossings.joinToString(" · ")
    }
}

private fun specialApproachText(code: String, strings: UiStrings): String {
    val key = when (code) {
        "RUNWAY_CROSSES_ROAD" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_RUNWAY_CROSSES_ROAD
        "BEACH_APPROACH" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_BEACH
        "SHORTEST_COMMERCIAL_RUNWAY" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_SHORTEST_RUNWAY
        "STEEP_MOUNTAIN_STRIP" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_STEEP_MOUNTAIN_STRIP
        "NARROW_VALLEY_APPROACH" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_NARROW_VALLEY
        "ALTIPORT" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_ALTIPORT
        "TIDAL_BEACH_RUNWAY" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_TIDAL_BEACH
        "ELEVATED_RUNWAY_ON_PILLARS" -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_ELEVATED_RUNWAY
        else -> return unknownBriefing(UiTextAviation.FLIGHTD_BRIEFING_APPROACH_LABEL, strings)
    }
    return strings.text(key)
}

private fun booleanBriefingText(
    value: FlightPotentialBriefingValueDto<Boolean>,
    label: String,
    strings: UiStrings,
): String = when (value.state) {
    "KNOWN" -> strings.text(
        if (value.value == true) UiTextAviation.FLIGHTD_BRIEFING_FIRST_YES else UiTextAviation.FLIGHTD_BRIEFING_FIRST_NO,
        label,
    )
    "CONDITIONAL" -> strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_CONDITIONAL, label)
    else -> strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_UNKNOWN, label)
}

private fun durationLabel(minutes: Long, strings: UiStrings): String = when {
    minutes < 60 -> strings.text(UiTextWorld.OVERVIEW_STATS_DURATION_M, strings.integer(minutes))
    else -> strings.text(
        UiTextWorld.OVERVIEW_STATS_DURATION_HM,
        strings.integer(minutes / 60),
        strings.integer(minutes % 60),
    )
}

internal fun flightBriefingLoadedAtText(briefing: FlightPotentialBriefingDto, strings: UiStrings): String =
    strings.text(
        UiTextAviation.FLIGHTD_BRIEFING_LOADED_AT,
        strings.dateTime(briefing.loadedAt.substringBefore('Z')),
    )

@Composable
internal fun FlightPotentialCard(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto>,
    readCache: OfflineReadCache? = null,
    canReadBriefing: () -> Boolean = { true },
) {
    if (flight.status != "PLANNED") return
    var potential by remember(readCache, flight.id, flight.rowVersion) { mutableStateOf<FlightPotentialDto?>(null) }
    var unavailable by remember(readCache, api, flight.id, flight.rowVersion) { mutableStateOf(false) }
    var stale by remember(readCache, api, flight.id, flight.rowVersion) { mutableStateOf(false) }
    var loading by remember(readCache, api, flight.id, flight.rowVersion) { mutableStateOf(true) }
    var reload by remember(readCache, api, flight.id, flight.rowVersion) { mutableStateOf(0) }

    var cached by remember(readCache, flight.id, flight.rowVersion) { mutableStateOf(cachedFlightBriefing(readCache, flight)) }
    LaunchedEffect(readCache, flight.id, flight.rowVersion, api, reload) {
        loading = true
        potential = null
        unavailable = false
        stale = false
        val result = cancellableRunCatching { api.flightPotential(flight.id) }
        currentCoroutineContext().ensureActive()
        if (!canReadBriefing()) {
            cached = null
            return@LaunchedEffect
        }
        val response = result.getOrNull()
        if (response != null && isCurrentFlightPotential(response, flight.id, flight.rowVersion)) {
            persistFlightBriefing(readCache, flight, response)
            currentCoroutineContext().ensureActive()
            if (!canReadBriefing()) {
                readCache?.let { forgetFlightBriefing(it, flight.id) }
                cached = null
                return@LaunchedEffect
            }
            potential = response
            cached = response.briefing
        } else {
            if (response != null || !canUseBriefingFallback(result.exceptionOrNull())) {
                readCache?.let { forgetFlightBriefing(it, flight.id) }
                cached = null
            }
            unavailable = result.getOrNull() == null
            stale = response != null
        }
        loading = false
    }

    val missingAirportIds = remember(potential) {
        potential?.variants.orEmpty().flatMap { it.airports }
            .filter { it.iataCode.isNullOrBlank() || it.name.isNullOrBlank() }
            .map { it.airportId }.toSet()
    }
    // Older servers omit optional labels. Only fall back to the already-loaded local snapshot,
    // resolving all missing identities together; never request individual airports.
    val fallbackAirports = remember(missingAirportIds, airports) {
        if (missingAirportIds.isEmpty()) emptyMap() else airports.values.asSequence()
            .filter { it.geoEntityId in missingAirportIds }.associateBy { it.geoEntityId }
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("flight-potential")
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                strings.text(UiTextAviation.FLIGHTD_POTENTIAL_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("flight-potential-heading").semantics { heading() }
            )
            Text(
                strings.text(UiTextAviation.FLIGHTD_POTENTIAL_NOTE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            potential?.briefing?.let { briefing ->
                FlightBriefingContent(briefing, strings, flight.aircraftTypeCode)
            }
            when {
                loading -> LoadingState(tag = "flight-potential-loading")
                unavailable -> {
                    cached?.let { FlightBriefingContent(it, strings, flight.aircraftTypeCode, isCached = true) }
                    RetryState(
                        error = UserFacingError(strings.text(UiTextAviation.FLIGHTD_POTENTIAL_UNAVAILABLE)),
                        onRetry = { reload++ },
                        tag = "flight-potential-unavailable",
                        actionTag = "flight-potential-retry"
                    )
                }
                stale -> RetryState(
                    error = UserFacingError(strings.text(UiTextAviation.FLIGHTD_POTENTIAL_STALE)),
                    onRetry = { reload++ },
                    tag = "flight-potential-stale",
                    actionTag = "flight-potential-retry"
                )
                else -> {
                    val rows = potential?.variants.orEmpty().flatMap(::flightPotentialRows)
                    if (rows.isEmpty()) {
                        Text(
                            strings.text(UiTextAviation.FLIGHTD_POTENTIAL_NONE),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("flight-potential-none")
                        )
                    } else {
                        potential?.variants?.forEachIndexed { variantIndex, variant ->
                            if (variantIndex > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                assumptionText(variant.assumption, strings),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("flight-potential-assumption-${variant.assumption.lowercase()}")
                            )
                            flightPotentialRows(variant).forEach { row ->
                                FlightPotentialRowView(row, strings, fallbackAirports)
                            }
                        }
                    }
                    if (potential?.variants.orEmpty().any { it.truncated }) {
                        ScreenStateNotice(
                            strings.text(UiTextAviation.FLIGHTD_POTENTIAL_TRUNCATED),
                            modifier = Modifier.testTag("flight-potential-truncated")
                        )
                    }
                }
            }
        }
    }
}

/** Offline history exposes only the last briefing; speculative scenario totals are never replayed. */
@Composable
internal fun CachedFlightBriefingCard(flight: SavedFlightOption, cache: OfflineReadCache?, strings: UiStrings) {
    val briefing = remember(cache, flight.id, flight.rowVersion, flight.status) {
        cachedFlightBriefing(cache, flight)
    } ?: return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("flight-potential-cached"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextAviation.FLIGHTD_POTENTIAL_TITLE), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            FlightBriefingContent(briefing, strings, flight.aircraftTypeCode, isCached = true)
        }
    }
}

/** Display values independently of labels; never manufacture a numeric zero for missing data. */
internal data class FlightBriefingMetric(val label: String, val value: String, val detail: String? = null)

internal fun flightBriefingMetrics(briefing: FlightPotentialBriefingDto, strings: UiStrings): List<FlightBriefingMetric> {
    val unknown = strings.text(UiTextAviation.FLIGHTD_BRIEFING_UNKNOWN)
    val distance = briefing.distanceKilometers.value?.takeIf { briefing.distanceKilometers.state == "KNOWN" }
    val share = briefing.distanceEarthSharePercent.value?.takeIf {
        distance != null && briefing.distanceEarthSharePercent.state == "KNOWN"
    }
    val duration = briefing.scheduledDurationMinutes.value?.takeIf { briefing.scheduledDurationMinutes.state == "KNOWN" }
    return listOf(
        FlightBriefingMetric(
            strings.text(UiTextAviation.FLIGHTD_BRIEFING_DISTANCE_LABEL),
            distance?.let { "${strings.decimal(it, decimals = 0)} km" } ?: unknown,
            share?.let { strings.text(UiTextAviation.FLIGHTD_BRIEFING_EARTH_SHARE, strings.decimal(it)) },
        ),
        FlightBriefingMetric(
            strings.text(UiTextAviation.FLIGHTD_BRIEFING_DURATION_LABEL),
            duration?.let { durationLabel(it, strings) } ?: unknown,
        ),
    )
}

@Composable
private fun FlightBriefingContent(briefing: FlightPotentialBriefingDto, strings: UiStrings, aircraft: String?, isCached: Boolean = false) {
    if (isCached) ScreenStateNotice(strings.text(UiTextAviation.FLIGHTD_BRIEFING_CACHED), modifier = Modifier.testTag("flight-briefing-cached-notice"))
    val metrics = flightBriefingMetrics(briefing, strings)
    val rows = flightPotentialBriefingRows(briefing, strings, aircraft)
    val destination = rows.filter { it.kind in setOf(
        FlightPotentialBriefingRowKind.DESTINATION_RARITY,
        FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS,
        FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH,
    ) }
    val milestones = rows.filter { it.kind in setOf(
        FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE,
        FlightPotentialBriefingRowKind.FIRST_COUNTRY,
        FlightPotentialBriefingRowKind.FIRST_AIRPORT,
    ) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inline = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 268f
        if (inline) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlightBriefingMetricTile(metrics[0], "distance", Modifier.weight(1f).fillMaxHeight())
                FlightBriefingMetricTile(metrics[1], "duration", Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlightBriefingMetricTile(metrics[0], "distance", Modifier.fillMaxWidth())
                FlightBriefingMetricTile(metrics[1], "duration", Modifier.fillMaxWidth())
            }
        }
    }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        rows.filter { it.kind == FlightPotentialBriefingRowKind.CLOCK_CHANGE || it.kind == FlightPotentialBriefingRowKind.CROSSING }
            .forEach { FlightBriefingFact(it) }
    }
    FlightBriefingFactGroup(strings.text(UiTextAviation.FLIGHTD_BRIEFING_DESTINATION_SECTION), destination, briefing, aircraft, strings)
    FlightBriefingFactGroup(strings.text(UiTextAviation.FLIGHTD_BRIEFING_MILESTONES_SECTION), milestones, briefing, aircraft, strings)
    Text(
        flightBriefingLoadedAtText(briefing, strings),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("flight-briefing-loaded-at")
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun FlightBriefingMetricTile(metric: FlightBriefingMetric, tag: String, modifier: Modifier) {
    Surface(
        modifier = modifier.testTag("flight-briefing-$tag"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(metric.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(metric.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            metric.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun FlightBriefingFactGroup(
    title: String, rows: List<FlightPotentialBriefingRow>, briefing: FlightPotentialBriefingDto,
    aircraft: String?, strings: UiStrings,
) {
    if (rows.isEmpty()) return
    val known = rows.filter { briefingUnavailableLabel(it, briefing, aircraft, strings) == null }
    val missing = rows.mapNotNull { briefingUnavailableLabel(it, briefing, aircraft, strings) }

    @Composable
    fun Facts(modifier: Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            known.forEach { row ->
                FlightBriefingFact(row, emphasized = isConfirmedFirst(row.kind, briefing, aircraft))
            }
            if (missing.isNotEmpty()) Text(
                strings.text(UiTextAviation.FLIGHTD_BRIEFING_MISSING, missing.joinToString(" · ")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Give actual insights a card; a section containing only unavailable data stays compact.
    if (known.isEmpty()) {
        Facts(Modifier.fillMaxWidth().padding(horizontal = 4.dp))
    } else {
        Surface(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Facts(Modifier.padding(12.dp))
        }
    }
}

/** Group explicitly unknown fields without turning an unknown into a negative or silently dropping it. */
internal fun briefingUnavailableLabel(
    row: FlightPotentialBriefingRow, briefing: FlightPotentialBriefingDto, aircraft: String?, strings: UiStrings,
): String? {
    fun missing(value: FlightPotentialBriefingValueDto<*>) =
        value.state == "UNKNOWN" || (value.state == "KNOWN" && value.value == null)
    if (row.kind == FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE) {
        val code = aircraft?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
        if (code != null && missing(briefing.firstAircraftType)) {
            return strings.text(UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRCRAFT, code)
        }
    }
    val key = when (row.kind) {
        FlightPotentialBriefingRowKind.DESTINATION_RARITY -> UiTextAviation.FLIGHTD_BRIEFING_RARITY_LABEL.takeIf { row.rarity == null }
        FlightPotentialBriefingRowKind.DESTINATION_PASSENGERS -> UiTextAviation.FLIGHTD_BRIEFING_PASSENGER_LABEL.takeIf { missing(briefing.destinationAnnualPassengers) }
        FlightPotentialBriefingRowKind.DESTINATION_SPECIAL_APPROACH -> UiTextAviation.FLIGHTD_BRIEFING_APPROACH_LABEL.takeIf { missing(briefing.destinationSpecialApproach) }
        FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE -> UiTextAviation.FLIGHTD_BRIEFING_AIRCRAFT_LABEL.takeIf { aircraft.isNullOrBlank() }
        FlightPotentialBriefingRowKind.FIRST_COUNTRY -> UiTextAviation.FLIGHTD_BRIEFING_FIRST_COUNTRY.takeIf { missing(briefing.firstCountry) }
        FlightPotentialBriefingRowKind.FIRST_AIRPORT -> UiTextAviation.FLIGHTD_BRIEFING_FIRST_AIRPORT.takeIf { missing(briefing.firstAirport) }
        else -> null
    }
    return key?.let { strings.text(it) }
}

/** Only authoritative positive firsts get emphasis; conditional/unknown never look earned. */
internal fun isConfirmedFirst(kind: FlightPotentialBriefingRowKind, briefing: FlightPotentialBriefingDto, aircraft: String?): Boolean {
    val value = when (kind) {
        FlightPotentialBriefingRowKind.FIRST_AIRCRAFT_TYPE -> briefing.firstAircraftType.takeIf { !aircraft.isNullOrBlank() }
        FlightPotentialBriefingRowKind.FIRST_COUNTRY -> briefing.firstCountry
        FlightPotentialBriefingRowKind.FIRST_AIRPORT -> briefing.firstAirport
        else -> null
    }
    return value?.state == "KNOWN" && value.value == true
}

@Composable
private fun FlightBriefingFact(row: FlightPotentialBriefingRow, emphasized: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag("flight-briefing-${row.kind.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            color = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        row.rarity?.let { RarityBadge(it) }
    }
}

@Composable
private fun FlightPotentialRowView(
    row: FlightPotentialRow,
    strings: UiStrings,
    fallbackAirports: Map<String, AirportSnapshotEntryDto>,
) {
    val tag = when (row.kind) {
        FlightPotentialRowKind.COUNTRY -> "country"
        FlightPotentialRowKind.AIRPORT -> "airport"
        FlightPotentialRowKind.SET_PROGRESS -> "set-progress"
    }
    Column(
        Modifier.fillMaxWidth().testTag("flight-potential-row-$tag"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            rowTitle(row.kind, strings),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        when (row.kind) {
            FlightPotentialRowKind.COUNTRY -> {
                if (row.gainedCountries > 0) {
                    Text(
                        strings.text(UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_NEW, strings.integer(row.gainedCountries.toLong())),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (row.lostCountries > 0) {
                    Text(
                        strings.text(UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_LOSE, strings.integer(row.lostCountries.toLong())),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            FlightPotentialRowKind.AIRPORT -> row.airports.forEach { change ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            flightPotentialAirportLabel(change, fallbackAirports[change.airportId], strings),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            strings.text(
                                UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_LINE,
                                airportStates(change.beforeStates, strings),
                                airportStates(change.afterStates, strings),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            FlightPotentialRowKind.SET_PROGRESS -> row.setProgress.forEach { outline ->
                val name = outline.systemCode ?: strings.text(UiTextAviation.FLIGHTD_POTENTIAL_SET_UNNAMED)
                val text = when {
                    outline.state == "UNAVAILABLE" -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_SET_UNAVAILABLE, name)
                    outline.total != null -> strings.text(
                        UiTextAviation.FLIGHTD_POTENTIAL_SET_LINE,
                        name,
                        strings.integer(outline.beforeCollected.toLong()),
                        strings.integer(outline.afterCollected.toLong()),
                        strings.integer(outline.total.toLong())
                    )
                    else -> strings.text(
                        UiTextAviation.FLIGHTD_POTENTIAL_SET_LINE_UNKNOWN_TOTAL,
                        name,
                        strings.integer(outline.beforeCollected.toLong()),
                        strings.integer(outline.afterCollected.toLong())
                    )
                }
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun rowTitle(kind: FlightPotentialRowKind, strings: UiStrings) = when (kind) {
    FlightPotentialRowKind.COUNTRY -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_TITLE)
    FlightPotentialRowKind.AIRPORT -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_TITLE)
    FlightPotentialRowKind.SET_PROGRESS -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_SET_TITLE)
}

private fun assumptionText(assumption: String, strings: UiStrings) = when (assumption) {
    "CALCULATED" -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_CALCULATED)
    "TRANSIT_ASSUMED" -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_TRANSIT)
    "STAY_ASSUMED" -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_STAY)
    "RECORDED_OVERRIDE" -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_OVERRIDE)
    else -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_UNAVAILABLE)
}

internal fun flightPotentialAirportLabel(
    change: FlightPotentialAirportChange,
    fallback: AirportSnapshotEntryDto?,
    strings: UiStrings,
): String {
    val exactFallback = fallback?.takeIf { it.geoEntityId == change.airportId }
    val code = change.iataCode?.takeIf { it.isNotBlank() } ?: exactFallback?.iataCode
    val name = change.name?.takeIf { it.isNotBlank() } ?: exactFallback?.name
    return listOfNotNull(code, name?.takeUnless { it.equals(code, ignoreCase = true) })
        .joinToString(" · ").ifEmpty { strings.text(UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_UNKNOWN) }
}

internal fun airportStates(states: List<String>, strings: UiStrings): String =
    if (states.isEmpty()) strings.text(UiTextAviation.FLIGHTD_POTENTIAL_STATE_NOT_RECORDED)
    else states.joinToString(" / ") { state ->
        when (state) {
            "FLOWN_GATEWAY" -> strings.text(UiTextAviation.AIRPORT_COLLECTOR_GATEWAY)
            "FLOWN_TRANSIT" -> strings.text(UiTextAviation.AIRPORT_COLLECTOR_TRANSIT)
            "GROUND_VISITED" -> strings.text(UiTextAviation.AIRPORT_COLLECTOR_GROUND)
            else -> strings.text(UiTextAviation.FLIGHTD_POTENTIAL_UNAVAILABLE)
        }
    }
