package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import kotlin.math.roundToLong

/** Export sizes of a Wrapped slide, in pixels: the 9:16 story and the 4:5 feed portrait. */
enum class WrappedFormat(val widthPx: Int, val heightPx: Int) {
    STORY_9_16(1080, 1920),
    PORTRAIT_4_5(1080, 1350)
}

enum class WrappedSlideKind {
    YEAR_PASSPORT, LIFETIME_PASSPORT, JOURNEY_PASSPORT, WORLDMARK, ATLAS_COVER, DISTANCE, FLIGHTS_BY_MONTH, FLIGHTS_BY_YEAR, AIRPORT_COLLECTOR,
    TOP_ROUTES, TOP_AIRPORTS, TOP_AIRLINES, TOP_AIRCRAFT, FLEET_RECAP, WORLD_SET_MILESTONE, COLLECTOR_CARD,
    YEAR_VS_LAST, YEAR_DISCOVERIES, MONTH_PATTERN, FLIGHT_LENGTHS, TOP_LONGEST, TOP_COUNTRIES, AROUND_THE_GLOBE, HABITS,
    COUNTRY_TALLY, RAREST_COUNTRIES, COUNTRY_EXTREMES, RECENT_COUNTRIES, POPULATION_REACH,
    LANDMARKS, HIGHEST_PLACES, PLACES_TIMELINE, HIDDEN_GEMS, MOST_REVISITED,
    SIGHTS_PROGRESS, TOP_SIGHTS_SEEN, SIGHT_EXTREMES,
    ROAD_TRIPS_OVERVIEW, LONGEST_TRIPS, TRAVEL_MODES, ROAD_COUNTRIES, ROAD_FIRSTS, ROAD_PACE,
    JOURNEYS_TOTAL, ALL_IN_ONE, TRAVEL_STREAK, TROPHY_CABINET, CLOSEST_SETS, EXPLORER_SCORE,
    COMPASS, FARTHEST_APART, AIRPORTS_BY_COUNTRY, ROUND_TRIPS, REPEAT_AIRCRAFT, EXPLORE, STAMP_SHEET
}

/** What a collectible or milestone is about, in words a stranger understands (Airport, Country, ...). */
enum class WrappedDomain { COUNTRY, AIRPORT, LANDMARK, CAPITAL, AIRCRAFT, SET }

/** The privacy class of a line, which is what the redaction switches act on. */
enum class WrappedLineKind {
    /** A count, distance, percentage or progress figure. */
    FIGURE,
    /** The name of a place, airport, route, airline or aircraft type. */
    NAME,
    /** A year or month. */
    DATE,
    /** A flight number or an aircraft registration (tail): identifiers that point at one flight or aircraft. */
    FLIGHT_NUMBER
}

/** The value of a line. Text and numbers are formatted per locale by the renderer; labels are UI text keys. */
sealed interface WrappedValue {
    data class Count(val value: Long) : WrappedValue
    data class Kilometres(val value: Long) : WrappedValue
    data class Decimal(val value: Double) : WrappedValue
    data class Percent(val value: Int) : WrappedValue
    data class Year(val value: Int) : WrappedValue
    /** An inclusive local date range (a journey deck); a [DATE] line. */
    data class DateRange(val start: kotlinx.datetime.LocalDate, val end: kotlinx.datetime.LocalDate) : WrappedValue
    /** A calendar month; [year] is set when the figure spans several years. */
    data class Month(val month: Int, val year: Int? = null) : WrappedValue
    data class Text(val value: String) : WrappedValue
    /** A UI text key resolved by the renderer (for example the title of a world set). */
    data class TextKey(val key: String) : WrappedValue
    data class Progress(val collected: Int, val total: Int) : WrappedValue
    /** A count with a unit sentence, for example "{0} flights" ([unitKey] is a UI text key taking the count). */
    data class Counted(val value: Long, val unitKey: String) : WrappedValue
    /** A duration in minutes formatted by the renderer using the shared airTime helper. */
    data class Duration(val minutes: Long) : WrappedValue
    /** A lower-bound wrapper rendered with "At least {0}" when coverage is partial. */
    data class AtLeast(val inner: WrappedValue) : WrappedValue
}

/** A small extra fact printed under a tile's value (distance, flight number, number of flights); [kind] is its privacy class. */
data class WrappedNote(val value: WrappedValue, val kind: WrappedLineKind = WrappedLineKind.FIGURE)

/**
 * One label/value tile of a slide. [labelKey] is a UI text key; [detail] is a small line under a name (for example "Frankfurt, Germany");
 * [notes] are extra facts about the same thing. When redaction removes the value, an allowed note takes its place under the same label.
 */
data class WrappedLine(
    val labelKey: String, val value: WrappedValue, val kind: WrappedLineKind,
    val detail: String? = null, val notes: List<WrappedNote> = emptyList()
)

