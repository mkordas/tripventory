package io.tripventory.shared.marginalia

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.journey.JourneyAirport
import io.tripventory.shared.domain.journey.JourneyFacts
import io.tripventory.shared.domain.journey.JourneyFlight
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * The 47 Marginalia facts of `TV-383` (manifest `catalogue/marginalia.json`), computed purely from [JourneyFacts] plus
 * [MarginaliaCatalogueValues]. A fact appears only when its `showWhen` holds and every input is known; nothing is estimated.
 * Timed-only facts (time aloft, watch shift, night share) ignore `DATE_ONLY` flights and carry a `timedShare` note saying so.
 * Order: interleave editorially ranked groups, then editorial impact and stable manifest order. Ratios remain descriptive only.
 */
object MarginaliaEngine {
    /** Manifest order; the group of each fact is part of the manifest and checked against it by a test. */
    val SPEC: List<Pair<String, MarginGroup>> = listOf(
        "EARTH_LAPS" to MarginGroup.DISTANCE, "MOON_WAY" to MarginGroup.DISTANCE, "LIGHT_SECONDS" to MarginGroup.DISTANCE,
        "TIME_ALOFT" to MarginGroup.TIME, "CLOCK_SHIFT" to MarginGroup.TIME, "DATE_LINE" to MarginGroup.TIME,
        "EQUATOR_CROSSINGS" to MarginGroup.DISTANCE, "TAKEOFF_RHYTHM" to MarginGroup.TIME,
        "LONGER_THAN_EARTH" to MarginGroup.DISTANCE, "SHORTER_THAN_MARATHON" to MarginGroup.DISTANCE,
        "NIGHT_SHARE" to MarginGroup.TIME, "FAVOURITE_WEEKDAY" to MarginGroup.TIME, "BUSIEST_DAY" to MarginGroup.TIME,
        "RAREST_AIRFRAME" to MarginGroup.AIRCRAFT, "PROPELLERS" to MarginGroup.AIRCRAFT, "MANUFACTURERS" to MarginGroup.AIRCRAFT,
        "VANISHED_AIRPORTS" to MarginGroup.VAULT, "GHOST_CODE" to MarginGroup.VAULT,
        "QUIETEST_RUNWAY" to MarginGroup.AIRPORTS, "CHANGED_PLANES_ONLY" to MarginGroup.AIRPORTS, "DIVERSIONS" to MarginGroup.AIRPORTS,
        "ALPHABET_PROGRESS" to MarginGroup.AIRPORTS, "RUNWAY_ALTITUDE" to MarginGroup.AIRPORTS,
        "ONE_WAY_ROUTES" to MarginGroup.AIRPORTS,
        "PERSONAL_HUB" to MarginGroup.AIRPORTS,
        "CALENDAR_COLLECTION" to MarginGroup.TIME,
        "LAST_TICKET" to MarginGroup.VAULT,
        "RARE_FLEET" to MarginGroup.AIRCRAFT,
        "REPEAT_ROUTE" to MarginGroup.AIRPORTS,
        "NEXT_DAY_ARRIVAL" to MarginGroup.TIME,
        "ALPHABET_TWINS" to MarginGroup.AIRPORTS,
        "TIME_TRAVELLER" to MarginGroup.TIME,
        "LEAP_DAY" to MarginGroup.TIME,
        "ALMOST_ANTIPODES" to MarginGroup.DISTANCE,
        "FOUR_CORNERS_OF_EARTH" to MarginGroup.AIRPORTS,
        "POLE_TO_POLE" to MarginGroup.DISTANCE,
        "LATITUDE_TWINS" to MarginGroup.DISTANCE,
        "MIRROR_AIRPORTS" to MarginGroup.DISTANCE,
        "LONELY_AIRPORT" to MarginGroup.AIRPORTS,
        "AIRPORT_SCRABBLE" to MarginGroup.AIRPORTS,
        "ONE_LETTER_APART" to MarginGroup.AIRPORTS,
        "AIRPORT_WORDSMITH" to MarginGroup.AIRPORTS,
        "BOOMERANG" to MarginGroup.AIRPORTS,
        "ISLAND_HOPPER" to MarginGroup.AIRPORTS,
        "TWO_WORLDS_ONE_CITY" to MarginGroup.AIRPORTS,
        "LONGITUDE_TWINS" to MarginGroup.DISTANCE,
        "DIAGONAL_EARTH" to MarginGroup.DISTANCE,
    )

    const val EARTH_CIRCUMFERENCE_KM = 40_075.0
    const val EARTH_DIAMETER_KM = 12_742.0
    const val MOON_KM = 384_400.0
    const val LIGHT_KM_PER_S = 299_792.458
    const val MARATHON_KM = 42.195

