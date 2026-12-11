package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.wrapped.WK.counted
import io.tripventory.shared.domain.wrapped.WK.fig
import io.tripventory.shared.domain.wrapped.WK.share
import kotlin.math.roundToInt

/** Road, rail and sea trips, plus the slides that look across flights, trips and places. */
internal object WrappedTripSlides {
    private const val EARTH_KM = 40_075.0

    private fun trips(input: WrappedInput, year: Int?) = input.trips.filter { year == null || it.year == year }
    private fun km(items: List<WrappedTrip>) = items.mapNotNull { it.distanceKm }.sum()
    private fun days(n: Int) = WrappedValue.Counted(n.toLong(), "wrapped.note.days")

    fun roadOverview(input: WrappedInput, year: Int?): WrappedSlide? {
        val t = trips(input, year)
        if (t.isEmpty()) return null
        val countries = t.flatMap { it.countries }.toSet()
        val lines = buildList {
            add(fig("wrapped.line.road_trips", WrappedValue.Count(t.size.toLong())))
            if (km(t) >= 1) add(fig("wrapped.line.road_km", WrappedValue.Kilometres(km(t).toLong())))
            val d = t.mapNotNull { it.days }.sum()
            if (d > 0) add(fig("wrapped.line.road_days", days(d)))
            if (countries.isNotEmpty()) add(fig("wrapped.line.road_countries", WrappedValue.Count(countries.size.toLong())))
            t.mapNotNull { it.distanceKm }.maxOrNull()?.takeIf { it >= 1 && t.size >= 2 }?.let { add(fig("wrapped.line.road_longest", WrappedValue.Kilometres(it.toLong()))) }
        }
        return if (lines.size >= 3) WrappedSlide(WrappedSlideKind.ROAD_TRIPS_OVERVIEW, lines = lines) else null
    }

    fun longestTrips(input: WrappedInput, year: Int?): WrappedSlide? {
        val long = trips(input, year).filter { it.title != null && (it.distanceKm ?: 0.0) >= 1 }
            .sortedWith(compareByDescending<WrappedTrip> { it.distanceKm }.thenBy { it.title })
        if (long.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.LONGEST_TRIPS,
            lines = listOf(fig("wrapped.line.road_longest", WrappedValue.Kilometres(long.first().distanceKm!!.toLong()))),
            ranking = long.take(5).map { WrappedRank(it.title, null, it.distanceKm!!.toLong(), "wrapped.note.km") }
        )
    }

    fun travelModes(input: WrappedInput, year: Int?): WrappedSlide? {
        val t = trips(input, year)
        val perMode = t.groupingBy { it.mode.lowercase() }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (perMode.size < 2) return null
        return WrappedSlide(
            WrappedSlideKind.TRAVEL_MODES,
            lines = listOf(
                fig("wrapped.line.road_trips", WrappedValue.Count(t.size.toLong())),
                fig("wrapped.line.top_mode", WrappedValue.TextKey("mode.${perMode.first().key}")),
                fig("wrapped.line.modes_used", WrappedValue.Count(perMode.size.toLong()))
            ),
            chart = perMode.take(6).map { WrappedBar(WrappedValue.TextKey("mode.${it.key}"), it.value.toLong()) }
        )
    }

    fun roadCountries(input: WrappedInput, year: Int?): WrappedSlide? {
        val perCountry = trips(input, year).flatMap { it.countries.distinct() }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (perCountry.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.ROAD_COUNTRIES,
            lines = listOf(fig("wrapped.line.road_countries", WrappedValue.Count(perCountry.size.toLong()))),
            ranking = perCountry.take(5).map { WrappedRank(it.key, null, it.value.toLong(), "wrapped.note.trips") }
        )
    }

    fun roadFirsts(input: WrappedInput, year: Int?): WrappedSlide? {
        val t = trips(input, year)
        val firsts = t.sumOf { it.firstTimeCountries }
        if (firsts < 1) return null
        return WrappedSlide(
            WrappedSlideKind.ROAD_FIRSTS,
            lines = listOf(
                fig("wrapped.line.road_new_countries", WrappedValue.Count(firsts.toLong())),
                fig("wrapped.line.road_trips", WrappedValue.Count(t.size.toLong())),
                fig("wrapped.line.first_trip_share", WrappedValue.Percent(share(t.count { it.firstTimeCountries > 0 }, t.size)))
            )
        )
    }

