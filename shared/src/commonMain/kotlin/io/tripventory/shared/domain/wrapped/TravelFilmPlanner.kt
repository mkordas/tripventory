package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDistanceMethodology
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.flight.FlightAirspace
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRoutePredictions
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * Turns the user's own cached records into the legs of a film. Qualification matches the Wrapped video figures: completed and
 * diverted flights (timed or date-only, one per record identifier) and completed trips by ferry, car, motorcycle and helicopter. Repeated routes stay separate legs.
 */
object TravelFilmPlanner {
    /**
     * Stored names of the travel modes that a film can show. HELICOPTER is read by its name, so a trip saved by a newer version
     * is not lost. Every other mode stays out: a wrong vehicle would be a wrong story.
     */
    private val MODES = mapOf("FERRY" to TravelFilmKind.FERRY, "CAR" to TravelFilmKind.CAR, "MOTORCYCLE" to TravelFilmKind.MOTORCYCLE,
        "HELICOPTER" to TravelFilmKind.HELICOPTER)

    /** A null list means that this source has never been read on the device; it is reported, not treated as empty. */
    fun plan(
        timed: List<FlightActivityDto>?,
        dateOnly: List<DateOnlyFlightDto>?,
        trips: List<RoadTripDto>?,
        airports: List<AirportSnapshotEntryDto>,
        countries: List<CountryItemDto>,
        /** The model behind the flight maps. Without it no flight gets a line, see [TravelFilmHistory.routesAvailable]. */
        airspace: FlightAirspace?,
        timedOperator: (FlightActivityDto) -> String? = { it.flight.operatingCarrierCode },
        dateOnlyOperator: (DateOnlyFlightDto) -> String? = { it.carrierCode },
        /** Names the smallest known territory at a place, before anything is compared or counted. */
        unit: (TravelFilmPoint) -> TravelFilmPoint = { it },
        /** The class of the recorded aircraft type, or null when it says nothing. */
        craft: (FlightActivityDto) -> TravelFilmCraft? = { null },
        /** The recorded aircraft and its airline, or null when the type is not known. */
        aircraft: (FlightActivityDto) -> TravelFilmAircraft? = { null },
    ): TravelFilmHistory = read(timed, dateOnly, trips, airports, countries, airspace, timedOperator, dateOnlyOperator, unit, craft, aircraft).first

    /**
     * The film of the flight [id] as the only film of its year. A flight that is planned or in the air has one too: the picture
     * says where it goes and how far, never that it was flown. A cancelled flight has none.
     */
    fun flight(
        id: String,
        timed: List<FlightActivityDto>?,
        dateOnly: List<DateOnlyFlightDto>?,
        airports: List<AirportSnapshotEntryDto>,
        countries: List<CountryItemDto>,
        airspace: FlightAirspace?,
        timedOperator: (FlightActivityDto) -> String? = { it.flight.operatingCarrierCode },
        dateOnlyOperator: (DateOnlyFlightDto) -> String? = { it.carrierCode },
        unit: (TravelFilmPoint) -> TravelFilmPoint = { it },
        /** The class of the recorded aircraft type, or null when it says nothing. */
        craft: (FlightActivityDto) -> TravelFilmCraft? = { null },
        /** The recorded aircraft and its airline, or null when the type is not known. */
        aircraft: (FlightActivityDto) -> TravelFilmAircraft? = { null },
    ): TravelFilmHistory {
        fun status(now: String) = if (now == "DIVERTED") now else "COMPLETED"
        val own = timed.orEmpty().filter { it.id == id && it.status != "CANCELLED" }.map { it.copy(status = status(it.status)) }
        val dated = dateOnly.orEmpty().filter { it.id == id && it.status != "CANCELLED" }.map { it.copy(status = status(it.status)) }
        val flown = read(own, dated, emptyList(), airports, countries, airspace, timedOperator, dateOnlyOperator, unit, craft, aircraft).second
        val films = flown.mapNotNull { (year, flights) -> flights.singleOrNull()?.let { TravelFilmHighlights.single(year, it) }?.let { year to it } }.toMap()
        return TravelFilmHistory(films, routesAvailable = airspace != null)
    }