/** One row of a ranking slide. [name] and [detail] are dropped when names are redacted; [count] is printed with [unitKey] ("{0} flights"). */
data class WrappedRank(
    val name: String?, val detail: String?, val count: Long, val unitKey: String,
    /** A UI text key used instead of [name] (for example the title of a world set); dropped with the names. */
    val nameKey: String? = null,
    /** Length of the bar, 0..1; by default the count relative to the first row. */
    val fraction: Float? = null
)

/** One bar of a chart slide; [label] is a month or year and is dropped when dates are redacted. */
data class WrappedBar(val label: WrappedValue?, val value: Long)

/**
 * [tier] only picks the accent colour of the slide, it is never written on it. [subject] is the title or hero name of the slide (the
 * world set, the collected item); it is dropped with the other names when names are redacted. [vaulted] marks an airport that no longer
 * takes passengers. The first line is the hero figure.
 */
data class WrappedSlide(
    val kind: WrappedSlideKind,
    val domain: WrappedDomain? = null,
    val tier: RarityTier? = null,
    val vaulted: Boolean = false,
    val subject: WrappedLine? = null,
    val lines: List<WrappedLine>,
    val ranking: List<WrappedRank> = emptyList(),
    val chart: List<WrappedBar> = emptyList(),
    /** The Worldmark rings of the WORLDMARK and ATLAS_COVER templates; figures only, never names or dates. */
    val rings: List<AtlasRing> = emptyList(),
    /** A detail card calculated from the timed subset rather than all recorded flights. */
    val timedFlightSubset: Boolean = false,
    /** Identifying illustrations have the same privacy class as their captions. */
    val stamps: List<WrappedStamp> = emptyList(),
)

/** Redaction switches (all off by default): *Hide dates*, *Hide flight numbers* and *Numbers only* (no names, dates or flight numbers). */
data class WrappedRedaction(
    val hideDates: Boolean = false,
    val hideFlightNumbers: Boolean = false,
    val numbersOnly: Boolean = false
) {
    fun allows(kind: WrappedLineKind): Boolean = when (kind) {
        WrappedLineKind.FIGURE -> true
        WrappedLineKind.DATE -> !hideDates && !numbersOnly
        WrappedLineKind.FLIGHT_NUMBER -> !hideFlightNumbers && !numbersOnly
        WrappedLineKind.NAME -> !numbersOnly
    }

    private fun redact(line: WrappedLine): WrappedLine? {
        val notes = line.notes.filter { allows(it.kind) }
        if (allows(line.kind)) return line.copy(notes = notes)
        val promoted = notes.firstOrNull() ?: return null
        return WrappedLine(line.labelKey, promoted.value, promoted.kind, notes = notes.drop(1))
    }

    fun apply(slide: WrappedSlide): WrappedSlide =
        slide.copy(
            lines = if (numbersOnly && slide.kind == WrappedSlideKind.STAMP_SHEET) emptyList() else slide.lines.mapNotNull(::redact),
            stamps = if (allows(WrappedLineKind.NAME)) slide.stamps else emptyList(),
            subject = slide.subject?.takeIf { allows(it.kind) },
            ranking = if (allows(WrappedLineKind.NAME)) slide.ranking else slide.ranking.map { it.copy(name = null, nameKey = null, detail = null) },
            chart = if (allows(WrappedLineKind.DATE)) slide.chart else slide.chart.map { if (it.label is WrappedValue.Year || it.label is WrappedValue.Month) it.copy(label = null) else it }
        )
}

/** A completed flight reduced to what the Wrapped slides use. Unknown facts stay null (Tier E). */
data class WrappedFlight(
    val year: Int,
    val month: Int,
    val originCode: String,
    val destinationCode: String,
    val flightNumber: String? = null,
    val registration: String? = null,
    val airline: String? = null,
    val aircraftType: String? = null,
    /** Internal rarity of the aircraft type; only used to pick the rarest one. */
    val aircraftTier: RarityTier? = null,
    val distanceKm: Double? = null,
    /** A cached lookup can match multiple historical airports that used the same IATA code. */
    val distanceHasAmbiguousEndpoints: Boolean = false,
    /** Departure to arrival local days; null when unknown (never counted by a range deck). */
    val span: WrappedSpan? = null
)

data class WrappedAirport(
    val code: String,
    val name: String,
    val city: String? = null,
    val country: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Internal rarity; only used to pick the rarest airport and the accent colour. */
    val tier: RarityTier? = null,
    /** True for a former commercial airport that no longer takes passengers. */
    val vaulted: Boolean = false
) {
    val place: String? get() = listOfNotNull(city, country).joinToString(", ").ifEmpty { null }
}

/** Progress in one world set; [tier] is the highest unlocked trophy tier and only gates which sets get a slide. */
data class WrappedSetProgress(
    val familyId: String, val titleKey: String, val collected: Int, val total: Int, val tier: RarityTier?,
    val collectedKnown: Boolean = true
)

