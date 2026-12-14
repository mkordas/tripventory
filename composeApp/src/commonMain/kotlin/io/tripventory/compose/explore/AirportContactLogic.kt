package io.tripventory.compose.explore

import androidx.compose.ui.graphics.Color
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAirportContacts
import io.tripventory.shared.api.AirportContactAirportDto
import io.tripventory.shared.api.AirportContactCountryDto
import io.tripventory.shared.api.AirportContactPageDto
import io.tripventory.shared.api.CountryItemDto

internal const val AIRPORT_CONTACT_PAGE_SIZE = 10

/** Session-only view of the airport-contact read (TV-341); never persisted and never feeds counters. */
internal data class AirportContactState(
    val loaded: List<AirportContactCountryDto> = emptyList(),
    val unresolvedContacts: Int = 0,
    val totalCount: Int = 0,
    val nextPage: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
) {
    /** Empty and settled: the shelf hides itself. A failure or a loading read never hides or shows zero. */
    val hidden: Boolean get() = !loading && !failed && loaded.isEmpty() && unresolvedContacts == 0
    val hasMore: Boolean get() = loaded.size < totalCount

    fun withPage(page: AirportContactPageDto): AirportContactState {
        val merged = (loaded + page.items).distinctBy { it.unitId }
        return AirportContactState(merged, page.unresolved.contacts, page.totalCount, page.page + 1, loading = false, failed = false)
    }

    fun failedKeepingRows(): AirportContactState = copy(loading = false, failed = true)
}

/** Departure-only contacts are not a landing; labelled separately so the shelf never claims "arrived". */
internal fun AirportContactCountryDto.summaryParts(strings: UiStrings): List<String> = buildList {
    if (departures > 0) add(strings.text(UiTextAirportContacts.DEPARTURES, departures))
    if (transitLandings > 0) add(strings.text(UiTextAirportContacts.TRANSIT, transitLandings))
    if (stayLandings > 0) add(strings.text(UiTextAirportContacts.STAY, stayLandings))
}

internal fun AirportContactAirportDto.label(strings: UiStrings): String =
    "$iata · " + listOfNotNull(
        departures.takeIf { it > 0 }?.let { strings.text(UiTextAirportContacts.DEPARTURES, it) },
        transitLandings.takeIf { it > 0 }?.let { strings.text(UiTextAirportContacts.TRANSIT, it) },
        stayLandings.takeIf { it > 0 }?.let { strings.text(UiTextAirportContacts.STAY, it) },
    ).joinToString(" · ")

/**
 * Map keys for exactly the loaded contact ids (a tile without a mark simply has no drawable territory).
 * Territories without a drawable map key are simply absent, never guessed.
 */
internal fun airportContactMapKeys(loaded: List<AirportContactCountryDto>, countries: List<CountryItemDto>): Set<String> {
    val keyById = countries.associate { it.geoEntityId to it.mapKey }
    return loaded.mapNotNull { keyById[it.unitId] }.toSet()
}

/** One day, or "first – latest" for a span; the separator is language neutral so no sentence is needed. */
internal fun AirportContactCountryDto.dateLabel(strings: UiStrings): String =
    if (earliestOn == latestOn) strings.date(earliestOn)
    else strings.text(UiTextAirportContacts.DATES, strings.date(earliestOn), strings.date(latestOn))

/** Accent for the session-only map marks and the matching tile ring; distinct from visited green and selection orange. */
internal fun airportContactMarkColor(dark: Boolean): Color = if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
