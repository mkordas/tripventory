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
 * Map keys for exactly the loaded contact ids (partial coverage is labelled in the UI).
 * Territories without a drawable map key are simply absent, never guessed.
 */
internal fun airportContactMapKeys(loaded: List<AirportContactCountryDto>, countries: List<CountryItemDto>): Set<String> {
    val keyById = countries.associate { it.geoEntityId to it.mapKey }
    return loaded.mapNotNull { keyById[it.unitId] }.toSet()
}

/** True when some loaded contacts cannot be marked (no map key) or more pages remain: coverage is partial. */
internal fun airportContactCoveragePartial(state: AirportContactState, marked: Set<String>): Boolean =
    state.hasMore || marked.size < state.loaded.size

/** Accent for the session-only map marks and their legend swatch; distinct from visited green and selection orange. */
internal fun airportContactMarkColor(dark: Boolean): Color = if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
