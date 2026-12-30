package io.tripventory.compose.wrapped.film

import io.tripventory.compose.RouteAirspace
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.wrapped.TravelFilmAircraft
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmFlight
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmHighlights
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmTrackPoint
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMapBuilder
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

/** A synthetic year between public places. It belongs to nobody. */
internal object TravelFilmFixture {
    private fun place(name: String, country: String, key: String, iso2: String, lat: Double, lon: Double) = TravelFilmPoint(
        name, country, key, iso2.map { "\uD83C" + (0xDDE6 + (it - 'A')).toChar() }.joinToString(""), null, lat, lon)

    val KRK = place("Kraków", "Poland", "POL", "PL", 50.08, 19.78)
    val FRA = place("Frankfurt", "Germany", "DEU", "DE", 50.03, 8.57)
    val FNC = place("Madeira", "Portugal", "PRT", "PT", 32.69, -16.77)
    val LHR = place("London", "United Kingdom", "GBR", "GB", 51.47, -0.45)
    val LAX = place("Los Angeles", "United States", "USA", "US", 33.94, -118.41)
    val HNL = place("Honolulu", "United States", "USA", "US", 21.32, -157.92)
    val AKL = place("Auckland", "New Zealand", "NZL", "NZ", -37.01, 174.79)
    val ZQN = place("Queenstown", "New Zealand", "NZL", "NZ", -45.02, 168.74)
    val SYD = place("Sydney", "Australia", "AUS", "AU", -33.95, 151.18)
    val SFO = place("San Francisco", "United States", "USA", "US", 37.62, -122.38)
    val JFK = place("New York", "United States", "USA", "US", 40.64, -73.78)
    val HKG = place("Hong Kong", "Hong Kong", "HKG", "HK", 22.31, 113.91)
    val DOH = place("Doha", "Qatar", "QAT", "QA", 25.27, 51.61)
    val DXB = place("Dubai", "United Arab Emirates", "ARE", "AE", 25.25, 55.36)
    val GRU = place("São Paulo", "Brazil", "BRA", "BR", -23.44, -46.47)
    val WLG = place("Wellington", "New Zealand", "NZL", "NZ", -41.28, 174.78)
    val PCN = place("Picton", "New Zealand", "NZL", "NZ", -41.29, 174.01)
    val GDY = place("Gdynia", "Poland", "POL", "PL", 54.52, 18.53)
    val KAA = place("Karlskrona", "Sweden", "SWE", "SE", 56.16, 15.59)

    val WAW = place("Warsaw", "Poland", "POL", "PL", 52.17, 20.97)
    val HND = place("Tokyo", "Japan", "JPN", "JP", 35.55, 139.78)
    val TBS = place("Tbilisi", "Georgia", "GEO", "GE", 41.67, 44.95)

    private val airspace = runBlocking { checkNotNull(RouteAirspace.load()) }

    /** Drawn as the app draws it: the estimate of the flight maps for this operator on a day of the fixture's year. */
    fun flight(from: TravelFilmPoint, to: TravelFilmPoint, operator: String? = "LO"): TravelFilmLeg {
        val leg = leg(TravelFilmKind.FLIGHT, from, to)
        val ends = mapOf("A" to (from.coordinate ?: return leg), "B" to (to.coordinate ?: return leg))
        val map = FlightRouteMapBuilder.build(listOf(FlightRouteInput("COMPLETED", "A", "B", departureDate = LocalDate(2026, 8, 1), operatorCode = operator)),
            airspace = airspace, coordinateOf = ends::get)
        val points = map.routes.singleOrNull()?.segments?.flatten() ?: return leg.copy(routeWithheld = true)
        return leg.copy(track = points.map { TravelFilmTrackPoint(it.latitude, it.longitude) })
    }
    fun ferry(from: TravelFilmPoint, to: TravelFilmPoint) = leg(TravelFilmKind.FERRY, from, to)
    fun drive(from: TravelFilmPoint, to: TravelFilmPoint) = leg(TravelFilmKind.CAR, from, to)
    fun helicopter(from: TravelFilmPoint, to: TravelFilmPoint) = leg(TravelFilmKind.HELICOPTER, from, to)
    private fun leg(kind: TravelFilmKind, from: TravelFilmPoint, to: TravelFilmPoint): TravelFilmLeg {
        val a = from.coordinate
        val b = to.coordinate
        return TravelFilmLeg(kind, from, to, if (a != null && b != null) FlightDistanceCalculator.greatCircleKm(a, b) else null)
    }

    /** The same film with a recorded aircraft on every flight, each time another one. */
    fun withAircraft(film: TravelFilmData): TravelFilmData {
        val fleet = listOf("A20N" to "wizz-air", "A388" to "emirates", "B788" to "lot-polish-airlines", "AT76" to "air-new-zealand", "B738" to "ryanair", "A359" to "qatar-airways", "B748" to "lufthansa")
        var n = 0
        return film.copy(legs = film.legs.map { leg ->
            if (leg.kind != TravelFilmKind.FLIGHT) leg else fleet[n++ % fleet.size].let { (type, airline) -> leg.copy(aircraft = TravelFilmAircraft(type, airline)) }
        })
    }