    private fun read(
        timed: List<FlightActivityDto>?, dateOnly: List<DateOnlyFlightDto>?, trips: List<RoadTripDto>?,
        airports: List<AirportSnapshotEntryDto>, countries: List<CountryItemDto>, airspace: FlightAirspace?,
        timedOperator: (FlightActivityDto) -> String?, dateOnlyOperator: (DateOnlyFlightDto) -> String?,
        unit: (TravelFilmPoint) -> TravelFilmPoint, craft: (FlightActivityDto) -> TravelFilmCraft?,
        aircraft: (FlightActivityDto) -> TravelFilmAircraft?,
    ): Pair<TravelFilmHistory, Map<Int, List<TravelFilmFlight>>> {
        val places = Places(airports, countries, airspace, unit)
        val records = ArrayList<Record>()
        var undated = 0
        val undatedCodes = HashSet<String>()
        val flights = LinkedHashMap<String, Record>()
        fun flight(id: String, order: Order?, originCode: String, destinationCode: String?, operator: String?, flownOn: LocalDate? = order?.from,
                   minutes: Long? = null, craft: TravelFilmCraft? = null, aircraft: TravelFilmAircraft? = null, type: String? = null) {
            if (order == null) { undated++; undatedCodes += listOfNotNull(originCode, destinationCode); return }
            val old = flights[id]
            if (old == null || id.isBlank()) {
                val record = Record(order, listOf(Ends(originCode, destinationCode, operator, flownOn, order.until, minutes, craft, aircraft, type)), emptyList())
                if (id.isBlank()) records += record else flights[id] = record
                return
            }
            // The same record in both caches: one journey. Where the copies disagree, nothing is claimed.
            val ends = old.codes.single()
            flights[id] = old.copy(codes = listOf(ends.copy(
                from = ends.from.takeIf { it == originCode }, to = ends.to.takeIf { it == destinationCode },
                operator = ends.operator.takeIf { it == operator },
            )))
        }
        for (item in timed.orEmpty()) if (item.status == "COMPLETED" || item.status == "DIVERTED") {
            val departure = item.flight.scheduledDeparture
            val day = day(departure.localDateTime)
            val actual = item.actualDeparture?.instantUtc?.let(::instant) ?: instant(departure.instantUtc)
            flight(item.id, day?.let { Order(actual ?: start(it), it, it, timed = actual != null, item.createdAt, item.id) },
                item.flight.originIata, item.actualDestinationIata ?: item.flight.destinationIata.takeIf { item.status != "DIVERTED" },
                timedOperator(item), day(item.actualDeparture?.localDateTime) ?: day, minutes(item), craft(item), aircraft(item),
                item.flight.aircraftTypeCode?.trim()?.uppercase()?.takeIf(TravelFilmFile.AIRCRAFT_TYPE::matches))
        }
        for (item in dateOnly.orEmpty()) if (item.status == "COMPLETED" || item.status == "DIVERTED") {
            val from = day(item.departureDate ?: item.departureSpanStart)
            val until = item.departureDate?.let { from } ?: day(item.departureSpanEnd) ?: from
            flight(item.id, from?.let { Order(start(it), it, until ?: it, timed = false, item.createdAt, item.id) },
                item.originIata, if (item.status == "DIVERTED") item.actualDestinationIata else item.destinationIata, dateOnlyOperator(item))
        }
        records += flights.values
        for (trip in trips.orEmpty().distinctBy { it.id }) if (trip.status == "COMPLETED") {
            val legs = tripLegs(MODES[trip.travelMode] ?: continue, trip, places).ifEmpty { null } ?: continue
            val order = tripOrder(trip)
            if (order == null) undated++ else records += Record(order, emptyList(), legs)
        }
        val flown = HashMap<Int, List<TravelFilmFlight>>()
        val films = records.groupBy { it.order.from.year }.filterKeys { it in 1900..2100 }.mapValues { (year, group) ->
            val sorted = group.sortedWith(compareBy({ it.order.at }, { !it.order.timed }, { it.order.createdAt }, { it.order.id }))
            val inYear = ArrayList<TravelFilmFlight>()
            val legs = sorted.flatMap { r ->
                r.legs + r.codes.map { ends ->
                    val leg = places.flightLeg(ends)
                    val (from, until) = r.order.from to r.order.until
                    val month = from.month.ordinal + 1
                    val flight = TravelFilmFlight(leg, ends.from, ends.to, month.takeIf { from.month == until.month && from.year == until.year },
                        from.day.takeIf { from == until }, ends.minutes)
                    inYear += flight
                    flight.coded
                }
            }
            flown[year] = inYear
            TravelFilmData(year, legs, approximate(sorted.map { it.order }))
        }
        return TravelFilmHistory(films, undated, flightsAvailable = timed != null && dateOnly != null, ferriesAvailable = trips != null, routesAvailable = airspace != null,
            highlights = TravelFilmHighlights.plan(films, flown, undatedCodes)) to flown
    }

