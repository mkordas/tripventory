package io.tripventory.shared.domain.wrapped

import kotlin.math.roundToInt

/**
 * The second set of Travel Wrapped slides (TV-270): year over year, travel seasons, short hops and long hauls, longest flights, landings
 * by country, hemispheres, and habits. Same rules as [WrappedDeckBuilder]: pure, deterministic, read-time (Tier B), a slide without
 * enough data is left out and nothing is invented (Tier E). Names are plain words a stranger understands.
 */
internal object WrappedExtraSlides {
    private const val SHORT_KM = 1500.0
    private const val LONG_KM = 4000.0
    private const val ULTRA_KM = 8000.0
    private const val KM_PER_DEGREE = 111.19

    private fun fig(key: String, value: WrappedValue, notes: List<WrappedNote> = emptyList()) = WrappedLine(key, value, WrappedLineKind.FIGURE, notes = notes)
    private fun counted(n: Int, unitKey: String) = WrappedNote(WrappedValue.Counted(n.toLong(), unitKey))
    private fun route(f: WrappedFlight) = "${f.originCode} → ${f.destinationCode}"
    private fun share(part: Int, whole: Int) = (part * 100.0 / whole).roundToInt()
    private fun km(flights: List<WrappedFlight>) = flights.mapNotNull { it.distanceKm }.sum()

    /** This year against the one before it; only for a year deck with flights in both years. [all] holds every year's flights. */
    fun yearVsLast(all: List<WrappedFlight>, year: Int?): WrappedSlide? {
        if (year == null) return null
        val now = all.filter { it.year == year }
        val before = all.filter { it.year == year - 1 }
        if (now.isEmpty() || before.isEmpty()) return null
        val change = ((now.size - before.size) * 100.0 / before.size).roundToInt()
        val signed = when {
            change > 0 -> "+$change%"
            change < 0 -> "-${-change}%"
            else -> "0%"
        }
        val airportsNow = (now.map { it.originCode } + now.map { it.destinationCode }).toSet().size
        val airportsBefore = (before.map { it.originCode } + before.map { it.destinationCode }).toSet().size
        val kmNow = km(now)
        val kmBefore = km(before)
        val lines = buildList {
            add(fig("wrapped.line.yoy_flights", WrappedValue.Text(signed)))
            add(fig("wrapped.line.flights", WrappedValue.Count(now.size.toLong()), listOf(counted(before.size, "wrapped.note.year_before"))))
            if (kmNow >= 1 && kmBefore >= 1) {
                add(fig("wrapped.line.distance", WrappedValue.Kilometres(kmNow.toLong()), listOf(WrappedNote(WrappedValue.Counted(kmBefore.toLong(), "wrapped.note.km_year_before")))))
            }
            add(fig("wrapped.line.airports", WrappedValue.Count(airportsNow.toLong()), listOf(counted(airportsBefore, "wrapped.note.year_before"))))
        }
        return WrappedSlide(WrappedSlideKind.YEAR_VS_LAST, lines = lines)
    }

