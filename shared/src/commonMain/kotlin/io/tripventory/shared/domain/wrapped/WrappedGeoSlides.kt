package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.wrapped.WK.counted
import io.tripventory.shared.domain.wrapped.WK.fig
import io.tripventory.shared.domain.wrapped.WK.name
import io.tripventory.shared.domain.wrapped.WK.share
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Slides built from the geometry of flights and airports: direction, farthest pair, airports per country, round trips and repeat aircraft. */
internal object WrappedGeoSlides {
    private const val HALF_EARTH_KM = 20_015.0

    private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 * PI / 180
        val p2 = lat2 * PI / 180
        val dl = (lon2 - lon1) * PI / 180
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) * 180 / PI + 360) % 360
    }

    /** Which way the flights point: north, east, south or west (each a 90 degree sector). */
    fun compass(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val dirs = flights.mapNotNull { f ->
            val a = airports[f.originCode]
            val b = airports[f.destinationCode]
            if (a?.latitude == null || a.longitude == null || b?.latitude == null || b.longitude == null || f.originCode == f.destinationCode) null
            else when (bearing(a.latitude, a.longitude, b.latitude, b.longitude)) {
                in 45.0..<135.0 -> "east"
                in 135.0..<225.0 -> "south"
                in 225.0..<315.0 -> "west"
                else -> "north"
            }
        }
        if (dirs.size < 8) return null
        val counts = listOf("north", "east", "south", "west").associateWith { d -> dirs.count { it == d } }
        val top = counts.entries.sortedByDescending { it.value }.first()
        val lines = buildList {
            add(fig("wrapped.line.top_direction", WrappedValue.TextKey("wrapped.bar.${top.key}")))
            listOf("east", "west", "north", "south").forEach { d -> counts[d]!!.takeIf { it > 0 }?.let { add(fig("wrapped.line.share_$d", WrappedValue.Percent(share(it, dirs.size)))) } }
        }
        return WrappedSlide(
            WrappedSlideKind.COMPASS, lines = lines,
            chart = counts.map { (d, n) -> WrappedBar(WrappedValue.TextKey("wrapped.bar.$d"), n.toLong()) }
        )
    }

    /** The two airports you have visited that lie farthest apart. */
    fun farthestApart(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val codes = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
        val located = codes.sorted().mapNotNull { airports[it] }.mapNotNull { a -> GeoCoordinate.fromNullable(a.latitude, a.longitude)?.let { a to it } }
        if (located.size < 2) return null
        var best: Triple<WrappedAirport, WrappedAirport, Double>? = null
        for (i in located.indices) for (j in i + 1 until located.size) {
            val d = FlightDistanceCalculator.greatCircleKm(located[i].second, located[j].second)
            if (best == null || d > best.third) best = Triple(located[i].first, located[j].first, d)
        }
        val (a, b, km) = best ?: return null
        if (km < 1000) return null
        return WrappedSlide(
            WrappedSlideKind.FARTHEST_APART,
            lines = listOf(
                fig("wrapped.line.far_apart", WrappedValue.Kilometres(km.toLong())),
                fig("wrapped.line.way_round_share", WrappedValue.Percent(share(km, HALF_EARTH_KM).coerceAtMost(100))),
                name("wrapped.line.far_a", a.name, a.place),
                name("wrapped.line.far_b", b.name, b.place)
            )
        )
    }

    fun airportsByCountry(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val visited = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet().mapNotNull { airports[it] }.filter { it.country != null }
        val perCountry = visited.groupingBy { it.country!! }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (perCountry.size < 3 || visited.size < 5) return null
        return WrappedSlide(
            WrappedSlideKind.AIRPORTS_BY_COUNTRY,
            lines = listOf(fig("wrapped.line.airports", WrappedValue.Count(visited.size.toLong()))),
            ranking = perCountry.take(5).map { WrappedRank(it.key, null, it.value.toLong(), "wrapped.note.airports") }
        )
    }

    /** Routes you have flown in both directions. */
    fun roundTrips(flights: List<WrappedFlight>): WrappedSlide? {
        val routes = flights.map { it.originCode to it.destinationCode }.filter { it.first != it.second }.toSet()
        val pairs = routes.filter { (a, b) -> a < b && (b to a) in routes }
        if (pairs.size < 2) return null
        val top = pairs.map { (a, b) -> Triple(a, b, flights.count { (it.originCode == a && it.destinationCode == b) || (it.originCode == b && it.destinationCode == a) }) }
            .sortedWith(compareByDescending<Triple<String, String, Int>> { it.third }.thenBy { it.first }.thenBy { it.second }).first()
        val oneWay = routes.count { (a, b) -> (b to a) !in routes }
        val lines = buildList {
            add(fig("wrapped.line.both_ways", WrappedValue.Count(pairs.size.toLong())))
            if (oneWay > 0) add(fig("wrapped.line.one_way", WrappedValue.Count(oneWay.toLong())))
            add(fig("wrapped.line.both_ways_share", WrappedValue.Percent(share(pairs.size * 2, routes.size))))
            add(name("wrapped.line.top_pair", "${top.first} ↔ ${top.second}", notes = listOf(counted(top.third, "wrapped.note.flights"))))
        }
        return WrappedSlide(WrappedSlideKind.ROUND_TRIPS, lines = lines)
    }

    /** Individual aircraft (by registration) flown more than once. */
    fun repeatAircraft(flights: List<WrappedFlight>): WrappedSlide? {
        val perTail = flights.mapNotNull { it.registration }.groupingBy { it }.eachCount()
        val repeated = perTail.filter { it.value >= 2 }
        if (perTail.size < 3 || repeated.isEmpty()) return null
        val top = repeated.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).first()
        return WrappedSlide(
            WrappedSlideKind.REPEAT_AIRCRAFT,
            lines = listOf(
                fig("wrapped.line.repeat_tails", WrappedValue.Count(repeated.size.toLong())),
                WrappedLine("wrapped.line.top_tail", WrappedValue.Text(top.key), WrappedLineKind.FLIGHT_NUMBER, notes = listOf(counted(top.value, "wrapped.note.flights"))),
                fig("wrapped.line.tails_flown", WrappedValue.Count(perTail.size.toLong()))
            )
        )
    }
}
