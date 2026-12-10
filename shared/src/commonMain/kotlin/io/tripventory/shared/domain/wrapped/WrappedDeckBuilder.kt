package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier

/** Export sizes of a Wrapped slide, in pixels: the 9:16 story and the 4:5 feed portrait. */
enum class WrappedFormat(val widthPx: Int, val heightPx: Int) {
    STORY_9_16(1080, 1920),
    PORTRAIT_4_5(1080, 1350)
}

enum class WrappedSlideKind { YEAR_PASSPORT, LIFETIME_PASSPORT, AIRPORT_COLLECTOR, FLEET_RECAP, WORLD_SET_MILESTONE, COLLECTOR_CARD }

/** What a collectible or milestone is about; shown on a card even when every name is redacted. */
enum class WrappedDomain { COUNTRY, AIRPORT, LANDMARK, CAPITAL, AIRCRAFT, SET }

/** The privacy class of a line, which is what the redaction switches act on. */
enum class WrappedLineKind {
    /** A count, distance or progress figure. */
    FIGURE,
    /** A rarity tier. */
    RARITY,
    /** The name of a place, airport, route, airline or aircraft type. */
    NAME,
    /** A year or any other date. */
    DATE,
    /** A flight number or an aircraft registration (tail): identifiers that point at one flight or aircraft. */
    FLIGHT_NUMBER
}

/** The value of a line. Text and numbers are formatted per locale by the renderer; labels are UI text keys. */
sealed interface WrappedValue {
    data class Count(val value: Long) : WrappedValue
    data class Kilometres(val value: Long) : WrappedValue
    data class Year(val value: Int) : WrappedValue
    data class Text(val value: String) : WrappedValue
    /** A UI text key resolved by the renderer (for example the title of an achievement family). */
    data class TextKey(val key: String) : WrappedValue
    data class Tier(val tier: RarityTier) : WrappedValue
    data class Progress(val collected: Int, val total: Int) : WrappedValue
}

/** One label/value row of a slide. [labelKey] is a UI text key. */
data class WrappedLine(val labelKey: String, val value: WrappedValue, val kind: WrappedLineKind)

/** [tier] colours the slide; [vaulted] marks a permanently closed commercial icon. The first line is the hero figure. */
data class WrappedSlide(
    val kind: WrappedSlideKind,
    val domain: WrappedDomain? = null,
    val tier: RarityTier? = null,
    val vaulted: Boolean = false,
    val lines: List<WrappedLine>
)

/** Redaction switches (all off by default): *Hide dates*, *Hide flight numbers* and *Figures & Rarity only*. */
data class WrappedRedaction(
    val hideDates: Boolean = false,
    val hideFlightNumbers: Boolean = false,
    val figuresAndRarityOnly: Boolean = false
) {
    fun allows(kind: WrappedLineKind): Boolean = when (kind) {
        WrappedLineKind.FIGURE, WrappedLineKind.RARITY -> true
        WrappedLineKind.DATE -> !hideDates && !figuresAndRarityOnly
        WrappedLineKind.FLIGHT_NUMBER -> !hideFlightNumbers && !figuresAndRarityOnly
        WrappedLineKind.NAME -> !figuresAndRarityOnly
    }

    fun apply(slide: WrappedSlide): WrappedSlide = slide.copy(lines = slide.lines.filter { allows(it.kind) })
}

/** A completed flight reduced to what the Wrapped slides use. Unknown facts stay null (Tier E). */
data class WrappedFlight(
    val year: Int,
    val originCode: String,
    val destinationCode: String,
    val flightNumber: String? = null,
    val registration: String? = null,
    val aircraftType: String? = null,
    val aircraftTier: RarityTier? = null,
    val distanceKm: Double? = null
)

data class WrappedAirport(val code: String, val name: String, val tier: RarityTier? = null, val vaulted: Boolean = false)

/** Progress in one world set (an achievement family); [tier] is the highest unlocked trophy tier, null when none. */
data class WrappedSetProgress(val familyId: String, val titleKey: String, val collected: Int, val total: Int, val tier: RarityTier?)

/** One collected item that can become a single Collector Card; [name] or [titleKey] says what it is. */
data class WrappedCollectible(
    val id: String,
    val domain: WrappedDomain,
    /** Null for a vaulted item without a current tier: it still earns a card, drawn with the Vaulted mark only. */
    val tier: RarityTier?,
    val vaulted: Boolean = false,
    val name: String? = null,
    val titleKey: String? = null
)

data class WrappedInput(
    val flights: List<WrappedFlight> = emptyList(),
    val airports: List<WrappedAirport> = emptyList(),
    /** Lifetime figures; null when unknown (never shown as zero). */
    val countriesVisited: Int? = null,
    val totalTp: Int? = null,
    val sets: List<WrappedSetProgress> = emptyList(),
    val collectibles: List<WrappedCollectible> = emptyList()
)