    fun facts(facts: JourneyFacts, values: MarginaliaCatalogueValues): List<MarginFact> {
        if (facts.flights.isEmpty()) return emptyList()
        val c = Computation(facts.flights, facts, values)
        val all = listOfNotNull(
            c.earthLaps(), c.moonWay(), c.lightSeconds(), c.timeAloft(), c.clockShift(), c.dateLine(), c.equator(), c.takeoffRhythm(),
            c.longest(), c.shortest(), c.nightShare(), c.favouriteWeekday(), c.busiestDay(), c.rarestAirframe(), c.propellers(),
            c.manufacturers(), c.vanished(), c.ghostCode(), c.quietest(), c.changedPlanes(), c.diversions(), c.alphabet(), c.altitude(),
            c.oneWayRoutes(), c.personalHub(), c.calendarCollection(), c.lastTicket(), c.rareFleet(), c.repeatRoute(), c.nextDayArrival(),
            c.alphabetTwins(), c.timeTraveller(), c.leapDay(),
            c.spatialDiscoveries().getOrNull(0), c.fourCorners(), c.poleToPole(),
            c.spatialDiscoveries().getOrNull(1), c.spatialDiscoveries().getOrNull(2), c.spatialDiscoveries().getOrNull(3),
            c.scrabble(), c.oneLetterApart(), c.wordsmith(), c.boomerang(), c.islandHopper(),
            c.twoWorldsOneCity(), c.spatialDiscoveries().getOrNull(4), c.diagonalEarth(),
        )
        val position = SPEC.indices.associateBy { SPEC[it].first }
        val indexInGroup = HashMap<String, Int>()
        val counters = HashMap<MarginGroup, Int>()
        // Editorial impact is comparable across groups; raw threshold ratios are not.
        val editorial = listOf("TWO_WORLDS_ONE_CITY", "ALMOST_ANTIPODES", "LONGITUDE_TWINS", "DIAGONAL_EARTH", "FOUR_CORNERS_OF_EARTH", "AIRPORT_SCRABBLE", "ISLAND_HOPPER", "BOOMERANG", "TIME_TRAVELLER", "ALPHABET_TWINS", "LEAP_DAY", "GHOST_CODE", "VANISHED_AIRPORTS", "LAST_TICKET", "RAREST_AIRFRAME",
            "EARTH_LAPS", "SHORTER_THAN_MARATHON", "CLOCK_SHIFT", "QUIETEST_RUNWAY", "DIVERSIONS",
            "RARE_FLEET", "MOON_WAY", "PERSONAL_HUB", "CALENDAR_COLLECTION")
        val priority = editorial.withIndex().associate { it.value to it.index }
        SPEC.sortedBy { priority[it.first] ?: editorial.size + position.getValue(it.first) }
            .forEach { (id, group) -> indexInGroup[id] = counters.getOrElse(group) { 0 }.also { counters[group] = it + 1 } }
        return all.sortedWith(
            compareBy<MarginFact> { indexInGroup.getValue(it.id) }
                .thenBy { priority[it.id] ?: editorial.size + position.getValue(it.id) }
        )
    }

    private class Computation(val flights: List<JourneyFlight>, val facts: JourneyFacts, val v: MarginaliaCatalogueValues) {
        // Repeated routes dominate large flight logs. Cache exact coordinate pairs (not airport IDs,
        // which may have historical coordinate changes). Keep direction and null results intact.
        private data class Coordinates(val lat: Double?, val lon: Double?)
        private data class Leg(val from: Coordinates, val to: Coordinates)
        private fun coordinates(a: JourneyAirport) = Coordinates(a.latitude, a.longitude)
        private fun leg(f: JourneyFlight) = Leg(coordinates(f.departure.airport), coordinates(f.arrival.airport))
        private val distances = HashMap<Leg, Double?>()
        private val kmByFlight: Map<String, Double> = buildMap {
            for (f in flights) {
                val key = leg(f)
                val distance = if (distances.containsKey(key)) distances[key] else
                    FlightDistanceCalculator.tryGreatCircleKm(key.from.lat, key.from.lon, key.to.lat, key.to.lon)
                        .also { distances[key] = it }
                if (distance != null) put(f.segmentId, distance)
            }
        }
        private val antimeridianByLeg = HashMap<Leg, Boolean>()
        private val parsedOffsets = HashMap<String?, Int?>()
        private fun cachedOffset(text: String?): Int? =
            if (parsedOffsets.containsKey(text)) parsedOffsets[text] else offsetMinutes(text).also { parsedOffsets[text] = it }
        // MONTH/YEAR endpoints encode interval bounds, never a particular day of travel.
        private val dayFlights = flights.filter { it.precision == FlightPrecision.TIMED || it.precision == FlightPrecision.DATE_ONLY }
        private val measured = flights.filter { it.segmentId in kmByFlight }
        private fun km(f: JourneyFlight) = kmByFlight.getValue(f.segmentId)
        private val totalKm = kmByFlight.values.sum()
        private val airports: List<JourneyAirport> = buildList {
            val seen = HashSet<String>()
            for (f in flights) {
                if (seen.add(f.departure.airport.airportId)) add(f.departure.airport)
                if (seen.add(f.arrival.airport.airportId)) add(f.arrival.airport)
            }
        }

        private fun fact(id: String, values: Map<String, MarginValue>, evidence: List<MarginEvidence>, ratio: Double, variant: String? = null, notes: List<MarginNote> = emptyList()) =
            MarginFact(id, SPEC.first { it.first == id }.second, values, evidence.distinct().take(3), variant, notes, ratio)

        /** Sentences about a count have a `.one` template for exactly one, so no language says "1 times". */
        private fun oneIf(n: Int): String? = if (n == 1) "one" else null
        private fun flightEv(list: List<JourneyFlight>) = list.take(3).map { MarginEvidence(EvidenceKind.FLIGHT, it.segmentId) }
        private fun airportEv(list: List<JourneyAirport>) = list.take(3).map { MarginEvidence(EvidenceKind.AIRPORT, it.airportId) }
        private fun code(a: JourneyAirport) = a.iataOnDate ?: a.currentIata ?: a.ident ?: a.airportId
        private fun route(f: JourneyFlight) = "${code(f.departure.airport)}–${code(f.arrival.airport)}"
        /** Stable sortedWith(order).take(3) without sorting the entire flight history. */
        private fun <T> List<T>.firstThree(order: Comparator<T>): List<T> {
            val best = ArrayList<T>(3)
            for (item in this) {
                var index = best.size
                while (index > 0 && order.compare(item, best[index - 1]) < 0) index--
                if (index == 3) continue
                if (best.size == 3) best.removeAt(2)
                best.add(index, item)
            }
            return best
        }

        private val measuredLongestFirst by lazy { measured.firstThree(compareByDescending<JourneyFlight> { km(it) }.thenBy { it.segmentId }) }

        fun earthLaps(): MarginFact? {
            val laps = totalKm / EARTH_CIRCUMFERENCE_KM
            if (laps < 0.25) return null
            return fact("EARTH_LAPS", mapOf("km" to MarginValue.Distance(totalKm), "laps" to MarginValue.Number(rnd(laps, 1), 1)), distanceEv(), laps / 0.25, notes = distanceNotes())
        }

        fun moonWay(): MarginFact? {
            val pct = totalKm / MOON_KM * 100
            if (pct < 10) return null
            val shown = if (pct < 100 && pct >= 99.5) 99.0 else if (pct < 200 && pct >= 199.5) 199.0 else half(pct)
            val variant = when { pct >= 200 -> "moonback"; pct >= 100 -> "moon"; else -> null }
            return fact("MOON_WAY", mapOf("pct" to MarginValue.Number(shown)), distanceEv(), pct / 10, variant, distanceNotes())
        }