/** One collected item that can become a single Collector Card. [facts] are extra figures (visits, progress); [detail] sits under the name. */
data class WrappedCollectible(
    val id: String,
    val domain: WrappedDomain,
    /** Internal rarity: items at or above [WrappedDeckBuilder.CARD_FROM] (and closed ones) get a card; never printed. */
    val tier: RarityTier?,
    val vaulted: Boolean = false,
    val name: String? = null,
    val titleKey: String? = null,
    val detail: String? = null,
    val facts: List<WrappedLine> = emptyList()
)

data class WrappedInput(
    val flights: List<WrappedFlight> = emptyList(),
    val airports: List<WrappedAirport> = emptyList(),
    /** Lifetime figures; null when unknown (never shown as zero). */
    val countriesVisited: Int? = null,
    val sets: List<WrappedSetProgress> = emptyList(),
    val collectibles: List<WrappedCollectible> = emptyList(),
    /** Countries the user has visited under their own counting rules; [countriesTotal] is the size of the list they count against. */
    val countries: List<WrappedCountry> = emptyList(),
    val countriesTotal: Int? = null,
    /** Visits to landmarks and sights, one per visit. */
    val places: List<WrappedPlace> = emptyList(),
    /** The curated top sights with whether each was visited. */
    val sights: List<WrappedSight> = emptyList(),
    val trips: List<WrappedTrip> = emptyList(),
    /** Every world set with its progress, trophy or not (the milestone slides use [sets]). */
    val setProgress: List<WrappedSetProgress> = emptyList(),
    val trophies: Int? = null,
    val score: WrappedScore? = null,
    val motionCoverage: WrappedMotionCoverage = WrappedMotionCoverage(),
    /** False when one or more achievement families could not be resolved. */
    val worldmarkSetsComplete: Boolean? = null,
    /** Airport identity count from the complete local history, including date-only and ground visits. */
    val worldmarkAirportRing: AtlasRing? = null,
    /** Local Cards and Video: completed timed and date-only records, grouped by departure year.
     * Null means either source is unavailable; an empty map is a known empty history. */
    val videoFlightCountsByYear: Map<Int, Long>? = null,
    /** Same deduplicated segments as videoFlightCountsByYear; null/missing year means unknown distance. */
    val videoFlightDistancesByYear: Map<Int, Double?> = emptyMap(),
    /** The offline fleet checklist. Empty on read failure, null for inputs without a checklist. */
    val aircraftCatalogue: Set<String>? = null,
    /** Local Travel film by year: every qualifying flight and ferry leg. Never part of a shared snapshot. Null when not loaded. */
    val travelFilms: TravelFilmHistory? = null,
    /** Server-computed annual analytics aggregates keyed by year (TV-1138); unused by lifetime and journey decks. */
    val annualByYear: Map<Int, WrappedAnnualInput> = emptyMap()
)

/**
 * Deterministic Travel Wrapped slides (TV-270): a pure, read-time (Tier B) projection of what the user already has. The same input
 * always gives the same slides in the same order, a slide without data is left out and a missing figure is skipped, never invented
 * (Tier E). Slides are meant to be shared with people who do not use the app, so they say "rarest airport", never a tier name.
 * Lines are listed most interesting first: a short format drops lines from the end. Redaction removes whole lines.
 */
object WrappedDeckBuilder {
    /** Items at or above this internal tier get their own Collector Card. */
    val CARD_FROM = RarityTier.LEGENDARY
    private const val EARTH_CIRCUMFERENCE_KM = 40_075.0

    /**
     * [year] null builds the lifetime deck; a year builds that year's deck; a [range] builds a journey deck of what lies wholly inside it
     * (give a year or a range, not both).
     */
    fun build(
        input: WrappedInput, year: Int? = null, redaction: WrappedRedaction = WrappedRedaction(), range: WrappedRange? = null
    ): List<WrappedSlide> {
        require(year == null || range == null) { "a deck has a year or a range, not both" }
        return buildDeck(if (range != null) WrappedJourney.scope(input, range) else input, year, redaction, range)
    }