    fun roadPace(input: WrappedInput, year: Int?): WrappedSlide? {
        val timed = trips(input, year).filter { (it.days ?: 0) >= 1 }
        if (timed.size < 2) return null
        val totalDays = timed.sumOf { it.days!! }
        val measured = timed.filter { (it.distanceKm ?: 0.0) >= 1 }
        val lines = buildList {
            add(fig("wrapped.line.road_days", days(totalDays)))
            if (measured.isNotEmpty()) add(fig("wrapped.line.km_per_day", WrappedValue.Kilometres((km(measured) / measured.sumOf { it.days!! }).toLong())))
            add(fig("wrapped.line.longest_trip_days", days(timed.maxOf { it.days!! })))
            add(fig("wrapped.line.avg_trip_days", days((totalDays.toDouble() / timed.size).roundToInt().coerceAtLeast(1))))
        }
        return WrappedSlide(WrappedSlideKind.ROAD_PACE, lines = lines)
    }

    /** All distance on the move: flights plus road, rail and sea trips. */
    fun journeysTotal(input: WrappedInput, year: Int?, flights: List<WrappedFlight>): WrappedSlide? {
        val air = flights.mapNotNull { it.distanceKm }.sum()
        val road = km(trips(input, year))
        if (air < 1 || road < 1) return null
        val total = air + road
        return WrappedSlide(
            WrappedSlideKind.JOURNEYS_TOTAL,
            lines = listOf(
                fig("wrapped.line.journeys_km", WrappedValue.Kilometres(total.toLong())),
                fig("wrapped.line.km_by_air", WrappedValue.Kilometres(air.toLong()), listOf(WrappedNote(WrappedValue.Percent(share(air, total))))),
                fig("wrapped.line.km_by_road", WrappedValue.Kilometres(road.toLong()), listOf(WrappedNote(WrappedValue.Percent(share(road, total))))),
                fig("wrapped.line.earth_laps", WrappedValue.Decimal(total / EARTH_KM))
            )
        )
    }

    /** One card with a figure from each part of the history. Needs at least two parts to be worth a card. */
    fun allInOne(input: WrappedInput, year: Int?, flights: List<WrappedFlight>): WrappedSlide? {
        val t = trips(input, year)
        val places = input.places.filter { year == null || it.year == year }
        val countries = if (year == null) input.countries.size else 0
        val parts = listOf(
            "wrapped.line.flights" to flights.size, "wrapped.line.road_trips" to t.size,
            "wrapped.line.place_visits" to places.size, "wrapped.line.countries" to countries
        ).filter { it.second > 0 }
        if (parts.size < 3) return null
        val total = flights.size + t.size + places.size
        return WrappedSlide(
            WrappedSlideKind.ALL_IN_ONE,
            lines = listOf(fig("wrapped.line.all_logged", WrappedValue.Count(total.toLong()))) + parts.map { fig(it.first, WrappedValue.Count(it.second.toLong())) }
        )
    }

    /** Longest run of months in a row with a flight, a trip or a visit, and the longest pause between them. */
    fun travelStreak(input: WrappedInput, year: Int?, flights: List<WrappedFlight>): WrappedSlide? {
        val months = buildSet {
            flights.forEach { add(WK.monthIndex(it.year, it.month)) }
            trips(input, year).forEach { if (it.year != null && it.month != null) add(WK.monthIndex(it.year, it.month)) }
            input.places.filter { year == null || it.year == year }.forEach { if (it.year != null && it.month != null) add(WK.monthIndex(it.year, it.month)) }
        }.sorted()
        if (months.size < 3) return null
        var best = 1
        var run = 1
        var pause = 0
        for (i in 1 until months.size) {
            if (months[i] == months[i - 1] + 1) { run += 1; best = maxOf(best, run) } else { run = 1; pause = maxOf(pause, months[i] - months[i - 1] - 1) }
        }
        if (best < 2) return null
        val lines = buildList {
            add(fig("wrapped.line.streak_months", WrappedValue.Counted(best.toLong(), "wrapped.note.months")))
            add(fig("wrapped.line.months_on_move", WrappedValue.Count(months.size.toLong())))
            if (pause > 0) add(fig("wrapped.line.longest_pause", WrappedValue.Counted(pause.toLong(), "wrapped.note.months")))
        }
        return WrappedSlide(WrappedSlideKind.TRAVEL_STREAK, lines = lines)
    }
}