    private data class Order(val at: Instant, val from: LocalDate, val until: LocalDate, val timed: Boolean, val createdAt: String, val id: String)
    private data class Ends(val from: String?, val to: String?, val operator: String?, val on: LocalDate?, val until: LocalDate?, val minutes: Long? = null, val craft: TravelFilmCraft? = null, val aircraft: TravelFilmAircraft? = null, val type: String? = null)
    private data class Record(val order: Order, val codes: List<Ends>, val legs: List<TravelFilmLeg>)

    /** Dates alone order a year as long as no other journey can fall into the same span. */
    private fun approximate(orders: List<Order>): Boolean {
        for ((i, a) in orders.withIndex()) {
            if (a.timed) continue
            for ((j, b) in orders.withIndex()) if (i != j && a.from <= b.until && b.from <= a.until) return true
        }
        return false
    }

    /** Gate to gate from two recorded or two scheduled times; a diverted flight has no scheduled time at its real destination. */
    private fun minutes(item: FlightActivityDto): Long? {
        fun between(from: String?, to: String?): Long? {
            val start = from?.let(::instant) ?: return null
            val end = to?.let(::instant) ?: return null
            return (end - start).inWholeMinutes.takeIf { it > 0 }
        }
        return between(item.actualDeparture?.instantUtc, item.actualArrival?.instantUtc)
            ?: if (item.status == "DIVERTED") null else between(item.flight.scheduledDeparture.instantUtc, item.flight.scheduledArrival.instantUtc)
    }

    private fun day(text: String?): LocalDate? = text?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
    private fun instant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
    private fun start(day: LocalDate): Instant = Instant.fromEpochSeconds(day.toEpochDays() * 86_400L)

    private fun tripOrder(trip: RoadTripDto): Order? {
        val zone = trip.timeZoneId?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        val day = day(trip.startsOn) ?: day(trip.startedAt) ?: return null
        val time = trip.startTime?.let { t -> runCatching { LocalDateTime.parse("${day}T${t.take(5)}") }.getOrNull() }
        val at = trip.startedAt?.let(::instant) ?: if (time != null && zone != null) time.toInstant(zone) else null
        return Order(at ?: start(day), day, day, at != null, trip.createdAt, trip.id)
    }