    private fun buildDeck(input: WrappedInput, year: Int?, redaction: WrappedRedaction, range: WrappedRange?): List<WrappedSlide> {
        val multiYear = range?.spansYears == true
        val flights = if (year == null) input.flights else input.flights.filter { it.year == year }
        val airports = input.airports.associateBy { it.code }
        val counts = input.videoFlightCountsByYear.takeIf { range == null }
        val recordedCount = counts?.let { if (year == null) it.values.sum() else it[year] ?: 0L }
        val partialDetails = recordedCount != null && (recordedCount != flights.size.toLong() ||
            counts.orEmpty().any { (y, n) -> (year == null || y == year) && n > 0 && input.videoFlightDistancesByYear[y] == null })
        val annual = if (year != null && range == null) input.annualByYear[year] else null
        val slides = buildList {
            val passportSlide = if (annual != null) {
                WrappedAnnualSlides.passport(annual, flights, airports)
            } else {
                passport(input, flights, airports, year, range, includeLocalHistory = true)
            }
            passportSlide?.let(::add)
            if (year != null && range == null) WrappedAnnualSlides.yearDiscoveries(annual)?.let(::add)
            if (year == null && range == null) addAll(worldmark(input))
            (if (annual != null) WrappedAnnualSlides.distance(annual, flights) else distance(flights))?.let(::add)
            if (year != null && range == null) WrappedAnnualSlides.yearVsLast(annual)?.let(::add)
            addAll(WrappedMoreSlides.early(input, year, flights))
            (if (year == null && (range == null || multiYear)) byYear(flights) else byMonth(flights))?.let(::add)
            if (year == null && range == null) WrappedExtraSlides.monthPattern(flights)?.let(::add)
            WrappedExtraSlides.flightLengths(flights)?.let(::add)
            WrappedExtraSlides.topLongest(flights)?.let(::add)
            WrappedGeoSlides.compass(flights, airports)?.let(::add)
            airportCollector(flights, airports)?.let(::add)
            WrappedExtraSlides.aroundTheGlobe(flights, airports)?.let(::add)
            topRoutes(flights)?.let(::add)
            topAirports(flights, airports)?.let(::add)
            WrappedExtraSlides.topCountries(flights, airports)?.let(::add)
            topAirlines(flights)?.let(::add)
            topAircraft(flights)?.let(::add)
            val previousTypes = if (year != null && counts != null &&
                counts.all { (y, n) -> y > year || input.flights.count { it.year == y }.toLong() == n }
            ) input.flights.filter { it.year < year }.mapNotNullTo(hashSetOf()) { it.aircraftType } else null
            fleetRecap(flights, previousTypes)?.let(::add)
            WrappedExtraSlides.habits(flights)?.let(::add)
            addAll(WrappedMoreSlides.late(input, year, flights, airports))
            // Sets and collectibles carry no acquisition date (Tier E), so they only appear in the lifetime deck.
            if (year == null && range == null) input.sets.filter { it.tier != null && it.total > 0 }
                .sortedWith(compareByDescending<WrappedSetProgress> { it.tier!!.ordinal }.thenBy { it.familyId })
                .forEach { add(milestone(it)) }
            if (year == null && range == null) input.collectibles.filter { it.vaulted || (it.tier ?: RarityTier.COMMON) >= CARD_FROM }
                .sortedWith(compareByDescending<WrappedCollectible> { it.vaulted }.thenByDescending { it.tier?.ordinal ?: -1 }.thenBy { it.id })
                .forEach { add(card(it)) }
        }
        return slides.map { slide ->
            val annualBacked = annual != null && (slide.kind == WrappedSlideKind.YEAR_PASSPORT || slide.kind == WrappedSlideKind.DISTANCE)
            if (partialDetails && slide.kind in timedDetailKinds && !annualBacked) slide.copy(timedFlightSubset = true) else slide
        }.map(redaction::apply).filter { it.lines.isNotEmpty() || it.subject != null || it.ranking.isNotEmpty() || it.chart.isNotEmpty() || it.kind == WrappedSlideKind.COLLECTOR_CARD }
    }

    private val timedDetailKinds = setOf(
        WrappedSlideKind.DISTANCE, WrappedSlideKind.FLIGHTS_BY_MONTH, WrappedSlideKind.FLIGHTS_BY_YEAR,
        WrappedSlideKind.AIRPORT_COLLECTOR, WrappedSlideKind.TOP_ROUTES, WrappedSlideKind.TOP_AIRPORTS,
        WrappedSlideKind.TOP_AIRLINES, WrappedSlideKind.TOP_AIRCRAFT, WrappedSlideKind.FLEET_RECAP,
        WrappedSlideKind.MONTH_PATTERN, WrappedSlideKind.FLIGHT_LENGTHS,
        WrappedSlideKind.TOP_LONGEST, WrappedSlideKind.TOP_COUNTRIES, WrappedSlideKind.AROUND_THE_GLOBE,
        WrappedSlideKind.HABITS, WrappedSlideKind.JOURNEYS_TOTAL, WrappedSlideKind.ALL_IN_ONE,
        WrappedSlideKind.TRAVEL_STREAK, WrappedSlideKind.COMPASS, WrappedSlideKind.FARTHEST_APART,
        WrappedSlideKind.AIRPORTS_BY_COUNTRY, WrappedSlideKind.ROUND_TRIPS, WrappedSlideKind.REPEAT_AIRCRAFT,
    )

    private fun fig(key: String, value: WrappedValue) = WrappedLine(key, value, WrappedLineKind.FIGURE)
    private fun name(key: String, text: String, detail: String? = null, notes: List<WrappedNote> = emptyList()) =
        WrappedLine(key, WrappedValue.Text(text), WrappedLineKind.NAME, detail, notes)
    private fun counted(n: Int, unitKey: String) = WrappedNote(WrappedValue.Counted(n.toLong(), unitKey))
    private fun route(f: WrappedFlight) = "${f.originCode} → ${f.destinationCode}"
    private fun codes(flights: List<WrappedFlight>) = flights.flatMap { listOf(it.originCode, it.destinationCode) }

