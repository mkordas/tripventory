package io.tripventory.shared.domain.wrapped

import kotlin.math.roundToInt

/** Small builders shared by the slide files. */
internal object WK {
    fun fig(key: String, value: WrappedValue, notes: List<WrappedNote> = emptyList()) = WrappedLine(key, value, WrappedLineKind.FIGURE, notes = notes)
    fun name(key: String, text: String, detail: String? = null, notes: List<WrappedNote> = emptyList()) =
        WrappedLine(key, WrappedValue.Text(text), WrappedLineKind.NAME, detail, notes)
    fun counted(n: Number, unitKey: String) = WrappedNote(WrappedValue.Counted(n.toLong(), unitKey))
    fun share(part: Number, whole: Number) = (part.toDouble() * 100.0 / whole.toDouble()).roundToInt()
    fun monthIndex(year: Int, month: Int) = year * 12 + (month - 1)
}

/**
 * Entry point of the slides that go beyond flights (TV-270): countries, places, sights, road trips, journeys and trophies. [early] returns
 * the summary cards that follow the passport, [late] the rest. Every slide needs real data and is left out otherwise (Tier E); nothing
 * here prints a rarity tier. City names are never listed (only landmarks and countries).
 */
internal object WrappedMoreSlides {
    fun early(input: WrappedInput, year: Int?, flights: List<WrappedFlight>): List<WrappedSlide> = listOfNotNull(
        WrappedTripSlides.journeysTotal(input, year, flights),
        WrappedTripSlides.allInOne(input, year, flights)
    )

    fun late(input: WrappedInput, year: Int?, flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): List<WrappedSlide> = listOfNotNull(
        WrappedGeoSlides.farthestApart(flights, airports),
        WrappedGeoSlides.roundTrips(flights),
        WrappedGeoSlides.airportsByCountry(flights, airports),
        WrappedGeoSlides.repeatAircraft(flights),
        WrappedTripSlides.travelStreak(input, year, flights),
        WrappedWorldSlides.countryTally(input, year),
        WrappedWorldSlides.countryExtremes(input, year),
        WrappedWorldSlides.recentCountries(input, year),
        WrappedWorldSlides.rarestCountries(input, year),
        WrappedWorldSlides.populationReach(input, year),
        WrappedPlaceSlides.landmarks(input, year),
        WrappedPlaceSlides.highestPlaces(input, year),
        WrappedPlaceSlides.placesTimeline(input, year),
        WrappedPlaceSlides.hiddenGems(input, year),
        WrappedPlaceSlides.mostRevisited(input, year),
        WrappedPlaceSlides.sightsProgress(input, year),
        WrappedPlaceSlides.topSightsSeen(input, year),
        WrappedPlaceSlides.sightExtremes(input, year),
        WrappedTripSlides.roadOverview(input, year),
        WrappedTripSlides.longestTrips(input, year),
        WrappedTripSlides.travelModes(input, year),
        WrappedTripSlides.roadCountries(input, year),
        WrappedTripSlides.roadFirsts(input, year),
        WrappedTripSlides.roadPace(input, year),
        WrappedWorldSlides.trophyCabinet(input, year),
        WrappedWorldSlides.closestSets(input, year),
        WrappedWorldSlides.explorerScore(input, year)
    )
}