        fun lightSeconds(): MarginFact? {
            if (totalKm < 10_000) return null
            val s = totalKm / LIGHT_KM_PER_S
            val decimals = if (s < 1) 3 else 2
            return fact("LIGHT_SECONDS", mapOf("s" to MarginValue.Number(rnd(s, decimals), decimals)), distanceEv(), totalKm / 10_000, notes = distanceNotes())
        }

        private data class Block(val flight: JourneyFlight, val ms: Long)

        private val timedBlocks = flights.filter { it.precision == FlightPrecision.TIMED }.mapNotNull { f ->
            val d = f.departure.utcMs ?: return@mapNotNull null
            val a = f.arrival.utcMs ?: return@mapNotNull null
            if (a > d) Block(f, a - d) else null
        }

        private fun distanceNotes() = if (measured.size < flights.size) listOf(MarginNote("distanceShare", measured.size, flights.size)) else emptyList()
        private fun distanceEv() = flightEv(measuredLongestFirst)
        private fun share(used: Int) = listOf(MarginNote("timedShare", used, flights.size))

        fun timeAloft(): MarginFact? {
            val blocks = timedBlocks
            val hours = blocks.sumOf { it.ms } / 3_600_000.0
            if (hours < 24) return null
            val whole = floor(hours).toInt()
            return fact(
                "TIME_ALOFT", mapOf("days" to MarginValue.Number((whole / 24).toDouble()), "hours" to MarginValue.Number((whole % 24).toDouble())),
                flightEv(blocks.firstThree(compareByDescending { it.ms }).map { it.flight }), hours / 24, notes = share(blocks.size),
            )
        }

        fun clockShift(): MarginFact? {
            val shifts = flights.filter { it.precision == FlightPrecision.TIMED }.mapNotNull { f ->
                val d = cachedOffset(f.departure.utcOffset) ?: return@mapNotNull null
                val a = cachedOffset(f.arrival.utcOffset) ?: return@mapNotNull null
                f to abs(a - d)
            }
            val hours = shifts.sumOf { it.second } / 60.0
            if (hours < 12) return null
            return fact("CLOCK_SHIFT", mapOf("h" to MarginValue.Number(rnd(hours, 1), 1)), flightEv(shifts.firstThree(compareByDescending { it.second }).map { it.first }), hours / 12, notes = share(shifts.size))
        }

        fun dateLine(): MarginFact? {
            val crossing = measured.filter { f -> antimeridianByLeg.getOrPut(leg(f)) { crossesAntimeridian(f) } }
            if (crossing.isEmpty()) return null
            return fact("DATE_LINE", mapOf("n" to num(crossing.size)), flightEv(crossing), crossing.size.toDouble(), oneIf(crossing.size), distanceNotes())
        }

        fun equator(): MarginFact? {
            val crossing = flights.filter {
                val a = it.departure.airport.latitude ?: return@filter false
                val b = it.arrival.airport.latitude ?: return@filter false
                (a > 0 && b < 0) || (a < 0 && b > 0)
            }
            if (crossing.isEmpty()) return null
            return fact("EQUATOR_CROSSINGS", mapOf("n" to num(crossing.size)), flightEv(crossing), crossing.size.toDouble(), oneIf(crossing.size))
        }

        fun takeoffRhythm(): MarginFact? {
            val n = flights.size
            if (n < 10) return null
            val first = dayFlights.minOfOrNull { it.departure.localDate } ?: return null
            if (flights.any { it.departure.localDate < first }) return null
            val days = first.daysUntil(v.today)
            if (days <= 0) return null
            val d = days.toDouble() / n
            val decimals = if (d < 10) 1 else 0
            return fact(
                "TAKEOFF_RHYTHM", mapOf("n" to num(n), "year" to MarginValue.Text(first.year.toString()), "d" to MarginValue.Number(rnd(d, decimals), decimals)),
                flightEv(flights.firstThree(compareBy { it.departure.localDate })), n / 10.0,
            )
        }

        fun longest(): MarginFact? {
            val f = measuredLongestFirst.firstOrNull() ?: return null
            val km = km(f)
            if (km < 6_000) return null
            val wide = km > EARTH_DIAMETER_KM
            val values = mutableMapOf<String, MarginValue>("route" to MarginValue.Text(route(f)))
            if (!wide) values["pct"] = MarginValue.Number(half(km / EARTH_DIAMETER_KM * 100))
            return fact("LONGER_THAN_EARTH", values, flightEv(listOf(f)), km / 6_000, if (wide) null else "pct")
        }

        fun shortest(): MarginFact? {
            val f = measured.filter { km(it) > 0 }.minWithOrNull(compareBy<JourneyFlight> { km(it) }.thenBy { it.segmentId }) ?: return null
            val km = km(f)
            if (km >= MARATHON_KM) return null
            return fact("SHORTER_THAN_MARATHON", mapOf("route" to MarginValue.Text(route(f)), "km" to MarginValue.Distance(km)), flightEv(listOf(f)), MARATHON_KM / km)
        }

        fun nightShare(): MarginFact? {
            val timed = flights.filter { it.precision == FlightPrecision.TIMED }.mapNotNull { f ->
                val utc = f.departure.utcMs ?: return@mapNotNull null
                val off = cachedOffset(f.departure.utcOffset) ?: return@mapNotNull null
                f to ((((utc / 60_000 + off) % 1_440) + 1_440) % 1_440).toInt() / 60
            }
            if (timed.size < 5) return null
            val night = timed.filter { it.second >= 22 || it.second < 5 }
            val pct = night.size * 100.0 / timed.size
            if (pct < 20) return null
            return fact("NIGHT_SHARE", mapOf("pct" to MarginValue.Number(half(pct))), flightEv(night.map { it.first }), pct / 20, notes = share(timed.size))
        }