    /** Which months of the year you fly in, summed over all years (lifetime deck only). */
    fun monthPattern(flights: List<WrappedFlight>): WrappedSlide? {
        val perMonth = flights.groupingBy { it.month }.eachCount()
        if (flights.size < 6 || perMonth.size < 3) return null
        val busiest = perMonth.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).first()
        val quietest = perMonth.entries.sortedWith(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).first()
        val lines = buildList {
            add(WrappedLine("wrapped.line.fav_month", WrappedValue.Month(busiest.key), WrappedLineKind.DATE, notes = listOf(counted(busiest.value, "wrapped.note.flights"))))
            add(fig("wrapped.line.fav_month_share", WrappedValue.Percent(share(busiest.value, flights.size))))
            if (quietest.value < busiest.value) {
                add(WrappedLine("wrapped.line.quiet_month", WrappedValue.Month(quietest.key), WrappedLineKind.DATE, notes = listOf(counted(quietest.value, "wrapped.note.flights"))))
            }
            add(fig("wrapped.line.active_months", WrappedValue.Count(perMonth.size.toLong())))
        }
        return WrappedSlide(WrappedSlideKind.MONTH_PATTERN, lines = lines, chart = (1..12).map { WrappedBar(WrappedValue.Month(it), (perMonth[it] ?: 0).toLong()) })
    }

    /** Short hops to ultra-long flights, from the flights whose distance is known. */
    fun flightLengths(flights: List<WrappedFlight>): WrappedSlide? {
        val measured = flights.filter { it.distanceKm != null }
        val longHaul = measured.filter { it.distanceKm!! >= LONG_KM }
        if (measured.size < 5 || longHaul.isEmpty()) return null
        val short = measured.count { it.distanceKm!! < SHORT_KM }
        val medium = measured.count { it.distanceKm!! >= SHORT_KM && it.distanceKm < LONG_KM }
        val long = measured.count { it.distanceKm!! >= LONG_KM && it.distanceKm < ULTRA_KM }
        val ultra = measured.count { it.distanceKm!! >= ULTRA_KM }
        val lines = buildList {
            add(fig("wrapped.line.long_haul_share", WrappedValue.Percent(share(longHaul.size, measured.size))))
            add(fig("wrapped.line.long_haul_flights", WrappedValue.Count(longHaul.size.toLong())))
            add(fig("wrapped.line.long_haul_km", WrappedValue.Kilometres(km(longHaul).toLong()), listOf(WrappedNote(WrappedValue.Percent(share(km(longHaul).toInt(), km(measured).toInt().coerceAtLeast(1)))))))
            if (ultra > 0) add(fig("wrapped.line.ultra_flights", WrappedValue.Count(ultra.toLong())))
            add(fig("wrapped.line.short_hops", WrappedValue.Count(short.toLong())))
        }
        val chart = listOf("short" to short, "medium" to medium, "long" to long, "ultra" to ultra)
            .map { (key, n) -> WrappedBar(WrappedValue.TextKey("wrapped.bar.$key"), n.toLong()) }
        return WrappedSlide(WrappedSlideKind.FLIGHT_LENGTHS, lines = lines, chart = chart)
    }

    /** The longest distinct routes flown, ranked by kilometres. */
    fun topLongest(flights: List<WrappedFlight>): WrappedSlide? {
        val longestPerRoute = flights.filter { it.distanceKm != null }.groupBy { route(it) }
            .map { (name, items) -> name to items.maxOf { it.distanceKm!! } }
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
        if (longestPerRoute.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.TOP_LONGEST,
            lines = listOf(fig("wrapped.line.longest_flight", WrappedValue.Kilometres(longestPerRoute.first().second.toLong()))),
            ranking = longestPerRoute.take(5).map { WrappedRank(it.first, null, it.second.toLong(), "wrapped.note.km") }
        )
    }

    /** Landings per country, from the country of the arrival airport. */
    fun topCountries(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val landings = flights.mapNotNull { airports[it.destinationCode]?.country }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (landings.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.TOP_COUNTRIES,
            lines = listOf(fig("wrapped.line.countries_landed", WrappedValue.Count(landings.size.toLong()))),
            ranking = landings.take(5).map { WrappedRank(it.key, null, it.value.toLong(), "wrapped.note.landings") }
        )
    }

    /** Where the airports sit on the globe: hemispheres, equator crossings and the north-south reach. */
    fun aroundTheGlobe(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val codes = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
        val located = codes.mapNotNull { airports[it] }.filter { it.latitude != null && it.longitude != null }
        if (located.size < 3) return null
        val north = located.count { it.latitude!! > 0 }
        val south = located.count { it.latitude!! < 0 }
        val east = located.count { it.longitude!! > 0 }
        val west = located.count { it.longitude!! < 0 }
        if (!(north > 0 && south > 0) && !(east > 0 && west > 0)) return null
        val crossings = flights.count { f ->
            val a = airports[f.originCode]?.latitude
            val b = airports[f.destinationCode]?.latitude
            a != null && b != null && a * b < 0
        }
        val reach = (located.maxOf { it.latitude!! } - located.minOf { it.latitude!! }) * KM_PER_DEGREE
        val lines = buildList {
            add(if (crossings > 0) fig("wrapped.line.equator_crossings", WrappedValue.Count(crossings.toLong()))
                else fig("wrapped.line.airports_mapped", WrappedValue.Count(located.size.toLong())))
            if (north > 0) add(fig("wrapped.line.hemi_north", WrappedValue.Count(north.toLong())))
            if (south > 0) add(fig("wrapped.line.hemi_south", WrappedValue.Count(south.toLong())))
            if (east > 0) add(fig("wrapped.line.hemi_east", WrappedValue.Count(east.toLong())))
            if (west > 0) add(fig("wrapped.line.hemi_west", WrappedValue.Count(west.toLong())))
            if (reach >= 500) add(fig("wrapped.line.ns_reach", WrappedValue.Kilometres(reach.toLong())))
        }
        return WrappedSlide(WrappedSlideKind.AROUND_THE_GLOBE, WrappedDomain.AIRPORT, lines = lines)
    }

    /** How much of your flying goes to the same airline, route and aircraft, and how many airports you only saw once. */
    fun habits(flights: List<WrappedFlight>): WrappedSlide? {
        if (flights.size < 5) return null
        fun topShare(key: String, items: List<String>, min: Int, needsRepeat: Boolean = false): WrappedLine? {
            if (items.size < min) return null
            val top = items.groupingBy { it }.eachCount().values.max()
            if (needsRepeat && top < 2) return null
            return fig(key, WrappedValue.Percent(share(top, items.size)))
        }
        val shares = listOfNotNull(
            topShare("wrapped.line.habit_airline", flights.mapNotNull { it.airline }, 3),
            topShare("wrapped.line.habit_route", flights.map { route(it) }, 5, needsRepeat = true),
            topShare("wrapped.line.habit_aircraft", flights.mapNotNull { it.aircraftType }, 3)
        ).sortedWith(compareByDescending<WrappedLine> { (it.value as WrappedValue.Percent).value }.thenBy { it.labelKey })
        val visits = flights.flatMap { listOf(it.originCode, it.destinationCode) }.groupingBy { it }.eachCount()
        val once = visits.count { it.value == 1 }
        val back = visits.count { it.value >= 2 }
        val lines = buildList {
            addAll(shares)
            if (visits.size >= 4) {
                add(fig("wrapped.line.once_airports", WrappedValue.Count(once.toLong()), listOf(WrappedNote(WrappedValue.Percent(share(once, visits.size))))))
                add(fig("wrapped.line.return_airports", WrappedValue.Count(back.toLong()), listOf(WrappedNote(WrappedValue.Percent(share(back, visits.size))))))
            }
        }
        return if (lines.size >= 3) WrappedSlide(WrappedSlideKind.HABITS, lines = lines) else null
    }
}
