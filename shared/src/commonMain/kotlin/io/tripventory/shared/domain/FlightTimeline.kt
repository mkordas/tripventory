package io.tripventory.shared.domain

import io.tripventory.shared.api.FlightTimelineEntryDto
import io.tripventory.shared.api.FlightTimelinePageDto

data class FlightTimelineFilter(
    val year: Int? = null,
    val airline: String? = null,
    val airport: String? = null,
    val status: FlightLifecycleStatus? = null,
    val timeZoneId: String = "UTC"
) {
    val hasActiveFilters: Boolean
        get() = year != null || !airline.isNullOrBlank() || !airport.isNullOrBlank() || status != null

    fun normalized(): FlightTimelineFilter = copy(
        airline = airline?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
        airport = airport?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
        timeZoneId = timeZoneId.trim().ifEmpty { "UTC" }
    )
}

data class FlightTimelineDateGroup(
    val dateIso: String,
    val flights: List<FlightTimelineEntryDto>
)

object FlightTimelineGrouper {
    /**
     * Groups chronologically ordered flight segments by their effective local departure date
     * (`YYYY-MM-DD`) without inventing parent Trip containers. Preserves incoming order.
     */
    fun groupByEffectiveDepartureDate(items: List<FlightTimelineEntryDto>): List<FlightTimelineDateGroup> {
        if (items.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<FlightTimelineEntryDto>>()
        for (item in items) {
            val dateKey = item.effectiveDepartureDateLocal.takeIf { it.length >= 10 }?.take(10)
                ?: (item.actualDeparture ?: item.scheduledDeparture).localDateTime.take(10)
            grouped.getOrPut(dateKey) { mutableListOf() }.add(item)
        }
        return grouped.entries.map { (dateIso, flights) ->
            FlightTimelineDateGroup(dateIso = dateIso, flights = flights)
        }
    }

    /**
     * Merges a newly loaded page into existing items while deduplicating by [FlightTimelineEntryDto.id]
     * so overlapping page boundaries after concurrent additions never render duplicate flight rows.
     */
    fun mergePages(
        existing: List<FlightTimelineEntryDto>,
        incoming: List<FlightTimelineEntryDto>
    ): List<FlightTimelineEntryDto> {
        if (existing.isEmpty()) return incoming
        if (incoming.isEmpty()) return existing
        val seen = HashSet<String>(existing.size + incoming.size)
        val merged = ArrayList<FlightTimelineEntryDto>(existing.size + incoming.size)
        for (item in existing) {
            if (seen.add(item.id)) merged.add(item)
        }
        for (item in incoming) {
            if (seen.add(item.id)) merged.add(item)
        }
        return merged
    }
}

data class FlightTimelineUiState(
    val filter: FlightTimelineFilter = FlightTimelineFilter(),
    val items: List<FlightTimelineEntryDto> = emptyList(),
    val groups: List<FlightTimelineDateGroup> = emptyList(),
    val page: Int = 0,
    val pageSize: Int = DEFAULT_PAGE_SIZE,
    val totalCount: Long = 0,
    val hasNext: Boolean = false,
    val availableYears: List<Int> = emptyList(),
    val availableAirlines: List<String> = emptyList(),
    val availableAirports: List<String> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val errorMessage: String? = null
) {
    companion object {
        const val DEFAULT_PAGE_SIZE = 10
    }
}

sealed interface FlightTimelineEvent {
    data object LoadStarted : FlightTimelineEvent
    data object LoadMoreStarted : FlightTimelineEvent
    data class PageLoaded(val page: FlightTimelinePageDto, val append: Boolean) : FlightTimelineEvent
    data class LoadFailed(val message: String, val append: Boolean) : FlightTimelineEvent
    data class FilterChanged(val filter: FlightTimelineFilter) : FlightTimelineEvent
    data object FiltersCleared : FlightTimelineEvent
    data object AccountReset : FlightTimelineEvent
}

object FlightTimelineReducer {
    fun reduce(state: FlightTimelineUiState, event: FlightTimelineEvent): FlightTimelineUiState = when (event) {
        FlightTimelineEvent.LoadStarted -> state.copy(
            loading = true,
            loadingMore = false,
            errorMessage = null
        )
        FlightTimelineEvent.LoadMoreStarted -> state.copy(
            loadingMore = true,
            errorMessage = null
        )
        is FlightTimelineEvent.PageLoaded -> {
            val updatedItems = if (event.append) {
                FlightTimelineGrouper.mergePages(state.items, event.page.items)
            } else {
                event.page.items
            }
            state.copy(
                items = updatedItems,
                groups = FlightTimelineGrouper.groupByEffectiveDepartureDate(updatedItems),
                page = event.page.page,
                pageSize = event.page.pageSize,
                totalCount = event.page.totalCount,
                hasNext = event.page.hasNext,
                availableYears = event.page.availableYears,
                availableAirlines = event.page.availableAirlines,
                availableAirports = event.page.availableAirports,
                loading = false,
                loadingMore = false,
                errorMessage = null
            )
        }
        is FlightTimelineEvent.LoadFailed -> state.copy(
            loading = false,
            loadingMore = false,
            errorMessage = event.message
        )
        is FlightTimelineEvent.FilterChanged -> state.copy(
            filter = event.filter.normalized(),
            page = 0,
            errorMessage = null
        )
        FlightTimelineEvent.FiltersCleared -> state.copy(
            filter = FlightTimelineFilter(timeZoneId = state.filter.timeZoneId),
            page = 0,
            errorMessage = null
        )
        FlightTimelineEvent.AccountReset -> FlightTimelineUiState(loading = true)
    }
}
