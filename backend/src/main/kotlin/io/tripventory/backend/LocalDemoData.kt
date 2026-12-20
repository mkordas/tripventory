package io.tripventory.backend

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** One city, optionally with an airport, of the synthetic local demo catalogue (`catalogue/local-demo/demo-places.tsv`). */
data class DemoPlace(
    val city: String, val iso2: String, val latitude: Double, val longitude: Double,
    val iata: String?, val icao: String?, val airportName: String?, val timeZone: String?,
    val annualPassengers: Long?, val passengersYear: Int?
)

/**
 * One more airport serving an existing demo city. [annualEnplanements] is an FAA-style boarding count for an airport
 * with no verified total; the demo marks it as such and never writes it as a passenger total.
 */
data class DemoAirport(
    val city: String, val iso2: String, val iata: String, val icao: String, val name: String,
    val latitude: Double, val longitude: Double, val timeZone: String,
    val annualPassengers: Long?, val passengersYear: Int?, val scheduledService: Boolean,
    val annualEnplanements: Long? = null, val enplanementsYear: Int? = null
)

data class DemoFlight(val date: String, val time: LocalTime, val origin: String, val destination: String, val flightNumber: String) {
    /** `+Nd` / `-Nd` mean days relative to [today]; otherwise an ISO date. */
    fun departureDate(today: LocalDate): LocalDate =
        if (date.startsWith("+") || date.startsWith("-")) today.plusDays(date.removeSuffix("d").toLong()) else LocalDate.parse(date)
    fun departureLocal(today: LocalDate): LocalDateTime = LocalDateTime.of(departureDate(today), time)
}

data class DemoVisit(
    val kind: Char, val key: String, val precision: String, val startsOn: LocalDate?, val endsOn: LocalDate?, val notes: String?
)

data class DemoRoadTrip(
    val travelMode: String, val startsOn: LocalDate, val endsOn: LocalDate, val startTime: LocalTime?, val endTime: LocalTime?,
    val timeZone: String?, val title: String?, val cities: List<DemoStop>
)

/** A city stop of a demo road trip; [transit] marks a stop that is only passed through. */
data class DemoStop(val city: String, val transit: Boolean)

/** Pure parsing of the demo catalogue plus the block-time estimate the seeder uses to derive arrival times. */
object LocalDemoData {
    private const val DIR = "catalogue/local-demo/"

    fun places(text: String = resource("demo-places.tsv")): List<DemoPlace> = rows(text, 3).map { c ->
        DemoPlace(
            c[0], c[1], c[2].toDouble(), c[3].toDouble(), c[4].ifBlank { null }, c[5].ifBlank { null },
            c[6].ifBlank { null }, c[7].ifBlank { null }, c[8].toLongOrNull(), c[9].toIntOrNull()
        )
    }

    /** Extra airports of cities that already exist in [places]; `scheduledService=false` marks airports without airline service. */
    fun extraAirports(text: String = resource("demo-extra-airports.tsv")): List<DemoAirport> {
        val boardings = demoEnplanements()
        return rows(text, 10).map { c ->
            val (enplanements, year) = boardings[c[2]] ?: (null to null)
            DemoAirport(
                c[0], c[1], c[2], c[3], c[4], c[5].toDouble(), c[6].toDouble(), c[7], c[8].toLongOrNull(), c[9].toIntOrNull(), c[10] != "false",
                enplanements, year
            )
        }
    }

    /** IATA code to its FAA-style boardings and reporting year, for demo airports with no verified passenger total. */
    fun demoEnplanements(text: String = resource("demo-airport-enplanements.tsv")): Map<String, Pair<Long, Int>> =
        rows(text, 3).mapNotNull { c ->
            val count = c[1].toLongOrNull() ?: return@mapNotNull null
            val year = c[2].toIntOrNull() ?: return@mapNotNull null
            c[0] to (count to year)
        }.toMap()

    /** IATA code to the airport's own reference point; never substitute a city centre. */
    fun airportCoordinates(text: String = resource("demo-airport-coordinates.tsv")): Map<String, Pair<Double, Double>> =
        rows(text, 3).associate { it[0] to (it[1].toDouble() to it[2].toDouble()) }

    private val referencePoints by lazy { airportCoordinates() }

    fun airportPosition(place: DemoPlace): Pair<Double, Double> =
        referencePoints.getValue(requireNotNull(place.iata))

    fun flights(text: String = resource("demo-flights.tsv")): List<DemoFlight> = rows(text, 5).map { c ->
        DemoFlight(c[0], LocalTime.parse(c[1]), c[2], c[3], c[4])
    }

    fun visits(text: String = resource("demo-visits.tsv")): List<DemoVisit> = rows(text, 6).map { c ->
        DemoVisit(c[0].single(), c[1], c[2], c[3].takeIf { it.isNotBlank() }?.let(LocalDate::parse), c[4].takeIf { it.isNotBlank() }?.let(LocalDate::parse), c[5].ifBlank { null })
    }

    fun roadTrips(text: String = resource("demo-road-trips.tsv")): List<DemoRoadTrip> = rows(text, 8).map { c ->
        DemoRoadTrip(
            c[0], LocalDate.parse(c[1]), LocalDate.parse(c[2]), c[3].takeIf { it.isNotBlank() }?.let(LocalTime::parse),
            c[4].takeIf { it.isNotBlank() }?.let(LocalTime::parse), c[5].ifBlank { null }, c[6].ifBlank { null },
            c[7].split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { DemoStop(it.removeSuffix(":transit"), it.endsWith(":transit")) }
        )
    }

    // Independent, small personal-history fixtures for on-demand PR previews. The geographic
    // reference catalogue is intentionally shared with the full demo.
    fun previewFlights(): List<DemoFlight> = flights(resource("preview-flights.tsv"))
    fun previewVisits(): List<DemoVisit> = visits(resource("preview-visits.tsv"))
    fun previewRoadTrips(): List<DemoRoadTrip> = roadTrips(resource("preview-road-trips.tsv"))

    /** Block time: great-circle distance at 830 km/h plus 35 minutes for taxi, climb and approach, rounded to 5 minutes. */
    fun blockMinutes(from: DemoPlace, to: DemoPlace): Long {
        val (fromLat, fromLon) = airportPosition(from)
        val (toLat, toLon) = airportPosition(to)
        val minutes = distanceKm(fromLat, fromLon, toLat, toLon) / 830.0 * 60.0 + 35.0
        return (minutes / 5.0).roundToLong() * 5
    }

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val p1 = lat1 * PI / 180
        val p2 = lat2 * PI / 180
        val dp = p2 - p1
        val dl = (lon2 - lon1) * PI / 180
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * asin(sqrt(a))
    }

    /** Splits tab-separated data rows (comment and blank lines skipped), padding short rows with empty cells up to [minimum]. */
    private fun rows(text: String, minimum: Int): List<List<String>> =
        text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val cells = line.split('\t').map { it.trim() }
            if (cells.size >= minimum) cells else cells + List(minimum - cells.size) { "" }
        }.map { if (it.size < 10 && minimum == 3) it + List(10 - it.size) { "" } else it }.toList()

    private fun resource(name: String): String =
        checkNotNull(LocalDemoData::class.java.classLoader.getResourceAsStream(DIR + name)) { "Missing $DIR$name" }
            .use { String(it.readBytes(), Charsets.UTF_8) }
}