/**
 * Deterministic Travel Wrapped slides (TV-270): a pure, read-time (Tier B) projection of what the user already has. The same input
 * always gives the same slides in the same order, a slide without data is left out and a missing figure is skipped, never invented
 * (Tier E). Collector Cards exist for Mythic and Legendary items and for Vaulted ones only. Redaction removes whole lines.
 */
object WrappedDeckBuilder {
    /** Items at or above this tier get their own Collector Card. */
    val CARD_FROM = RarityTier.LEGENDARY

    /** [year] null builds the lifetime deck; a year builds that year's deck. */
    fun build(input: WrappedInput, year: Int? = null, redaction: WrappedRedaction = WrappedRedaction()): List<WrappedSlide> {
        val flights = if (year == null) input.flights else input.flights.filter { it.year == year }
        val airportsByCode = input.airports.associateBy { it.code }
        val slides = buildList {
            passport(input, flights, airportsByCode, year)?.let(::add)
            airportCollector(flights, airportsByCode)?.let(::add)
            fleetRecap(flights)?.let(::add)
            // Sets and collectibles carry no acquisition date (Tier E), so they only appear in the lifetime deck.
            if (year == null) input.sets.filter { it.tier != null && it.total > 0 }
                .sortedWith(compareByDescending<WrappedSetProgress> { it.tier!!.ordinal }.thenBy { it.familyId })
                .forEach { add(milestone(it)) }
            if (year == null) input.collectibles.filter { it.vaulted || (it.tier ?: RarityTier.COMMON) >= CARD_FROM }
                .sortedWith(compareByDescending<WrappedCollectible> { it.vaulted }.thenByDescending { it.tier?.ordinal ?: -1 }.thenBy { it.id })
                .forEach { add(card(it)) }
        }
        return slides.map(redaction::apply).filter { it.lines.isNotEmpty() || it.kind == WrappedSlideKind.COLLECTOR_CARD }
    }

    private fun passport(input: WrappedInput, flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>, year: Int?): WrappedSlide? {
        val lifetime = year == null
        if (flights.isEmpty() && (!lifetime || (input.countriesVisited ?: 0) == 0)) return null
        val codes = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
        val rarest = rarestAirport(codes, airports)
        val longest = flights.filter { it.distanceKm != null }.maxWithOrNull(compareBy<WrappedFlight> { it.distanceKm!! }.thenByDescending { it.originCode + it.destinationCode })
        val lines = buildList {
            if (year != null) add(WrappedLine("wrapped.line.year", WrappedValue.Year(year), WrappedLineKind.DATE))
            if (flights.isNotEmpty()) add(WrappedLine("wrapped.line.flights", WrappedValue.Count(flights.size.toLong()), WrappedLineKind.FIGURE))
            val km = flights.mapNotNull { it.distanceKm }.sum()
            if (flights.any { it.distanceKm != null }) add(WrappedLine("wrapped.line.distance", WrappedValue.Kilometres(km.toLong()), WrappedLineKind.FIGURE))
            if (codes.isNotEmpty()) add(WrappedLine("wrapped.line.airports", WrappedValue.Count(codes.size.toLong()), WrappedLineKind.FIGURE))
            if (lifetime) {
                input.countriesVisited?.let { add(WrappedLine("wrapped.line.countries", WrappedValue.Count(it.toLong()), WrappedLineKind.FIGURE)) }
                input.totalTp?.let { add(WrappedLine("wrapped.line.tp", WrappedValue.Count(it.toLong()), WrappedLineKind.FIGURE)) }
            }
            if (rarest != null) {
                add(WrappedLine("wrapped.line.rarest_airport", WrappedValue.Text(rarest.name), WrappedLineKind.NAME))
                add(WrappedLine("wrapped.line.rarest_airport_tier", WrappedValue.Tier(rarest.tier!!), WrappedLineKind.RARITY))
            }
            if (longest != null) {
                add(WrappedLine("wrapped.line.longest_flight", WrappedValue.Text("${longest.originCode} → ${longest.destinationCode}"), WrappedLineKind.NAME))
                add(WrappedLine("wrapped.line.longest_flight_distance", WrappedValue.Kilometres(longest.distanceKm!!.toLong()), WrappedLineKind.FIGURE))
                longest.flightNumber?.let { add(WrappedLine("wrapped.line.longest_flight_number", WrappedValue.Text(it), WrappedLineKind.FLIGHT_NUMBER)) }
            }
        }
        return WrappedSlide(
            kind = if (lifetime) WrappedSlideKind.LIFETIME_PASSPORT else WrappedSlideKind.YEAR_PASSPORT,
            tier = rarest?.tier,
            lines = lines
        )
    }

