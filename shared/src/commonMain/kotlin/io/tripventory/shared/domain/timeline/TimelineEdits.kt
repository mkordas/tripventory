package io.tripventory.shared.domain.timeline

/** The only two lengths, planned in thirtieths of a second and drawn twice as often, so movement is smooth. A year with few journeys gives a shorter film instead of an empty one. */
enum class TimelineLength(val seconds: Int) { MINUTE(60), LONG(90);
    val frames: Int get() = seconds * FPS
    companion object { const val FPS = 30; const val PICTURES = 2; const val RATE = FPS * PICTURES }
}

/**
 * Every decision of the person as one value, so undo is simply the value before. Three things stay apart on purpose:
 * [answers] correct a fact, the `hidden` sets only change the film, and what goes into the account is chosen elsewhere.
 * It lives in memory and is never written down.
 */
data class TimelineEdits(
    val length: TimelineLength = TimelineLength.MINUTE,
    /** Months as year * 12 + month0, both included. Null is the edge of the file. A film has exactly one year, see [ofYear]. */
    val from: Int? = null, val to: Int? = null,
    val hiddenTrips: Set<String> = emptySet(),
    val hiddenCountries: Set<String> = emptySet(), val hiddenPlaces: Set<String> = emptySet(), val hiddenStays: Set<String> = emptySet(),
    val hiddenZones: List<TimelineZone> = emptyList(),
    /** Months as year * 12 + month0 of which the film says nothing. */
    val hiddenMonths: Set<Int> = emptySet(),
    val countriesOnly: Boolean = false,
    /** Stay, place or `country:` identifiers the person confirmed or rejected. */
    val answers: Map<String, Boolean> = emptyMap(),
) {
    fun ofYear(year: Int?) = copy(from = year?.let { it * 12 }, to = year?.let { it * 12 + 11 })
}