        fun favouriteWeekday(): MarginFact? {
            if (dayFlights.size != flights.size) return null // the percentage describes all departures
            val n = flights.size
            if (n < 10) return null
            val counts = flights.groupBy { it.departure.localDate.dayOfWeek.isoDayNumber }.mapValues { it.value.size }
            val top = counts.values.max()
            val leaders = counts.filterValues { it == top }.keys
            if (leaders.size != 1) return null // a tie has no single favourite; say nothing rather than pick one
            val day = leaders.single()
            val pct = top * 100.0 / n
            if (pct < 25) return null
            return fact(
                "FAVOURITE_WEEKDAY", mapOf("weekday" to MarginValue.Weekday(day), "pct" to MarginValue.Number(half(pct))),
                flightEv(flights.filter { it.departure.localDate.dayOfWeek.isoDayNumber == day }), pct / 25,
            )
        }

        fun busiestDay(): MarginFact? {
            val byDay = dayFlights.groupBy { it.departure.localDate }
            val best = byDay.entries.maxWithOrNull(compareBy<Map.Entry<LocalDate, List<JourneyFlight>>> { it.value.size }.thenByDescending { it.key }) ?: return null
            if (best.value.size < 3) return null
            return fact("BUSIEST_DAY", mapOf("n" to num(best.value.size), "date" to MarginValue.Date(best.key)), flightEv(best.value), best.value.size / 3.0)
        }

        fun rarestAirframe(): MarginFact? {
            val typed = flights.filter { (it.aircraft?.produced ?: 0) > 0 }
            val rarest = typed.minWithOrNull(compareBy<JourneyFlight> { it.aircraft!!.produced }.thenBy { it.aircraft!!.icao }.thenBy { it.segmentId }) ?: return null
            val type = rarest.aircraft!!
            val produced = type.produced!!
            if (produced > 500) return null
            val name = v.aircraftNames[type.icao] ?: type.icao
            return fact(
                "RAREST_AIRFRAME", mapOf("type" to MarginValue.Text(name), "produced" to num(produced)),
                flightEv(typed.filter { it.aircraft!!.icao == type.icao }), 500.0 / produced.coerceAtLeast(1),
            )
        }

        fun propellers(): MarginFact? {
            val props = flights.filter {
                val propulsion = it.aircraft?.propulsion?.uppercase()
                propulsion == "TURBOPROP" || propulsion == "PISTON"
            }
            if (props.isEmpty()) return null
            return fact("PROPELLERS", mapOf("n" to num(props.size)), flightEv(props), props.size.toDouble(), oneIf(props.size))
        }