    private fun <T> topBy(items: List<T>, key: (T) -> String?): Pair<String, Int>? =
        items.mapNotNull(key).groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.toPair()

    private fun rarestAirport(codes: Set<String>, airports: Map<String, WrappedAirport>): WrappedAirport? =
        codes.mapNotNull { airports[it] }.filter { it.tier != null }
            .maxWithOrNull(compareBy<WrappedAirport> { it.tier!!.ordinal }.thenByDescending { it.code })

    private fun airportLine(key: String, a: WrappedAirport) = name(key, a.name, a.place)
    private fun mostVisited(a: WrappedAirport?, code: String, visits: Int) =
        name("wrapped.line.most_visited_airport", a?.name ?: code, a?.place, listOf(counted(visits, "wrapped.note.visits")))

    internal fun passport(
        input: WrappedInput, flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>, year: Int?, range: WrappedRange? = null,
        includeLocalHistory: Boolean = false,
    ): WrappedSlide? {
        val lifetime = year == null && range == null
        val counts = input.videoFlightCountsByYear.takeIf { includeLocalHistory && range == null }
        val recordedCount = counts?.let { if (year == null) it.values.sum() else it[year] ?: 0L }
        val combinedKm = counts?.let {
            val distances = it.filter { (y, n) -> (year == null || y == year) && n > 0 }.keys.map { y -> input.videoFlightDistancesByYear[y] }
            if (distances.any { km -> km == null || !km.isFinite() || km < 0 }) null
            else distances.filterNotNull().sum().takeIf { km -> km.isFinite() && km <= io.tripventory.shared.domain.motion.MotionFactLimits.MAX_COUNT.toDouble() }?.roundToLong()
        }
        // Keep the main passport complete and leave timed-only details to explicitly scoped cards.
        if (recordedCount != null && (recordedCount != flights.size.toLong() || combinedKm == null)) {
            if (recordedCount == 0L && (!lifetime || (input.countriesVisited ?: 0) == 0)) return null
            val lines = buildList {
                if (year != null) add(WrappedLine("wrapped.line.year", WrappedValue.Year(year), WrappedLineKind.DATE))
                if (recordedCount > 0) add(fig("wrapped.line.flights", WrappedValue.Count(recordedCount)))
                combinedKm?.takeIf { it > 0 }?.let { add(fig("wrapped.line.distance", WrappedValue.Kilometres(it))) }
                if (lifetime) input.countriesVisited?.let { add(fig("wrapped.line.countries", WrappedValue.Count(it.toLong()))) }
            }
            return WrappedSlide(if (lifetime) WrappedSlideKind.LIFETIME_PASSPORT else WrappedSlideKind.YEAR_PASSPORT, lines = lines)
        }
        // A journey with only trips or visits still gets its period card, so every slide of the deck says which dates it covers.
        val otherActivity = range != null && (input.trips.isNotEmpty() || input.places.isNotEmpty())
        if (flights.isEmpty() && !otherActivity && (!lifetime || (input.countriesVisited ?: 0) == 0)) return null
        val visited = codes(flights).toSet()
        val rarest = rarestAirport(visited, airports)
        val measured = flights.filter { it.distanceKm != null }
        val longest = measured.maxWithOrNull(compareBy<WrappedFlight> { it.distanceKm!! }.thenByDescending { route(it) })
        val shortest = if (measured.size >= 2) measured.minWithOrNull(compareBy<WrappedFlight> { it.distanceKm!! }.thenBy { route(it) }) else null
        val km = measured.sumOf { it.distanceKm!! }
        val countries = visited.mapNotNull { airports[it]?.country }.toSet()
        val busiest = flights.groupingBy { it.year to it.month }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<Pair<Int, Int>, Int>> { it.value }.thenBy { it.key.first }.thenBy { it.key.second }).firstOrNull()
        val lines = buildList {
            if (year != null) add(WrappedLine("wrapped.line.year", WrappedValue.Year(year), WrappedLineKind.DATE))
            if (range != null) add(WrappedLine("wrapped.line.period", WrappedValue.DateRange(range.start, range.end), WrappedLineKind.DATE))
            if (flights.isNotEmpty()) add(fig("wrapped.line.flights", WrappedValue.Count(flights.size.toLong())))
            if (combinedKm != null && recordedCount != null && recordedCount > 0) {
                add(fig("wrapped.line.distance", WrappedValue.Kilometres(combinedKm)))
            } else if (measured.isNotEmpty()) add(fig("wrapped.line.distance", WrappedValue.Kilometres(km.toLong())))
            val totalKm = combinedKm?.toDouble() ?: km
            if (totalKm >= 1000) add(fig("wrapped.line.earth_laps", WrappedValue.Decimal(totalKm / EARTH_CIRCUMFERENCE_KM)))
            if (visited.isNotEmpty()) add(fig("wrapped.line.airports", WrappedValue.Count(visited.size.toLong())))
            if (countries.isNotEmpty() && (year == null || range != null)) add(fig("wrapped.line.airport_countries", WrappedValue.Count(countries.size.toLong())))
            if (lifetime) input.countriesVisited?.let { add(fig("wrapped.line.countries", WrappedValue.Count(it.toLong()))) }
            val airlines = flights.mapNotNull { it.airline }.toSet()
            if (airlines.isNotEmpty()) add(fig("wrapped.line.airlines", WrappedValue.Count(airlines.size.toLong())))
            val types = flights.mapNotNull { it.aircraftType }.toSet()
            if (types.isNotEmpty()) add(fig("wrapped.line.aircraft_types", WrappedValue.Count(types.size.toLong())))
            if (longest != null) {
                add(name("wrapped.line.longest_flight", route(longest), notes = listOfNotNull(
                    WrappedNote(WrappedValue.Kilometres(longest.distanceKm!!.toLong())),
                    longest.flightNumber?.let { WrappedNote(WrappedValue.Text(it), WrappedLineKind.FLIGHT_NUMBER) }
                )))
            }
            if (shortest != null) {
                add(name("wrapped.line.shortest_flight", route(shortest), notes = listOf(WrappedNote(WrappedValue.Kilometres(shortest.distanceKm!!.toLong())))))
            }
            if (busiest != null && flights.size >= 2) {
                val (y, m) = busiest.key
                add(WrappedLine("wrapped.line.busiest_month", WrappedValue.Month(m, if (lifetime || range?.spansYears == true) y else null), WrappedLineKind.DATE, notes = listOf(counted(busiest.value, "wrapped.note.flights"))))
            }
            topBy(flights) { route(it) }?.takeIf { it.second >= 2 }?.let {
                add(name("wrapped.line.top_route", it.first, notes = listOf(counted(it.second, "wrapped.note.flights"))))
            }
            topBy(codes(flights)) { it }?.takeIf { it.second >= 2 }?.let { (code, n) ->
                add(mostVisited(airports[code], code, n))
            }
            rarest?.let { add(airportLine("wrapped.line.rarest_airport", it)) }
        }
        return WrappedSlide(when { range != null -> WrappedSlideKind.JOURNEY_PASSPORT; lifetime -> WrappedSlideKind.LIFETIME_PASSPORT; else -> WrappedSlideKind.YEAR_PASSPORT }, tier = rarest?.tier, lines = lines)
    }

    /** The Worldmark and the Atlas Cover (TV-351): lifetime only, since sets and places carry no acquisition date. */
    private fun worldmark(input: WrappedInput): List<WrappedSlide> {
        val rings = AtlasRings.of(input)
        if (!AtlasRings.hasAnything(rings)) return emptyList()
        val rarest = rings.mapNotNull { it.tier }.maxOrNull()
        fun total(d: AtlasRingDomain) = rings.first { it.domain == d }.collected?.takeIf { it > 0 }
        val totals = listOfNotNull(
            total(AtlasRingDomain.COUNTRIES)?.let { fig("wrapped.line.countries", WrappedValue.Count(it.toLong())) },
            total(AtlasRingDomain.AIRPORTS)?.let { fig("wrapped.line.airports", WrappedValue.Count(it.toLong())) },
            total(AtlasRingDomain.PLACES)?.let { fig("wrapped.line.sights_seen", WrappedValue.Count(it.toLong())) },
            total(AtlasRingDomain.SETS)?.let { fig("wrapped.line.sets_completed", WrappedValue.Count(it.toLong())) },
            total(AtlasRingDomain.AIRCRAFT)?.let { fig("wrapped.line.aircraft_types", WrappedValue.Count(it.toLong())) }
        )
        val lens = fig("wrapped.line.lens", WrappedValue.TextKey("wrapped.lifetime"))
        return listOf(
            WrappedSlide(WrappedSlideKind.WORLDMARK, tier = rarest, lines = listOf(lens), rings = rings),
            // Three labelled totals: the first three domains that have one, then the lens.
            WrappedSlide(WrappedSlideKind.ATLAS_COVER, tier = rarest, lines = totals.take(3) + lens, rings = rings)
        )
    }

    private fun airportCollector(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val visited = codes(flights).toSet().mapNotNull { airports[it] }
        if (visited.isEmpty()) return null
        val rarest = rarestAirport(visited.map { it.code }.toSet(), airports)
        val located = visited.filter { it.latitude != null && it.longitude != null }
        val countries = visited.mapNotNull { it.country }.toSet()
        val closed = visited.count { it.vaulted }
        val lines = buildList {
            add(fig("wrapped.line.airports", WrappedValue.Count(visited.size.toLong())))
            if (countries.isNotEmpty()) add(fig("wrapped.line.airport_countries", WrappedValue.Count(countries.size.toLong())))
            topBy(codes(flights)) { it }?.takeIf { it.second >= 2 }?.let { (code, n) ->
                add(mostVisited(airports[code], code, n))
            }
            rarest?.let { add(airportLine("wrapped.line.rarest_airport", it)) }
            if (closed > 0) add(fig("wrapped.line.closed_airports", WrappedValue.Count(closed.toLong())))
            if (located.size >= 2) {
                add(airportLine("wrapped.line.northernmost", located.maxWith(compareBy<WrappedAirport> { it.latitude!! }.thenByDescending { it.code })))
                add(airportLine("wrapped.line.southernmost", located.minWith(compareBy<WrappedAirport> { it.latitude!! }.thenBy { it.code })))
                add(airportLine("wrapped.line.easternmost", located.maxWith(compareBy<WrappedAirport> { it.longitude!! }.thenByDescending { it.code })))
                add(airportLine("wrapped.line.westernmost", located.minWith(compareBy<WrappedAirport> { it.longitude!! }.thenBy { it.code })))
            }
        }
        return WrappedSlide(WrappedSlideKind.AIRPORT_COLLECTOR, WrappedDomain.AIRPORT, rarest?.tier, closed > 0, lines = lines)
    }

    private fun fleetRecap(flights: List<WrappedFlight>, previousTypes: Set<String>?): WrappedSlide? {
        val typed = flights.filter { it.aircraftType != null }
        if (typed.isEmpty()) return null
        val types = typed.mapNotNull { it.aircraftType }.toSet()
        val rarest = typed.filter { it.aircraftTier != null }
            .maxWithOrNull(compareBy<WrappedFlight> { it.aircraftTier!!.ordinal }.thenByDescending { it.aircraftType!! })
        val airlines = flights.mapNotNull { it.airline }.toSet()
        val lines = buildList {
            add(fig("wrapped.line.aircraft_types", WrappedValue.Count(types.size.toLong())))
            if (previousTypes != null) {
                val newCount = types.count { it !in previousTypes }
                if (newCount > 0) add(fig("wrapped.line.new_aircraft_types", WrappedValue.Count(newCount.toLong())))
            }
            if (airlines.isNotEmpty()) add(fig("wrapped.line.airlines", WrappedValue.Count(airlines.size.toLong())))
            topBy(typed) { it.aircraftType }?.let { (type, n) ->
                add(name("wrapped.line.top_aircraft", type, notes = listOf(counted(n, "wrapped.note.flights"))))
            }
            rarest?.let { add(name("wrapped.line.rarest_aircraft", it.aircraftType!!)) }
            topBy(flights) { it.airline }?.let { (airline, n) ->
                add(name("wrapped.line.top_airline", airline, notes = listOf(counted(n, "wrapped.note.flights"))))
            }
            topBy(flights) { it.registration }?.let { add(WrappedLine("wrapped.line.top_tail", WrappedValue.Text(it.first), WrappedLineKind.FLIGHT_NUMBER)) }
        }
        return WrappedSlide(WrappedSlideKind.FLEET_RECAP, WrappedDomain.AIRCRAFT, rarest?.aircraftTier, lines = lines)
    }

    private const val MOON_KM = 384_400.0
    private const val TOP = 5
    private const val CHART_YEARS = 16

    private fun distance(flights: List<WrappedFlight>): WrappedSlide? {
        val measured = flights.filter { it.distanceKm != null }
        val km = measured.sumOf { it.distanceKm!! }
        if (km < 1000) return null
        val longest = measured.maxOf { it.distanceKm!! }
        return WrappedSlide(
            WrappedSlideKind.DISTANCE,
            lines = listOf(
                fig("wrapped.line.earth_laps", WrappedValue.Decimal(km / EARTH_CIRCUMFERENCE_KM)),
                fig("wrapped.line.distance", WrappedValue.Kilometres(km.toLong())),
                fig("wrapped.line.moon_trips", WrappedValue.Decimal(km / MOON_KM)),
                fig("wrapped.line.avg_flight", WrappedValue.Kilometres((km / measured.size).toLong())),
                fig("wrapped.line.flights", WrappedValue.Count(measured.size.toLong())),
                fig("wrapped.line.longest_flight", WrappedValue.Kilometres(longest.toLong()))
            )
        )
    }

    private fun byMonth(flights: List<WrappedFlight>): WrappedSlide? {
        if (flights.size < 2) return null
        val perMonth = flights.groupingBy { it.month }.eachCount()
        val busiest = perMonth.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).first()
        return WrappedSlide(
            WrappedSlideKind.FLIGHTS_BY_MONTH,
            lines = listOf(
                fig("wrapped.line.flights", WrappedValue.Count(flights.size.toLong())),
                WrappedLine("wrapped.line.busiest_month", WrappedValue.Month(busiest.key), WrappedLineKind.DATE, notes = listOf(counted(busiest.value, "wrapped.note.flights"))),
                fig("wrapped.line.active_months", WrappedValue.Count(perMonth.size.toLong()))
            ),
            chart = (1..12).map { WrappedBar(WrappedValue.Month(it), (perMonth[it] ?: 0).toLong()) }
        )
    }

    private fun byYear(flights: List<WrappedFlight>): WrappedSlide? {
        val perYear = flights.groupingBy { it.year }.eachCount()
        if (perYear.size < 2) return null
        val last = perYear.keys.max()
        val years = (maxOf(perYear.keys.min(), last - (CHART_YEARS - 1))..last)
        // The busiest year is picked among the charted years, so the figure and the chart never disagree.
        val busiest = perYear.entries.filter { it.key in years }
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).first()
        return WrappedSlide(
            WrappedSlideKind.FLIGHTS_BY_YEAR,
            lines = listOf(
                fig("wrapped.line.flights", WrappedValue.Count(flights.size.toLong())),
                WrappedLine("wrapped.line.busiest_year", WrappedValue.Year(busiest.key), WrappedLineKind.DATE, notes = listOf(counted(busiest.value, "wrapped.note.flights"))),
                fig("wrapped.line.years_flying", WrappedValue.Count((last - years.first + 1).toLong()))
            ),
            chart = years.map { WrappedBar(WrappedValue.Year(it), (perYear[it] ?: 0).toLong()) }
        )
    }

    private fun ranking(kind: WrappedSlideKind, heroKey: String, hero: Int, rows: List<WrappedRank>) =
        WrappedSlide(kind, lines = listOf(fig(heroKey, WrappedValue.Count(hero.toLong()))), ranking = rows)

    private fun <T> counts(items: List<T>, key: (T) -> String?): List<Pair<String, Int>> =
        items.mapNotNull(key).groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key to it.value }

    private fun topRoutes(flights: List<WrappedFlight>): WrappedSlide? {
        val routes = counts(flights) { route(it) }
        if (routes.size < 3) return null
        return ranking(WrappedSlideKind.TOP_ROUTES, "wrapped.line.routes", routes.size,
            routes.take(TOP).map { WrappedRank(it.first, null, it.second.toLong(), "wrapped.note.flights") })
    }

    private fun topAirports(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val visits = counts(codes(flights)) { it }
        if (visits.size < 3) return null
        return ranking(WrappedSlideKind.TOP_AIRPORTS, "wrapped.line.airports", visits.size,
            visits.take(TOP).map { (code, n) -> WrappedRank(airports[code]?.name ?: code, airports[code]?.place, n.toLong(), "wrapped.note.visits") })
    }

    private fun topAirlines(flights: List<WrappedFlight>): WrappedSlide? {
        val airlines = counts(flights) { it.airline }
        if (airlines.size < 2) return null
        return ranking(WrappedSlideKind.TOP_AIRLINES, "wrapped.line.airlines", airlines.size,
            airlines.take(TOP).map { WrappedRank(it.first, null, it.second.toLong(), "wrapped.note.flights") })
    }

    private fun topAircraft(flights: List<WrappedFlight>): WrappedSlide? {
        val types = counts(flights) { it.aircraftType }
        if (types.size < 2) return null
        return ranking(WrappedSlideKind.TOP_AIRCRAFT, "wrapped.line.aircraft_types", types.size,
            types.take(TOP).map { WrappedRank(it.first, null, it.second.toLong(), "wrapped.note.flights") })
    }

    /** The next quarter of the set (25/50/75/100 %) above the current count, with how many are still missing. */
    private fun nextGoal(set: WrappedSetProgress): WrappedLine? {
        val goal = listOf(25, 50, 75, 100).map { (set.total * it + 99) / 100 }.firstOrNull { it > set.collected } ?: return null
        return fig("wrapped.line.set_next", WrappedValue.Count(goal.toLong())).copy(notes = listOf(counted(goal - set.collected, "wrapped.note.to_go")))
    }

    private fun milestone(set: WrappedSetProgress) = WrappedSlide(
        kind = WrappedSlideKind.WORLD_SET_MILESTONE,
        domain = WrappedDomain.SET,
        tier = set.tier,
        subject = WrappedLine("wrapped.line.set_name", WrappedValue.TextKey(set.titleKey), WrappedLineKind.NAME),
        lines = listOf(
            fig("wrapped.line.set_progress", WrappedValue.Progress(set.collected, set.total)),
            fig("wrapped.line.set_percent", WrappedValue.Percent((set.collected * 100) / set.total)),
            fig("wrapped.line.set_left", WrappedValue.Count((set.total - set.collected).coerceAtLeast(0).toLong()))
        ) + listOfNotNull(nextGoal(set))
    )

    private fun card(item: WrappedCollectible) = WrappedSlide(
        kind = WrappedSlideKind.COLLECTOR_CARD,
        domain = item.domain,
        tier = item.tier,
        vaulted = item.vaulted,
        subject = (item.name?.let { WrappedValue.Text(it) } ?: item.titleKey?.let { WrappedValue.TextKey(it) })
            ?.let { WrappedLine("wrapped.line.card_name", it, WrappedLineKind.NAME, item.detail) },
        lines = item.facts
    )
}