    private fun rarestAirport(codes: Set<String>, airports: Map<String, WrappedAirport>): WrappedAirport? =
        codes.mapNotNull { airports[it] }.filter { it.tier != null }
            .maxWithOrNull(compareBy<WrappedAirport> { it.tier!!.ordinal }.thenByDescending { it.code })

    private fun airportCollector(flights: List<WrappedFlight>, airports: Map<String, WrappedAirport>): WrappedSlide? {
        val visited = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet().mapNotNull { airports[it] }
        if (visited.isEmpty()) return null
        val rated = visited.filter { it.tier != null }
        val rarest = rarestAirport(visited.map { it.code }.toSet(), airports)
        val lines = buildList {
            add(WrappedLine("wrapped.line.airports", WrappedValue.Count(visited.size.toLong()), WrappedLineKind.FIGURE))
            if (rated.isNotEmpty()) add(WrappedLine("wrapped.line.epic_airports", WrappedValue.Count(rated.count { it.tier!! >= RarityTier.EPIC }.toLong()), WrappedLineKind.FIGURE))
            val vaulted = visited.count { it.vaulted }
            if (vaulted > 0) add(WrappedLine("wrapped.line.vaulted_airports", WrappedValue.Count(vaulted.toLong()), WrappedLineKind.FIGURE))
            if (rarest != null) {
                add(WrappedLine("wrapped.line.rarest_airport", WrappedValue.Text(rarest.name), WrappedLineKind.NAME))
                add(WrappedLine("wrapped.line.rarest_airport_tier", WrappedValue.Tier(rarest.tier!!), WrappedLineKind.RARITY))
            }
        }
        return WrappedSlide(WrappedSlideKind.AIRPORT_COLLECTOR, WrappedDomain.AIRPORT, rarest?.tier, visited.any { it.vaulted }, lines)
    }

    private fun fleetRecap(flights: List<WrappedFlight>): WrappedSlide? {
        val typed = flights.filter { it.aircraftType != null }
        if (typed.isEmpty()) return null
        val byType = typed.groupingBy { it.aircraftType!! }.eachCount()
        val top = byType.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).first()
        val rarest = typed.filter { it.aircraftTier != null }
            .maxWithOrNull(compareBy<WrappedFlight> { it.aircraftTier!!.ordinal }.thenByDescending { it.aircraftType!! })
        val tail = flights.mapNotNull { it.registration }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).firstOrNull()
        val lines = buildList {
            add(WrappedLine("wrapped.line.aircraft_types", WrappedValue.Count(byType.size.toLong()), WrappedLineKind.FIGURE))
            add(WrappedLine("wrapped.line.top_aircraft", WrappedValue.Text(top.key), WrappedLineKind.NAME))
            add(WrappedLine("wrapped.line.top_aircraft_flights", WrappedValue.Count(top.value.toLong()), WrappedLineKind.FIGURE))
            if (rarest != null) {
                add(WrappedLine("wrapped.line.rarest_aircraft", WrappedValue.Text(rarest.aircraftType!!), WrappedLineKind.NAME))
                add(WrappedLine("wrapped.line.rarest_aircraft_tier", WrappedValue.Tier(rarest.aircraftTier!!), WrappedLineKind.RARITY))
            }
            if (tail != null) add(WrappedLine("wrapped.line.top_tail", WrappedValue.Text(tail.key), WrappedLineKind.FLIGHT_NUMBER))
        }
        return WrappedSlide(WrappedSlideKind.FLEET_RECAP, WrappedDomain.AIRCRAFT, rarest?.aircraftTier, false, lines)
    }

    private fun milestone(set: WrappedSetProgress) = WrappedSlide(
        kind = WrappedSlideKind.WORLD_SET_MILESTONE,
        domain = WrappedDomain.SET,
        tier = set.tier,
        lines = listOf(
            WrappedLine("wrapped.line.set_progress", WrappedValue.Progress(set.collected, set.total), WrappedLineKind.FIGURE),
            WrappedLine("wrapped.line.set_name", WrappedValue.TextKey(set.titleKey), WrappedLineKind.NAME),
            WrappedLine("wrapped.line.set_tier", WrappedValue.Tier(set.tier!!), WrappedLineKind.RARITY)
        )
    )

    private fun card(item: WrappedCollectible) = WrappedSlide(
        kind = WrappedSlideKind.COLLECTOR_CARD,
        domain = item.domain,
        tier = item.tier,
        vaulted = item.vaulted,
        lines = buildList {
            val subject = item.name?.let { WrappedValue.Text(it) } ?: item.titleKey?.let { WrappedValue.TextKey(it) }
            if (subject != null) add(WrappedLine("wrapped.line.card_name", subject, WrappedLineKind.NAME))
            item.tier?.let { add(WrappedLine("wrapped.line.card_tier", WrappedValue.Tier(it), WrappedLineKind.RARITY)) }
        }
    )
}
