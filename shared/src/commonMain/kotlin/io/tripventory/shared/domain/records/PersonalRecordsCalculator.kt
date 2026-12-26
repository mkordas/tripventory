package io.tripventory.shared.domain.records

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier

/** A place the user has been to (an airport, attraction or peak) reduced to what the records need. Unknown facts stay null (Tier E). */
data class RecordSite(
    val id: String,
    val label: String,
    val coordinate: GeoCoordinate? = null,
    val elevationMeters: Int? = null,
    val tier: RarityTier? = null
)

/** A country the user has been to, with its rarity tier when known. */
data class RecordCountry(val code: String, val label: String, val tier: RarityTier? = null)

/** One flown flight. Distance is derived from the airport coordinates; when either is unknown the flight is left out of length records. */
data class RecordFlight(
    val id: String,
    val originId: String,
    val destinationId: String,
    val originLabel: String,
    val destinationLabel: String,
    val originCoordinate: GeoCoordinate? = null,
    val destinationCoordinate: GeoCoordinate? = null,
    val year: Int,
    /** Null for year-only history; never infer January. */
    val month: Int?,
    val aircraftType: String? = null,
    val registration: String? = null,
    val airline: String? = null,
    /** False when an actual diversion endpoint is unknown; never substitute the scheduled route. */
    val routeKnown: Boolean = true,
) {
    val distanceKm: Double?
        get() = if (routeKnown && originCoordinate != null && destinationCoordinate != null) {
            FlightDistanceCalculator.greatCircleKm(originCoordinate, destinationCoordinate)
        } else null
}

/** A trip with its distance as recorded by GPS (only when the user recorded one) and the straight-line estimate between its stops. */
data class RecordTrip(val id: String, val label: String, val gpsKm: Double? = null, val straightLineKm: Double? = null)

enum class RecordDistanceBasis { GPS_RECORDED, STRAIGHT_LINE_ESTIMATE }

/**
 * One record winner. [value] is the figure behind it (km, metres, count) and is null for pure-tier records.
 * [tieCount] is the number of distinct sites sharing the exact winning value (1 = no tie); [label] is the first of them in stable order.
 * [sourceId] is the canonical ID of the winning site when an existing page can show its evidence.
 */
data class RecordEntry(
    val label: String,
    val value: Double? = null,
    val tier: RarityTier? = null,
    val basis: RecordDistanceBasis? = null,
    val tieCount: Int = 1,
    val sourceId: String? = null
)

/** Direction of a geographic extreme. HIGHEST is a catalogue fact of a collected entity; observed extremes come from the user's own recorded elevation. */
enum class Extreme { NORTH, SOUTH, EAST, WEST, HIGHEST, LOWEST }

/** One observed-elevation extreme from active confirmations (Tier D): exact metres, the first tied site and the distinct tied-site total. */
data class ObservedElevation(val meters: Int, val label: String, val sourceId: String?, val siteCount: Int = 1)

/** Every record is nullable: with no qualifying data it is simply absent, never invented. */
data class PersonalRecords(
    val airportExtremes: Map<Extreme, RecordEntry>,
    val placeExtremes: Map<Extreme, RecordEntry>,
    /** Personal highest/lowest from the user's own confirmed elevation only; empty without an observation (never 0 m). */
    val observedElevations: Map<Extreme, RecordEntry>,
    val rarestCountry: RecordEntry?,
    val rarestAirport: RecordEntry?,
    val rarestPlace: RecordEntry?,
    val rarestAircraft: RecordEntry?,
    val longestFlight: RecordEntry?,
    val shortestFlight: RecordEntry?,
    val mostFlownRoute: RecordEntry?,
    val mostFlownAircraft: RecordEntry?,
    val mostFlownTail: RecordEntry?,
    val mostFlownAirline: RecordEntry?,
    val busiestMonth: RecordEntry?,
    val busiestYear: RecordEntry?,
    val longestTrip: RecordEntry?
) {
    val isEmpty: Boolean
        get() = airportExtremes.isEmpty() && placeExtremes.isEmpty() && observedElevations.isEmpty() && listOf(
            rarestCountry, rarestAirport, rarestPlace, rarestAircraft, longestFlight, shortestFlight, mostFlownRoute,
            mostFlownAircraft, mostFlownTail, mostFlownAirline, busiestMonth, busiestYear, longestTrip
        ).all { it == null }
}

/**
 * Personal all-time records (TV-243): pure, read-time (Tier B), home-free. Ties break on the smaller label so the result is stable.
 * Only completed flights should be passed in; a flight missing an airport coordinate is skipped for length records but still counts in
 * frequency records. The rarest aircraft is chosen by the caller-supplied tier of the type.
 */