        fun manufacturers(): MarginFact? {
            val firstByMaker = LinkedHashMap<String, JourneyFlight>()
            flights.forEach { f -> f.aircraft?.manufacturer?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.lowercase() !in firstByMaker) firstByMaker[it.lowercase()] = f } }
            if (firstByMaker.size < 4) return null
            return fact("MANUFACTURERS", mapOf("n" to num(firstByMaker.size)), flightEv(firstByMaker.values.toList()), firstByMaker.size / 4.0)
        }

        fun vanished(): MarginFact? {
            val gone = LinkedHashMap<String, JourneyAirport>()
            for (f in flights) for ((airport, date) in listOf(f.departure.airport to f.departure.localDate, f.arrival.airport to f.arrival.localDate)) {
                val closed = airport.closedOn ?: continue
                val latest = when (f.precision) {
                    FlightPrecision.MONTH, FlightPrecision.YEAR -> f.arrival.localDate
                    else -> date
                }
                if (closed <= v.today && latest < closed && airport.airportId !in gone) gone[airport.airportId] = airport
            }
            if (gone.isEmpty()) return null
            return fact("VANISHED_AIRPORTS", mapOf("n" to num(gone.size)), airportEv(gone.values.toList()), gone.size.toDouble(), oneIf(gone.size))
        }

        fun ghostCode(): MarginFact? {
            val matches = dayFlights.filter { f ->
                val a = f.arrival.airport
                a.iataOnDate != null && a.currentCodeHolderId != null && a.currentCodeHolderId != a.airportId
            }.sortedWith(compareBy<JourneyFlight> { it.arrival.localDate }.thenBy { it.segmentId })
                .distinctBy { it.arrival.airport.airportId to it.arrival.airport.iataOnDate }
            val f = matches.firstOrNull() ?: return null
            if (matches.size > 1) return fact("GHOST_CODE", mapOf("n" to num(matches.size)), flightEv(matches), matches.size.toDouble(), "multiple")
            val a = f.arrival.airport
            val old = v.airportNames[a.airportId] ?: a.ident ?: a.airportId
            return fact(
                "GHOST_CODE", mapOf("year" to MarginValue.Text(f.arrival.localDate.year.toString()), "code" to MarginValue.Text(a.iataOnDate!!), "oldName" to MarginValue.Text(old)),
                flightEv(listOf(f)) + airportEv(listOf(a)), 1.0,
            )
        }

        fun quietest(): MarginFact? {
            val a = airports.filter { (it.annualPassengers ?: 0) > 0 }
                .minWithOrNull(compareBy<JourneyAirport> { it.annualPassengers }.thenBy { it.airportId }) ?: return null
            val pax = a.annualPassengers!!
            if (pax >= 100_000) return null
            return fact(
                "QUIETEST_RUNWAY", mapOf("pax" to num(twoSignificant(pax)), "airport" to MarginValue.Text(v.airportNames[a.airportId] ?: code(a))),
                airportEv(listOf(a)), 100_000.0 / pax,
            )
        }

        fun changedPlanes(): MarginFact? {
            val counted = facts.presence.mapTo(HashSet()) { it.countryId }
            // A country hidden by the user's lens can still have a qualifying stay.
            flights.filter { it.landing == LandingClass.STAY }.mapNotNullTo(counted) { v.airportCountryIds[it.arrival.airport.airportId] }
            val countries = mutableSetOf<String>()
            for (f in flights) {
                if (f.landing != LandingClass.TRANSIT) continue
                val country = v.airportCountryIds[f.arrival.airport.airportId] ?: continue
                if (country !in counted) countries += country
            }
            if (countries.isEmpty()) return null
            return fact("CHANGED_PLANES_ONLY", mapOf("n" to num(countries.size)), countries.sorted().take(3).map { MarginEvidence(EvidenceKind.COUNTRY, it) }, countries.size.toDouble(), oneIf(countries.size))
        }

        fun diversions(): MarginFact? {
            val d = flights.filter { it.diverted }
            if (d.isEmpty()) return null
            return fact("DIVERSIONS", mapOf("n" to num(d.size)), flightEv(d), d.size.toDouble(), oneIf(d.size))
        }

        fun alphabet(): MarginFact? {
            val covered = mutableSetOf<Char>()
            val firstWithLetter = LinkedHashMap<Char, JourneyAirport>()
            for (f in flights) for (a in listOf(f.departure.airport, f.arrival.airport)) {
                val letter = a.iataOnDate?.firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: continue
                covered += letter
                if (letter !in firstWithLetter) firstWithLetter[letter] = a
            }
            if (covered.size < 15) return null
            val missing = ('A'..'Z').filter { it !in covered }
            return fact(
                "ALPHABET_PROGRESS", mapOf("n" to num(covered.size), "letters" to MarginValue.Text(missing.joinToString(", "))),
                airportEv(firstWithLetter.values.toList()), covered.size / 15.0, if (covered.size == 26) "complete" else null,
            )
        }


        private val distinctRoutes by lazy {
            flights.filter { it.departure.airport.airportId != it.arrival.airport.airportId }
                .groupBy { it.departure.airport.airportId to it.arrival.airport.airportId }
        }

        fun oneWayRoutes(): MarginFact? {
            val unmatched = distinctRoutes.filterKeys { (a, b) -> (b to a) !in distinctRoutes }
            if (unmatched.size < 5) return null
            return fact("ONE_WAY_ROUTES", mapOf("n" to num(unmatched.size)),
                flightEv(unmatched.entries.sortedWith(compareBy<Map.Entry<Pair<String, String>, List<JourneyFlight>>> { it.key.first }.thenBy { it.key.second }).take(3).map { it.value.first() }),
                unmatched.size / 5.0)
        }

        fun personalHub(): MarginFact? {
            val neighbors = mutableMapOf<String, MutableSet<String>>()
            for ((a, b) in distinctRoutes.keys) {
                neighbors.getOrPut(a) { mutableSetOf() }.add(b)
                neighbors.getOrPut(b) { mutableSetOf() }.add(a)
            }
            val hub = neighbors.entries.sortedWith(compareByDescending<Map.Entry<String, MutableSet<String>>> { it.value.size }.thenBy { it.key }).firstOrNull()
                ?: return null
            if (hub.value.size < 5) return null
            val a = airports.first { it.airportId == hub.key }
            return fact("PERSONAL_HUB", mapOf("airport" to MarginValue.Text(v.airportNames[a.airportId] ?: code(a)), "n" to num(hub.value.size)),
                airportEv(listOf(a)) + airportEv(airports.filter { it.airportId in hub.value }.sortedBy { it.airportId }.take(2)), hub.value.size / 5.0)
        }

        fun calendarCollection(): MarginFact? {
            val days = dayFlights.distinctBy { it.departure.localDate.monthNumber to it.departure.localDate.dayOfMonth }
            if (days.size < 30) return null
            return fact("CALENDAR_COLLECTION", mapOf("n" to num(days.size)), flightEv(days), days.size / 30.0)
        }

        fun lastTicket(): MarginFact? {
            val candidates = dayFlights.mapNotNull { f ->
                val closed = f.departure.airport.closedOn ?: return@mapNotNull null
                if (closed > v.today) return@mapNotNull null
                val days = f.departure.localDate.daysUntil(closed)
                if (days in 1..30) f to days else null
            }
            val (f, days) = candidates.minWithOrNull(compareBy<Pair<JourneyFlight, Int>> { it.second }.thenBy { it.first.segmentId }) ?: return null
            val a = f.departure.airport
            return fact("LAST_TICKET", mapOf("airport" to MarginValue.Text(v.airportNames[a.airportId] ?: code(a)), "days" to num(days)),
                flightEv(listOf(f)) + airportEv(listOf(a)), 30.0 / days, oneIf(days))
        }

        fun rareFleet(): MarginFact? {
            val rare = flights.filter { (it.aircraft?.produced ?: 0) > 0 }
                .sortedWith(compareBy<JourneyFlight> { it.aircraft!!.produced }.thenBy { it.aircraft!!.icao }.thenBy { it.segmentId })
                .distinctBy { it.aircraft!!.icao }.take(3)
            if (rare.size != 3) return null
            val count = rare.sumOf { it.aircraft!!.produced!!.toLong() }
            if (count > 1500) return null
            val types = rare.joinToString(", ") { val a = it.aircraft!!; v.aircraftNames[a.icao] ?: a.icao }
            return fact("RARE_FLEET", mapOf("types" to MarginValue.Text(types), "n" to num(count)), flightEv(rare), 1500.0 / count)
        }

        fun repeatRoute(): MarginFact? {
            val pairs = flights.filter { it.departure.airport.airportId != it.arrival.airport.airportId }.groupBy {
                val a = it.departure.airport.airportId
                val b = it.arrival.airport.airportId
                if (a < b) a to b else b to a
            }
            val best = pairs.entries.sortedWith(compareByDescending<Map.Entry<Pair<String, String>, List<JourneyFlight>>> { it.value.size }
                .thenBy { it.key.first }.thenBy { it.key.second }).firstOrNull() ?: return null
            val n = best.value.size
            if (n < 5) return null
            val a = airports.first { it.airportId == best.key.first }
            val b = airports.first { it.airportId == best.key.second }
            return fact("REPEAT_ROUTE", mapOf("route" to MarginValue.Text("${code(a)}–${code(b)}"), "n" to num(n)),
                flightEv(best.value), n / 5.0)
        }

        fun nextDayArrival(): MarginFact? {
            val timed = timedBlocks.map { it.flight }
            val next = timed.filter { it.departure.localDate.daysUntil(it.arrival.localDate) == 1 }
            if (next.size < 3) return null
            return fact("NEXT_DAY_ARRIVAL", mapOf("n" to num(next.size)), flightEv(next), next.size / 3.0, notes = share(timed.size))
        }

        private fun earliest(candidates: List<JourneyFlight>): JourneyFlight? =
            candidates.minWithOrNull(compareBy<JourneyFlight> { it.departure.localDate }.thenBy { it.segmentId })

        // For three ASCII letters, min, max and sum uniquely identify the multiset.
        // This replaces two list allocations and sorts per candidate without changing ties.
        private fun threeLetterSignature(code: String): Int {
            val a = code[0] - 'A'
            val b = code[1] - 'A'
            val c = code[2] - 'A'
            return minOf(a, b, c) * 2048 + maxOf(a, b, c) * 64 + (a + b + c - minOf(a, b, c) - maxOf(a, b, c))
        }

        fun alphabetTwins(): MarginFact? {
            val f = earliest(flights.filter {
                val a = it.departure.airport
                val b = it.arrival.airport
                val from = a.iataOnDate?.uppercase() ?: return@filter false
                val to = b.iataOnDate?.uppercase() ?: return@filter false
                a.airportId != b.airportId && from != to &&
                    from.length == 3 && to.length == 3 &&
                    from.all { ch -> ch in 'A'..'Z' } && to.all { ch -> ch in 'A'..'Z' } &&
                    threeLetterSignature(from) == threeLetterSignature(to)
            }) ?: return null
            return fact("ALPHABET_TWINS", mapOf("route" to MarginValue.Text(route(f))), flightEv(listOf(f)), 1.0)
        }

        // A wall-clock instant is a UTC instant shifted by its recorded offset. Check that the
        // resulting calendar day agrees with the recorded local date before comparing endpoints.
        private fun wallClock(endpoint: io.tripventory.shared.domain.journey.JourneyEndpoint): Long? {
            val utc = endpoint.utcMs ?: return null
            val offset = cachedOffset(endpoint.utcOffset) ?: return null
            val wall = utc + offset * 60_000L
            val day = floor(wall / 86_400_000.0).toLong()
            return wall.takeIf { day == endpoint.localDate.toEpochDays().toLong() }
        }

        fun timeTraveller(): MarginFact? {
            val f = earliest(timedBlocks.map { it.flight }.filter {
                val from = wallClock(it.departure) ?: return@filter false
                val to = wallClock(it.arrival) ?: return@filter false
                to < from
            }) ?: return null
            return fact("TIME_TRAVELLER", mapOf("route" to MarginValue.Text(route(f))), flightEv(listOf(f)), 1.0)
        }

        fun leapDay(): MarginFact? {
            val f = earliest(dayFlights.filter {
                it.departure.localDate.monthNumber == 2 && it.departure.localDate.dayOfMonth == 29
            }) ?: return null
            return fact("LEAP_DAY",
                mapOf("route" to MarginValue.Text(route(f)), "year" to MarginValue.Text(f.departure.localDate.year.toString())),
                flightEv(listOf(f)), 1.0)
        }

        private data class Point(val airport: JourneyAirport, val lat: Double, val lon: Double)
        private val points by lazy {
            airports.mapNotNull { a ->
                val lat = a.latitude ?: return@mapNotNull null
                val lon = a.longitude ?: return@mapNotNull null
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
                Point(a, lat, lon)
            }.sortedBy { it.airport.airportId }
        }

        private fun pairText(a: Point, b: Point) = MarginValue.Text("${code(a.airport)} / ${code(b.airport)}")
        private fun pairEvidence(a: Point, b: Point) = airportEv(listOf(a.airport, b.airport))

        fun fourCorners(): MarginFact? {
            val quadrants = points.filter { it.lat != 0.0 && abs(it.lat) < 90.0 && it.lon != 0.0 && abs(it.lon) < 180.0 }
                .distinctBy { (it.lat > 0) to (it.lon > 0) }
            if (quadrants.size != 4) return null
            return fact("FOUR_CORNERS_OF_EARTH", emptyMap(), airportEv(quadrants.map { it.airport }), 1.0)
        }

        fun poleToPole(): MarginFact? {
            val south = points.minByOrNull { it.lat } ?: return null
            val north = points.maxByOrNull { it.lat } ?: return null
            val span = north.lat - south.lat
            if (span < 90.0) return null
            return fact("POLE_TO_POLE", mapOf("degrees" to MarginValue.Number(span, 1), "pair" to pairText(north, south)),
                pairEvidence(north, south), span / 90.0)
        }

        // One bounded exact scan over airport pairs, never over flight pairs. No sampling or fabricated nearest neighbors.
        private val spatial by lazy {
            val result = MutableList<MarginFact?>(5) { null }
            if (points.size !in 2..512) return@lazy result
            val nearest = DoubleArray(points.size) { Double.POSITIVE_INFINITY }
            val nearestIndex = IntArray(points.size) { -1 }
            val vectors = points.map { unit(it.lat, it.lon) }
            var bestGap = Double.POSITIVE_INFINITY
            var bestTwin = 0.0
            var bestMirror = Double.POSITIVE_INFINITY
            var bestLongitudeTwin = 0.0
            for (i in points.indices) for (j in i + 1 until points.size) {
                val a = points[i]
                val b = points[j]
                val x = vectors[i]
                val y = vectors[j]
                val dot = (x[0] * y[0] + x[1] * y[1] + x[2] * y[2]).coerceIn(-1.0, 1.0)
                val km = 6371.0 * kotlin.math.acos(dot)
                val gap = kotlin.math.PI * 6371.0 - km
                if (gap <= 500.0 && gap < bestGap) {
                    bestGap = gap
                    result[0] = fact("ALMOST_ANTIPODES", mapOf("pair" to pairText(a, b), "km" to MarginValue.Distance(gap)),
                        pairEvidence(a, b), 1.0)
                }
                if (abs(a.lat - b.lat) <= 0.5 && km >= 5000.0 && km > bestTwin) {
                    bestTwin = km
                    result[1] = fact("LATITUDE_TWINS", mapOf("pair" to pairText(a, b), "km" to MarginValue.Distance(km)),
                        pairEvidence(a, b), 1.0)
                }
                val deltaLongitude = abs(a.lon - b.lon)
                if (abs(a.lat) < 90.0 && abs(b.lat) < 90.0 && minOf(deltaLongitude, 360.0 - deltaLongitude) <= 0.5 && km >= 5000.0 && km > bestLongitudeTwin) {
                    bestLongitudeTwin = km
                    result[4] = fact("LONGITUDE_TWINS", mapOf("pair" to pairText(a, b), "km" to MarginValue.Distance(km)),
                        pairEvidence(a, b), 1.0)
                }
                val mirror = abs(a.lat + b.lat)
                if (a.lat * b.lat < 0 && abs(a.lat) >= 10.0 && abs(b.lat) >= 10.0 && mirror <= 0.5 && mirror < bestMirror) {
                    bestMirror = mirror
                    result[2] = fact("MIRROR_AIRPORTS", mapOf("pair" to pairText(a, b)), pairEvidence(a, b), 1.0)
                }
                if (km < nearest[i]) { nearest[i] = km; nearestIndex[i] = j }
                if (km < nearest[j]) { nearest[j] = km; nearestIndex[j] = i }
            }
            if (points.size >= 3 && points.size == airports.size) {
                val i = nearest.indices.maxByOrNull { nearest[it] }!!
                if (nearest[i] >= 1000.0) {
                    val a = points[i].airport
                    result[3] = fact("LONELY_AIRPORT", mapOf("airport" to MarginValue.Text(code(a)), "km" to MarginValue.Distance(nearest[i])),
                        airportEv(listOf(a, points[nearestIndex[i]].airport)), 1.0)
                }
            }
            result
        }
        fun spatialDiscoveries(): List<MarginFact?> = spatial

        private fun datedCode(a: JourneyAirport): String? =
            a.iataOnDate?.uppercase()?.takeIf { it.length == 3 && it.all { ch -> ch in 'A'..'Z' } }

        fun scrabble(): MarginFact? {
            val covered = mutableSetOf<Char>()
            val evidence = mutableListOf<JourneyAirport>()
            for (f in flights) for (a in listOf(f.departure.airport, f.arrival.airport)) {
                val code = datedCode(a) ?: continue
                if (covered.addAll(code.toList())) evidence += a
            }
            if (covered.size != 26) return null
            return fact("AIRPORT_SCRABBLE", emptyMap(), airportEv(evidence.distinctBy { it.airportId }), 1.0)
        }

        fun oneLetterApart(): MarginFact? {
            val f = earliest(flights.filter {
                val a = datedCode(it.departure.airport) ?: return@filter false
                val b = datedCode(it.arrival.airport) ?: return@filter false
                it.departure.airport.airportId != it.arrival.airport.airportId && a.indices.count { i -> a[i] != b[i] } == 1
            }) ?: return null
            return fact("ONE_LETTER_APART", mapOf("route" to MarginValue.Text(route(f))), flightEv(listOf(f)), 1.0)
        }

        fun wordsmith(): MarginFact? {
            // Small, intentionally curated English lexicon, not a locale-dependent dictionary or acronym list.
            val words = setOf("AIR", "ART", "BAG", "BAT", "BEE", "BOX", "BUS", "CAT", "COW", "CUP", "DAY", "DOG", "EAR", "EGG", "EYE",
                "FAN", "FLY", "FOX", "FUN", "GEM", "HAT", "ICE", "INK", "JET", "KEY", "MAP", "OAK", "OWL", "PEN",
                "PIE", "RED", "SEA", "SKI", "SKY", "SUN", "TEA", "TOP", "TOY", "VAN", "WAR", "WEB", "ZOO")
            val f = earliest(flights.filter { datedCode(it.departure.airport) in words || datedCode(it.arrival.airport) in words }) ?: return null
            val a = listOf(f.departure.airport, f.arrival.airport).first { datedCode(it) in words }
            return fact("AIRPORT_WORDSMITH", mapOf("word" to MarginValue.Text(datedCode(a)!!)), airportEv(listOf(a)), 1.0)
        }

        // Work only with positive-duration timed flights in UTC order. Broken links, overlaps,
        // and gaps over seven days split the recorded sequence; no invented surface transfers.
        private val timedChains by lazy {
            val chains = mutableListOf<MutableList<JourneyFlight>>()
            val ordered = timedBlocks.map { it.flight }.sortedWith(compareBy<JourneyFlight> { it.departure.utcMs }.thenBy { it.segmentId })
            for (f in ordered) {
                val last = chains.lastOrNull()?.lastOrNull()
                val gap = if (last == null) Long.MAX_VALUE else f.departure.utcMs!! - last.arrival.utcMs!!
                if (last == null || last.arrival.airport.airportId != f.departure.airport.airportId || gap !in 0L..604_800_000L) {
                    chains.add(mutableListOf(f))
                } else chains.last().add(f)
            }
            chains
        }

        fun boomerang(): MarginFact? {
            // A qualifying loop needs a home plus five distinct intermediate airports.
            // Avoid sorting the timed history and scanning windows when that is impossible.
            if (airports.size < 6) return null
            for (chain in timedChains) {
                if (chain.size < 6) continue
                val endpoints = listOf(chain.first().departure.airport) + chain.map { it.arrival.airport }
                val unique = HashSet<String>(6)
                for (endpoint in endpoints) {
                    unique.add(endpoint.airportId)
                    if (unique.size == 6) break
                }
                if (unique.size < 6) continue
                for (end in 6 until endpoints.size) {
                    // Airports strictly between start and end, grown one step at a time as start moves back (no per-start rebuild).
                    val between = HashSet<String>()
                    for (i in end - 5 until end) between += endpoints[i].airportId
                    for (start in end - 6 downTo maxOf(0, end - 30)) {
                        if (start < end - 6) between += endpoints[start + 1].airportId
                        val home = endpoints[start].airportId
                        if (home != endpoints[end].airportId) continue
                        val middle = if (home in between) between.size - 1 else between.size
                        if (middle < 5) continue
                        val legs = chain.subList(start, end)
                        return fact("BOOMERANG", mapOf("airport" to MarginValue.Text(code(endpoints[start])), "n" to num(middle)),
                            flightEv(listOf(legs.first(), legs[legs.size / 2], legs.last())), 1.0)
                    }
                }
            }
            return null
        }

        fun islandHopper(): MarginFact? {
            if (v.airportIslandIds.isEmpty()) return null
            for (chain in timedChains) {
                val islands = linkedSetOf<String>()
                val evidence = mutableListOf<JourneyFlight>()
                for (f in chain) {
                    val a = v.airportIslandIds[f.departure.airport.airportId]?.takeIf { it.isNotBlank() }
                    val b = v.airportIslandIds[f.arrival.airport.airportId]?.takeIf { it.isNotBlank() }
                    if (a == null || b == null) {
                        islands.clear()
                        evidence.clear()
                        continue
                    }
                    val newA = islands.add(a)
                    val newB = islands.add(b)
                    if (newA || newB) evidence.add(f)
                    if (islands.size >= 5) return fact("ISLAND_HOPPER", mapOf("n" to num(islands.size)),
                        flightEv(evidence.take(2) + evidence.last()), 1.0)
                }
            }
            return null
        }

        fun twoWorldsOneCity(): MarginFact? {
            if (v.airportCityIds.isEmpty() || v.airportContinentIds.isEmpty()) return null
            val cities = mutableMapOf<String, Pair<String, JourneyAirport>>()
            for (a in airports.sortedBy { it.airportId }) {
                val city = v.airportCityIds[a.airportId]?.takeIf { it.isNotBlank() } ?: continue
                val continent = v.airportContinentIds[a.airportId]?.takeIf { it.isNotBlank() } ?: continue
                val first = cities[city]
                if (first == null) {
                    cities[city] = continent to a
                } else if (first.first != continent) {
                    return fact("TWO_WORLDS_ONE_CITY",
                        mapOf("pair" to MarginValue.Text("${code(first.second)} / ${code(a)}")),
                        airportEv(listOf(first.second, a)), 1.0)
                }
            }
            return null
        }

        private fun strictQuadrant(a: JourneyAirport): Pair<Boolean, Boolean>? {
            val lat = a.latitude ?: return null
            val lon = a.longitude ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            if (lat == 0.0 || lon == 0.0 || abs(lat) == 90.0 || abs(lon) == 180.0) return null
            return (lat > 0) to (lon > 0)
        }

        fun diagonalEarth(): MarginFact? {
            val f = earliest(flights.filter {
                val a = strictQuadrant(it.departure.airport) ?: return@filter false
                val b = strictQuadrant(it.arrival.airport) ?: return@filter false
                a.first != b.first && a.second != b.second
            }) ?: return null
            return fact("DIAGONAL_EARTH", mapOf("route" to MarginValue.Text(route(f))), flightEv(listOf(f)), 1.0)
        }

        fun altitude(): MarginFact? {
            val known = airports.filter { it.elevationMeters != null }
            val low = known.minWithOrNull(compareBy<JourneyAirport> { it.elevationMeters }.thenBy { it.airportId }) ?: return null
            val high = known.maxWithOrNull(compareBy<JourneyAirport> { it.elevationMeters }.thenByDescending { it.airportId }) ?: return null
            val range = high.elevationMeters!! - low.elevationMeters!!
            if (range < 1_500) return null
            return fact(
                "RUNWAY_ALTITUDE",
                mapOf("range" to MarginValue.Meters(range), "low" to MarginValue.Meters(low.elevationMeters!!), "high" to MarginValue.Meters(high.elevationMeters!!)),
                airportEv(listOf(low, high)), range / 1_500.0,
            )
        }
    }

    private fun num(n: Int) = MarginValue.Number(n.toDouble())
    private fun num(n: Long) = MarginValue.Number(n.toDouble())
    private fun rnd(x: Double, decimals: Int): Double = 10.0.pow(decimals).let { floor(x * it + 0.5) / it }
    private fun half(x: Double): Double = floor(x + 0.5)

    /** Two significant figures: "about 38,000 passengers", never a falsely precise figure. */
    private fun twoSignificant(n: Long): Long {
        if (n < 100) return n
        var step = 1L
        while (n / step >= 100) step *= 10
        return (n + step / 2) / step * step
    }

    /** `+05:30`, `-0300` or `Z` → minutes east of UTC; anything else is unknown. */
    internal fun offsetMinutes(text: String?): Int? {
        val s = text?.trim() ?: return null
        if (s == "Z") return 0
        val sign = when (s.firstOrNull()) { '+' -> 1; '-' -> -1; else -> return null }
        val minuteIndex = when (s.length) {
            5 -> 3
            6 -> if (s[3] == ':') 4 else return null
            else -> return null
        }
        // ASCII digits only, exactly as the previous regex. Avoid temporary strings and
        // match objects on the hot path for large histories.
        if (s[1] !in '0'..'9' || s[2] !in '0'..'9' || s[minuteIndex] !in '0'..'9' || s[minuteIndex + 1] !in '0'..'9') return null
        val hours = (s[1] - '0') * 10 + (s[2] - '0')
        val minutes = (s[minuteIndex] - '0') * 10 + (s[minuteIndex + 1] - '0')
        if (hours > 18 || minutes >= 60 || (hours == 18 && minutes != 0)) return null
        return sign * (hours * 60 + minutes)
    }

    /**
     * Whether the great-circle arc between the endpoints crosses the 180° meridian. The arc meets the plane y = 0 only when the
     * endpoints lie on opposite sides of it, at a point whose x is negative exactly on the antimeridian side.
     */
    internal fun crossesAntimeridian(f: JourneyFlight): Boolean {
        val a = unit(f.departure.airport.latitude ?: return false, f.departure.airport.longitude ?: return false)
        val b = unit(f.arrival.airport.latitude ?: return false, f.arrival.airport.longitude ?: return false)
        if (a[1] * b[1] >= 0) return false
        return a[0] * abs(b[1]) + b[0] * abs(a[1]) < 0
    }

    private fun unit(latDeg: Double, lonDeg: Double): DoubleArray {
        val lat = latDeg * kotlin.math.PI / 180
        val lon = lonDeg * kotlin.math.PI / 180
        return doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
    }
}