    val recordedFerry = ferry(GDY, KAA).copy(distanceKm = 311.4, distanceEstimated = false, track = listOf(
        54.52 to 18.53, 54.62 to 18.75, 54.85 to 18.60, 55.15 to 17.9, 55.5 to 17.0, 55.85 to 16.1, 56.05 to 15.65, 56.16 to 15.59,
    ).map { (lat, lon) -> TravelFilmTrackPoint(lat, lon) })

    private val codes by lazy { listOf("KRK" to KRK, "FRA" to FRA, "FNC" to FNC, "LHR" to LHR, "LAX" to LAX, "HNL" to HNL, "AKL" to AKL, "ZQN" to ZQN, "SYD" to SYD, "SFO" to SFO,
        "JFK" to JFK, "HKG" to HKG, "DOH" to DOH, "DXB" to DXB, "GRU" to GRU, "WAW" to WAW, "HND" to HND, "TBS" to TBS).associate { (code, place) -> place to code } }

    /** Two continents, the date line both ways, a polar route, repeats, ferries with and without a track, and unknown data. */
    val year = TravelFilmData(2026, listOf(
        flight(KRK, FRA), flight(FRA, FNC), flight(FNC, FRA), flight(FRA, LHR), flight(LHR, LAX), flight(LAX, HNL), flight(HNL, AKL),
        flight(AKL, ZQN), flight(ZQN, AKL), ferry(WLG, PCN), flight(AKL, SYD), flight(SYD, SFO), flight(SFO, JFK), flight(JFK, HKG),
        flight(HKG, HND), flight(HND, WAW), flight(WAW, TBS), flight(TBS, DOH), flight(DOH, FRA), flight(FRA, KRK), recordedFerry, flight(KRK, TravelFilmPoint("ZZZ")), flight(LHR, GRU),
        flight(GRU, LHR), flight(LHR, KRK),
    ).map { leg -> if (leg.kind == TravelFilmKind.FLIGHT) leg.copy(from = leg.from.copy(code = codes[leg.from]), to = leg.to.copy(code = codes[leg.to])) else leg }, approximateOrder = true)

    private fun flown(legs: List<TravelFilmLeg>, month: (Int) -> Int) = legs.filter { it.kind == TravelFilmKind.FLIGHT }.mapIndexed { i, leg ->
        TravelFilmFlight(leg, leg.from.code ?: codes[leg.from] ?: leg.from.name, leg.to.code ?: codes[leg.to] ?: leg.to.name, month(i), 1 + i % 28)
    }

    /** The same year with its highlights, after a small year before it. The total distance does not qualify: one flight has none. */
    val history: TravelFilmHistory by lazy {
        val before = listOf(flight(KRK, FRA), flight(FRA, KRK), flight(KRK, WAW))
        val films = mapOf(2025 to TravelFilmData(2025, before), 2026 to year)
        TravelFilmHistory(films, undated = 2, highlights = TravelFilmHighlights.plan(films, mapOf(2025 to flown(before) { 5 }, 2026 to flown(year.legs) { if (it < 9) 1 + it / 5 else 11 })))
    }

    /** The film of one flight, as its own page offers it. */
    fun single(from: TravelFilmPoint, to: TravelFilmPoint, month: Int? = 7, day: Int? = 14): TravelFilmData =
        checkNotNull(singleOrNull(from, to, month, day))
    /** Null when the airspace model withholds the route. */
    fun singleOrNull(from: TravelFilmPoint, to: TravelFilmPoint, month: Int? = 7, day: Int? = 14): TravelFilmData? =
        TravelFilmHighlights.single(2026, TravelFilmFlight(flight(from, to), codes[from], codes[to], month, day))

    /** One film of every kind. */
    val highlights: Map<TravelFilmHighlightKind, TravelFilmData> by lazy {
        val legs = year.legs.filter { !it.incomplete && it.kind == TravelFilmKind.FLIGHT } + List(5) { if (it % 2 == 0) flight(KRK, WAW) else flight(WAW, KRK) }
        val films = mapOf(2025 to TravelFilmData(2025, listOf(flight(KRK, FRA))), 2026 to TravelFilmData(2026, legs))
        TravelFilmHighlights.plan(films, mapOf(2025 to flown(films.getValue(2025).legs) { 5 }, 2026 to flown(legs) { if (it < 9) 1 + it / 5 else 11 }))
            .getValue(2026).associateBy { checkNotNull(it.highlight).kind } + (TravelFilmHighlightKind.SINGLE_FLIGHT to single(WAW, HND))
    }
}