object PersonalRecordsCalculator {
    fun compute(
        airports: List<RecordSite>,
        places: List<RecordSite>,
        countries: List<RecordCountry>,
        flights: List<RecordFlight>,
        trips: List<RecordTrip> = emptyList(),
        aircraftTiers: Map<String, RarityTier> = emptyMap(),
        observedHighest: ObservedElevation? = null,
        observedLowest: ObservedElevation? = null
    ): PersonalRecords {
        val measured = flights.mapNotNull { f -> f.distanceKm?.takeIf { it > 0.0 }?.let { f to it } }
        return PersonalRecords(
            airportExtremes = extremes(airports),
            placeExtremes = extremes(places),
            observedElevations = buildMap {
                observedHighest?.let { put(Extreme.HIGHEST, it.toEntry()) }
                observedLowest?.let { put(Extreme.LOWEST, it.toEntry()) }
            },
            rarestCountry = countries.filter { it.tier != null }
                .maxWithOrNull(compareBy<RecordCountry> { it.tier!!.ordinal }.thenByDescending { it.label })
                ?.let { RecordEntry(it.label, tier = it.tier) },
            rarestAirport = rarestSite(airports),
            rarestPlace = rarestSite(places),
            rarestAircraft = flights.mapNotNull { f -> f.aircraftType?.let { t -> aircraftTiers[t]?.let { t to it } } }
                .distinct().maxWithOrNull(compareBy<Pair<String, RarityTier>> { it.second.ordinal }.thenByDescending { it.first })
                ?.let { RecordEntry(it.first, tier = it.second) },
            longestFlight = measured.maxWithOrNull(compareBy<Pair<RecordFlight, Double>> { it.second }.thenByDescending { route(it.first) })
                ?.let { RecordEntry(route(it.first), it.second) },
            shortestFlight = measured.minWithOrNull(compareBy<Pair<RecordFlight, Double>> { it.second }.thenBy { route(it.first) })
                ?.let { RecordEntry(route(it.first), it.second) },
            mostFlownRoute = mostFrequent(flights) { if (it.routeKnown) route(it) else null },
            mostFlownAircraft = mostFrequent(flights) { it.aircraftType },
            mostFlownTail = mostFrequent(flights) { it.registration },
            mostFlownAirline = mostFrequent(flights) { it.airline },
            busiestMonth = mostFrequent(flights) { flight -> flight.month?.let { "${flight.year}-${it.toString().padStart(2, '0')}" } },
            busiestYear = mostFrequent(flights) { it.year.toString() },
            longestTrip = longestTrip(trips)
        )
    }

    private fun ObservedElevation.toEntry() =
        RecordEntry(label, meters.toDouble(), tieCount = siteCount.coerceAtLeast(1), sourceId = sourceId)

    private fun route(f: RecordFlight) = "${f.originLabel} → ${f.destinationLabel}"

    private fun rarestSite(sites: List<RecordSite>): RecordEntry? =
        sites.filter { it.tier != null }.maxWithOrNull(compareBy<RecordSite> { it.tier!!.ordinal }.thenByDescending { it.label })
            ?.let { RecordEntry(it.label, tier = it.tier) }

    private fun extremes(sites: List<RecordSite>): Map<Extreme, RecordEntry> {
        val located = sites.filter { it.coordinate != null }
        val result = LinkedHashMap<Extreme, RecordEntry>()
        // Sites are already one per canonical ID, so a tie counts each site once. Order: label, then canonical ID.
        val order = compareBy<RecordSite> { it.label }.thenBy { it.id }
        fun pick(extreme: Extreme, candidates: List<RecordSite>, value: (RecordSite) -> Double, largest: Boolean) {
            val target = (if (largest) candidates.maxOfOrNull(value) else candidates.minOfOrNull(value)) ?: return
            val tied = candidates.filter { value(it) == target }.sortedWith(order)
            result[extreme] = RecordEntry(tied.first().label, target, tieCount = tied.size, sourceId = tied.first().id)
        }
        pick(Extreme.NORTH, located, { it.coordinate!!.latitude }, largest = true)
        pick(Extreme.SOUTH, located, { it.coordinate!!.latitude }, largest = false)
        pick(Extreme.EAST, located, { it.coordinate!!.longitude }, largest = true)
        pick(Extreme.WEST, located, { it.coordinate!!.longitude }, largest = false)
        pick(Extreme.HIGHEST, sites.filter { it.elevationMeters != null }, { it.elevationMeters!!.toDouble() }, largest = true)
        return result
    }

    /** The key flown most often; the value is the count. Ties go to the alphabetically first key. */
    private fun mostFrequent(flights: List<RecordFlight>, key: (RecordFlight) -> String?): RecordEntry? =
        flights.mapNotNull(key).map { it.trim() }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })
            ?.let { RecordEntry(it.key, it.value.toDouble()) }

    /** Each trip is measured by its GPS distance when recorded, else its straight-line estimate; the longest wins and its basis is labelled. */
    private fun longestTrip(trips: List<RecordTrip>): RecordEntry? =
        trips.mapNotNull { t ->
            when {
                t.gpsKm != null && t.gpsKm > 0 -> Triple(t.label, t.gpsKm, RecordDistanceBasis.GPS_RECORDED)
                t.straightLineKm != null && t.straightLineKm > 0 -> Triple(t.label, t.straightLineKm, RecordDistanceBasis.STRAIGHT_LINE_ESTIMATE)
                else -> null
            }
        }.maxWithOrNull(compareBy<Triple<String, Double, RecordDistanceBasis>> { it.second }.thenByDescending { it.first })
            ?.let { RecordEntry(it.first, it.second, basis = it.third) }
}
