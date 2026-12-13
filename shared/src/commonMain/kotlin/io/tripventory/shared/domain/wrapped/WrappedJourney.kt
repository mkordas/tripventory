package io.tripventory.shared.domain.wrapped

/**
 * Scopes a [WrappedInput] to a journey range (TV-375). Only items whose whole recorded interval lies inside the range stay; everything
 * without an acquisition or visit date (sets, collectibles, country lists, sights, scores) is dropped, as in a year deck, so those
 * slides stay lifetime-only. Pure and deterministic.
 */
internal object WrappedJourney {
    fun scope(input: WrappedInput, range: WrappedRange): WrappedInput = input.copy(
        flights = input.flights.filter { range.contains(it.span) },
        trips = input.trips.filter { range.contains(it.span) },
        places = input.places.filter { range.contains(it.span) },
        countriesVisited = null, sets = emptyList(), collectibles = emptyList(), countries = emptyList(), countriesTotal = null,
        sights = emptyList(), setProgress = emptyList(), trophies = null, score = null
    )
}