    /** A crossing with an unknown port is still a crossing; a drive or helicopter ride without two places has no leg to show. */
    private fun tripLegs(kind: TravelFilmKind, trip: RoadTripDto, places: Places): List<TravelFilmLeg> {
        val stops = trip.cityStops.sortedBy { it.ordinal }.map(places::stop)
        val recorded = trip.trackPoints.sortedBy { it.sequenceNo }
            .filter { it.latitude.isFinite() && it.longitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
            .map { TravelFilmTrackPoint(it.latitude, it.longitude) }.let(::thin)
        val measured = trip.distanceKm?.takeIf { it.isFinite() && it >= 0 && trip.distanceMethodology == RoadTripDistanceMethodology.GPS_TRACK }
        if (stops.size <= 2) {
            if (kind != TravelFilmKind.FERRY && stops.size < 2 && recorded.size < 2) return emptyList()
            // One way: the recording, when there is one, describes exactly this leg.
            val track = recorded.takeIf { it.size >= 2 }.orEmpty()
            fun end(stop: TravelFilmPoint?, at: TravelFilmTrackPoint?): TravelFilmPoint {
                val known = stop ?: TravelFilmPoint.UNKNOWN
                return if (known.coordinate != null || at == null) known else known.copy(latitude = at.latitude, longitude = at.longitude)
            }
            val from = end(stops.getOrNull(0), track.firstOrNull())
            val to = end(stops.getOrNull(1), track.lastOrNull())
            return listOf(TravelFilmLeg(kind, from, to, measured ?: estimate(from, to), measured == null, track))
        }
        // The recording covers the whole trip, so the single hops between its stops stay estimates.
        return stops.zipWithNext { a, b -> TravelFilmLeg(kind, a, b, estimate(a, b)) }
    }

    private fun thin(points: List<TravelFilmTrackPoint>): List<TravelFilmTrackPoint> {
        val max = TravelFilmFile.MAX_TRACK_POINTS
        if (points.size <= max) return points
        return List(max) { points[(it.toLong() * (points.size - 1) / (max - 1)).toInt()] }
    }

    /** A line back to the same point has no meaningful length. */
    private fun estimate(from: TravelFilmPoint, to: TravelFilmPoint): Double? = travelFilmGreatCircleKm(from, to)?.takeIf { it > 0.0 }

    private class Places(airports: List<AirportSnapshotEntryDto>, countries: List<CountryItemDto>, private val airspace: FlightAirspace?, private val unit: (TravelFilmPoint) -> TravelFilmPoint) {
        private val predictions = FlightRoutePredictions(airspace)
        private val byIata = airports.groupBy { it.iataCode }.mapNotNull { (code, same) -> same.singleOrNull()?.let { code to it } }.toMap()
        private val byName = countries.groupBy { it.name.trim().lowercase() }.mapNotNull { (name, same) -> same.singleOrNull()?.let { name to it } }.toMap()

        fun flightLeg(ends: Ends): TravelFilmLeg {
            val from = airport(ends.from)
            val to = airport(ends.to)
            val leg = TravelFilmLeg(TravelFilmKind.FLIGHT, from, to, estimate(from, to), craft = ends.craft?.takeIf { it.kind == TravelFilmKind.FLIGHT },
                aircraft = ends.aircraft, aircraftType = (ends.aircraft?.type ?: ends.type)?.takeIf(TravelFilmFile.AIRCRAFT_TYPE::matches))
            val a = from.coordinate ?: return leg
            val b = to.coordinate ?: return leg
            if (airspace == null) return leg.copy(routeWithheld = true)
            val origin = ends.from.orEmpty().trim().uppercase()
            val destination = ends.to.orEmpty().trim().uppercase()
            if (origin == destination) return leg
            val input = FlightRouteInput("COMPLETED", origin, destination, departureDate = ends.on,
                operatorCode = ends.operator, departureSpanEnd = ends.until?.takeIf { ends.on != null && it > ends.on })
            val path = predictions.canonicalPath(input, origin, destination, a, b) ?: return leg
            if (path.isEmpty()) return leg.copy(routeWithheld = true)
            val points = (if (origin > destination) path.asReversed() else path).map { TravelFilmTrackPoint(it.latitude, it.longitude) }
            return leg.copy(track = thin(points))
        }

        /** A code shared by several airports names none of them: the code stays, the position does not. */
        private fun airport(code: String?): TravelFilmPoint {
            if (code == null) return TravelFilmPoint.UNKNOWN
            val entry = byIata[code] ?: return TravelFilmPoint(name = code.takeIf { it.isNotBlank() })
            return point(entry.cityName?.takeIf { it.isNotBlank() } ?: entry.name.takeIf { it.isNotBlank() } ?: code,
                entry.countryName, entry.latitude, entry.longitude)
        }

        fun stop(stop: RoadTripCityStopDto): TravelFilmPoint =
            point(stop.cityName.takeIf { it.isNotBlank() }, stop.countryNames.singleOrNull(), stop.latitude, stop.longitude)

        private fun point(name: String?, country: String?, latitude: Double?, longitude: Double?): TravelFilmPoint {
            val known = country?.takeIf { it.isNotBlank() }
            val item = known?.let { byName[it.trim().lowercase()] }
            val at = io.tripventory.shared.domain.GeoCoordinate.fromNullable(latitude, longitude)
            return unit(TravelFilmPoint(name, known, item?.mapKey, item?.flagEmoji, item?.flagAssetKey, at?.latitude, at?.longitude))
        }
    }
}
