package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightPotentialSetProgressDto
import io.tripventory.shared.api.FlightPotentialVariantDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class FlightPotentialRowKind { COUNTRY, AIRPORT, SET_PROGRESS }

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

@Composable
internal fun FlightPotentialCard(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto>,
) {
    if (flight.status != "PLANNED") return
    var potential by remember(flight.id, flight.rowVersion) { mutableStateOf<FlightPotentialDto?>(null) }
    var unavailable by remember(flight.id, flight.rowVersion) { mutableStateOf(false) }
    var stale by remember(flight.id, flight.rowVersion) { mutableStateOf(false) }
    var loading by remember(flight.id, flight.rowVersion) { mutableStateOf(true) }
    var reload by remember(flight.id, flight.rowVersion) { mutableStateOf(0) }

    LaunchedEffect(flight.id, flight.rowVersion, api, reload) {
        loading = true
        unavailable = false
        stale = false
        val result = cancellableRunCatching { api.flightPotential(flight.id) }
        currentCoroutineContext().ensureActive()
        val response = result.getOrNull()
        if (response != null && isCurrentFlightPotential(response, flight.id, flight.rowVersion)) {
            potential = response
        } else {
            potential = null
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
                modifier = Modifier.semantics { heading() }
            )
            Text(
                strings.text(UiTextAviation.FLIGHTD_POTENTIAL_NOTE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when {
                loading -> LoadingState(tag = "flight-potential-loading")
                unavailable -> RetryState(
                    error = UserFacingError(strings.text(UiTextAviation.FLIGHTD_POTENTIAL_UNAVAILABLE)),
                    onRetry = { reload++ },
                    tag = "flight-potential-unavailable",
                    actionTag = "flight-potential-retry"
                )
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
