package io.tripventory.compose.overview.marginnote

import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.departureMillis
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import io.tripventory.shared.marginalia.MarginaliaEngine
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

internal object MarginNoteSlotIds {
    const val ON_THIS_DAY = "on-this-day"
    const val SCENARIO = "scenario"
    const val WITHIN_REACH = "within-reach"
    const val AIRPORT_ONLY = "airport-only"
    const val HISTORIC = "historic-airport"
    fun marginalia(factId: String) = "marginalia:$factId"
}

/** Manifest-ordered TV-383 fact ids. TV-406 later inserts place facts into the same pool. */
internal val MARGIN_NOTE_FACT_IDS: List<String> = MarginaliaEngine.SPEC.map { it.first }

/**
 * Stable rotating pool: fact slots with Within Reach, airport-only and historic airports
 * spaced through the list so a day-of-year shift can surface any of them.
 */
internal fun marginNotePoolIds(factIds: List<String> = MARGIN_NOTE_FACT_IDS): List<String> {
    val extras = listOf(MarginNoteSlotIds.WITHIN_REACH, MarginNoteSlotIds.AIRPORT_ONLY, MarginNoteSlotIds.HISTORIC)
    if (factIds.isEmpty()) return extras
    val gap = (factIds.size / extras.size).coerceAtLeast(1)
    val pool = mutableListOf<String>()
    var extraIndex = 0
    factIds.forEachIndexed { index, factId ->
        pool += MarginNoteSlotIds.marginalia(factId)
        if (extraIndex < extras.size && (index + 1) % gap == 0) {
            pool += extras[extraIndex++]
        }
    }
    while (extraIndex < extras.size) pool += extras[extraIndex++]
    return pool
}

internal fun plannedDepartureDate(flight: SavedFlightOption): LocalDate? {
    if (flight.isCoarseHistorical || flight.dateOnly || flight.timePrecision != "EXACT_INSTANT") return null
    val raw = flight.actualDepartureLocal ?: flight.scheduledDepartureLocal ?: return null
    return runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
}

/** Soonest own PLANNED flight whose recorded local day is today through today+60. */
internal fun soonestPlannedFlight(
    flights: List<SavedFlightOption>,
    today: LocalDate,
    horizonDays: Int = 60,
): SavedFlightOption? {
    val last = today.plus(DatePeriod(days = horizonDays))
    return flights.asSequence()
        .filter { it.status == "PLANNED" }
        .mapNotNull { flight -> plannedDepartureDate(flight)?.let { flight to it } }
        .filter { (_, date) -> date >= today && date <= last }
        .mapNotNull { (flight, _) -> departureOrderMillis(flight)?.let { flight to it } }
        .minWithOrNull(compareBy({ it.second }, { it.first.id }))
        ?.first
}

/** Exact saved clocks only; compare instants across zones without using identifiers as time. */
private fun departureOrderMillis(flight: SavedFlightOption): Long? = flight.departureMillis() ?: runCatching {
    val actual = flight.actualDepartureLocal != null
    val local = LocalDateTime.parse(flight.actualDepartureLocal ?: requireNotNull(flight.scheduledDepartureLocal))
    val offset = if (actual) flight.actualDepartureOffset else flight.scheduledDepartureOffset
    if (offset != null) local.toInstant(UtcOffset.parse(offset)).toEpochMilliseconds()
    else local.toInstant(TimeZone.of(if (actual) flight.actualDepartureZone ?: flight.departureZone else flight.departureZone))
        .toEpochMilliseconds()
}.getOrNull()
