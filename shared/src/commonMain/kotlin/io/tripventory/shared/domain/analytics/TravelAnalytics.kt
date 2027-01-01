package io.tripventory.shared.domain.analytics

import kotlin.math.roundToLong
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan

enum class AnalyticsStatus { NEW, REVISITED, FIRST_UNKNOWN, POSSIBLE, ALL }

enum class AnalyticsItemKind { COUNTRY, AIRPORT, CITY, UNESCO, SIGHT, FLIGHT }

enum class AnalyticsUnknownReason { CROSSES_START, UNDATED_SOURCE }

enum class AnalyticsCoverageState { COMPLETE, PARTIAL, UNAVAILABLE }

data class AnalyticsCoverage(
    val state: AnalyticsCoverageState,
    val missingCount: Int,
)

data class AnalyticsKindSummary(
    val kind: AnalyticsKind,
    val inPeriod: Int,
    val new: Int,
    val revisited: Int,
    val firstUnknown: Int,
    val possible: Int,
    val undatedOnly: Int,
)

data class AnalyticsContinents(
    val inPeriod: Int,
    val new: Int,
)

data class AnalyticsFlights(
    val count: Int,
    val dateOnly: Int,
    val monthOnly: Int,
    val yearOnly: Int,
    val possible: Int,
    val distanceKm: Long,
    val distanceCoverage: AnalyticsCoverage,
    val minutesInAir: Long,
    val minutesCoverage: AnalyticsCoverage,
    val possibleDuplicates: Int,
)

data class AnalyticsComparison(
    val from: WrappedRange,
    val to: WrappedRange,
    val countries: Int,
    val newCountries: Int,
    val flights: Int,
    val newAirports: Int,
    val noEarlierRecords: Boolean,
    val earlierRecordsStart: LocalDate? = null,
    /** Current-year YTD only; never used to compute the same-date deltas. */
    val earlierFullYear: AnalyticsYear? = null,
)

data class AnalyticsYear(
    val year: Int,
    val countries: Int,
    val newCountries: Int,
    val flights: Int,
)

data class AnalyticsSummary(
    val period: AnalyticsPeriod,
    val recordsStart: LocalDate?,
    val kinds: List<AnalyticsKindSummary>,
    val continents: AnalyticsContinents,
    val flights: AnalyticsFlights,
    val comparison: AnalyticsComparison?,
    val byYear: List<AnalyticsYear>,
)

sealed interface AnalyticsItem {
    val firstDay: LocalDate?
    val sortId: String
}

data class AnalyticsEntityItem(
    val entityId: String,
    val kind: AnalyticsKind,
    val status: AnalyticsStatus,
    val stays: Int,
    val staysAtLeast: Boolean,
    val movements: Int?,
    override val firstDay: LocalDate?,
    val lastDay: LocalDate?,
    val unknownReason: AnalyticsUnknownReason?,
    val sourceRef: AnalyticsSource?,
    /** Separate visits of a country within a year, in order; empty when the records cannot tell. Not the same as [stays], see [TravelAnalytics.visits]. */
    val visits: List<WrappedSpan> = emptyList(),
) : AnalyticsItem {
    override val sortId: String = entityId
}

data class AnalyticsFlightItem(
    val segmentId: String,
    val status: AnalyticsStatus,
    val departureSpan: WrappedSpan,
    val datePrecision: AnalyticsDatePrecision,
    val originAirportId: String,
    val destinationAirportId: String?,
    val possibleDuplicate: Boolean,
) : AnalyticsItem {
    override val firstDay: LocalDate = departureSpan.start
    override val sortId: String = segmentId
}

internal enum class Placement { INSIDE, CROSSING, OUTSIDE, UNDATED }

/** Inclusive placement of one known interval. A missing bound is not a definite visit. */
internal fun classifyPeriodPlacement(
    start: LocalDate?,
    end: LocalDate?,
    from: LocalDate,
    to: LocalDate,
): Placement {
    if (start == null || end == null) return Placement.UNDATED
    return when {
        start >= from && end <= to -> Placement.INSIDE
        end >= from && start <= to -> Placement.CROSSING
        else -> Placement.OUTSIDE
    }
}

object TravelAnalytics {
    fun summarize(
        facts: AnalyticsFacts,
        period: AnalyticsPeriod,
        compare: Boolean = false,
        today: LocalDate,
    ): AnalyticsSummary {
        val range = effectiveRange(facts, period)
        val groups = mutableMapOf<AnalyticsKind, MutableMap<String, MutableList<AnalyticsEvidence>>>()
        if (period !is AnalyticsPeriod.Lifetime) {
            for (event in facts.evidence) {
                val entities = groups.getOrPut(event.kind) { mutableMapOf() }
                entities.getOrPut(event.entityId) { mutableListOf() }.add(event)
            }
        }
        val lifetime = if (period is AnalyticsPeriod.Lifetime) lifetimeSummary(facts) else null
        val kindSummaries = lifetime?.kinds ?: AnalyticsKind.entries.map { kind ->
            kindSummary(groups[kind]?.values.orEmpty(), kind, period, range)
        }
        val flightSummary = flightSummary(facts, range)
        return AnalyticsSummary(
            period = period,
            recordsStart = if (lifetime != null) lifetime.recordsStart else recordsStart(facts),
            kinds = kindSummaries,
            continents = lifetime?.continents ?: continentSummary(facts, range, period),
            flights = flightSummary,
            comparison = if (compare) comparison(
                facts, period, today,
                groups[AnalyticsKind.COUNTRY]?.values.orEmpty(),
                groups[AnalyticsKind.AIRPORT]?.values.orEmpty(),
            ) else null,
            byYear = lifetime?.years.orEmpty(),
        )
    }

    fun items(
        facts: AnalyticsFacts,
        period: AnalyticsPeriod,
        kind: AnalyticsItemKind,
        status: AnalyticsStatus,
    ): List<AnalyticsItem> {
        if (kind == AnalyticsItemKind.FLIGHT) {
            val range = effectiveRange(facts, period)
            val duplicateIds = possibleDuplicateSegmentIds(
                facts.flights.filter { flight ->
                    placement(flight.departureSpan, range, period is AnalyticsPeriod.Lifetime) == Placement.INSIDE
                },
            )
            return facts.flights
                .filter { flight ->
                    val placement = placement(flight.departureSpan, range, period is AnalyticsPeriod.Lifetime)
                    when (status) {
                        AnalyticsStatus.ALL -> placement == Placement.INSIDE
                        AnalyticsStatus.POSSIBLE -> placement == Placement.CROSSING
                        else -> false
                    }
                }
                .map { flight ->
                    AnalyticsFlightItem(
                        segmentId = flight.segmentId,
                        status = if (status == AnalyticsStatus.POSSIBLE) {
                            AnalyticsStatus.POSSIBLE
                        } else {
                            AnalyticsStatus.ALL
                        },
                        departureSpan = flight.departureSpan,
                        datePrecision = flight.datePrecision,
                        originAirportId = flight.originAirportId,
                        destinationAirportId = flight.destinationAirportId,
                        possibleDuplicate = flight.segmentId in duplicateIds,
                    )
                }
                .sortedWith(compareBy({ it.firstDay }, { it.sortId }))
        }

        val range = effectiveRange(facts, period)
        val evidenceKind = when (kind) {
            AnalyticsItemKind.FLIGHT -> return emptyList()
            AnalyticsItemKind.COUNTRY -> AnalyticsKind.COUNTRY
            AnalyticsItemKind.AIRPORT -> AnalyticsKind.AIRPORT
            AnalyticsItemKind.CITY -> AnalyticsKind.CITY
            AnalyticsItemKind.UNESCO -> AnalyticsKind.UNESCO
            AnalyticsItemKind.SIGHT -> AnalyticsKind.SIGHT
        }
        val relevant = facts.evidence.filter { it.kind == evidenceKind }
        val elsewhere = if (kind == AnalyticsItemKind.COUNTRY && period is AnalyticsPeriod.Year) {
            relevant.filter { it.span != null && it.exactDays }.sortedBy { it.span!!.start }
        } else null
        return relevant
            .groupBy { it.entityId }
            .mapNotNull { (entityId, evidence) ->
                val entityStatus = status(evidence, range, period) ?: return@mapNotNull null
                val requested = when (status) {
                    AnalyticsStatus.ALL -> entityStatus != AnalyticsStatus.POSSIBLE
                    AnalyticsStatus.POSSIBLE -> entityStatus == AnalyticsStatus.POSSIBLE
                    else -> entityStatus == status
                }
                if (!requested) return@mapNotNull null
                val item = entityItem(entityId, evidenceKind, evidence, entityStatus, range, period)
                if (elsewhere == null) item else item.copy(visits = visits(entityId, evidence.filter { placement(it.span, range, false) == Placement.INSIDE }, elsewhere))
            }
            .sortedWith(compareBy({ it.firstDay }, { it.sortId }))
    }

    fun items(
        facts: AnalyticsFacts,
        period: AnalyticsPeriod,
        kind: AnalyticsKind,
        status: AnalyticsStatus,
    ): List<AnalyticsItem> = items(facts, period, AnalyticsItemKind.valueOf(kind.name), status)

    /** Country card summary: same selected evidence and stay runs as ALL items, without item-only provenance/status work. */
    data class CountryOverview(val stays: Int, val staysAtLeast: Boolean, val lastExactDay: LocalDate?)

    fun countryOverview(facts: AnalyticsFacts, period: AnalyticsPeriod): Map<String, CountryOverview> {
        val range = effectiveRange(facts, period)
        val lifetime = period is AnalyticsPeriod.Lifetime
        class Stays {
            val exact = mutableListOf<WrappedSpan>()
            var uncertain = false
            var last: LocalDate? = null
        }
        val selected = mutableMapOf<String, Stays>()
        for (event in facts.evidence) {
            if (event.kind != AnalyticsKind.COUNTRY) continue
            val span = event.span
            if (!lifetime && placement(span, range, false) != Placement.INSIDE) continue
            val stays = selected.getOrPut(event.entityId) { Stays() }
            if (span != null && event.exactDays) {
                stays.exact.add(span)
                val last = stays.last
                if (last == null || span.end > last) stays.last = span.end
            } else {
                stays.uncertain = true
            }
        }
        return selected.mapValues { (_, stays) ->
            CountryOverview(maxOf(exactDayRuns(stays.exact), if (stays.uncertain) 1 else 0), stays.uncertain, stays.last)
        }
    }

    /** Overview's airport count/top movements need no stay sorting, source labels or per-entity item DTOs. */
    fun airportMovements(facts: AnalyticsFacts, period: AnalyticsPeriod): Map<String, Int> {
        val range = effectiveRange(facts, period)
        val lifetime = period is AnalyticsPeriod.Lifetime
        val result = mutableMapOf<String, Int>()
        for (event in facts.evidence) {
            if (event.kind != AnalyticsKind.AIRPORT) continue
            val placement = placement(event.span, range, lifetime)
            if (placement == Placement.INSIDE) result[event.entityId] = (result[event.entityId] ?: 0) + 1
            else if (lifetime && placement == Placement.UNDATED && event.entityId !in result) result[event.entityId] = 0
        }
        return result
    }

    private fun effectiveRange(
        facts: AnalyticsFacts,
        period: AnalyticsPeriod,
    ): WrappedRange? = when (period) {
        is AnalyticsPeriod.Through -> {
            val firstYear = recordsStart(facts)?.year ?: period.year
            period.copy(firstEvidenceYear = firstYear).range()
        }
        else -> period.range()
    }

    private fun placement(
        span: WrappedSpan?,
        range: WrappedRange?,
        lifetime: Boolean,
    ): Placement {
        if (lifetime) {
            return if (span == null) Placement.UNDATED else Placement.INSIDE
        }
        if (span == null) return Placement.UNDATED
        val boundedRange = range ?: return Placement.OUTSIDE
        return classifyPeriodPlacement(span.start, span.end, boundedRange.start, boundedRange.end)
    }

    private fun status(
        evidence: List<AnalyticsEvidence>,
        range: WrappedRange?,
        period: AnalyticsPeriod,
    ): AnalyticsStatus? {
        if (period is AnalyticsPeriod.Lifetime) return AnalyticsStatus.ALL
        return range?.let { boundedEntityStatus(evidence, it) }
    }

    /** Single classification for one entity over a bounded period, shared by Analytics and Explore. */
    internal fun boundedEntityStatus(
        evidence: List<AnalyticsEvidence>,
        boundedRange: WrappedRange,
    ): AnalyticsStatus? {
        var inside = false
        var earlier = false
        var crossing = false
        var crossesStart = false
        for (event in evidence) {
            val span = event.span ?: continue
            when (placement(span, boundedRange, false)) {
                Placement.INSIDE -> inside = true
                Placement.CROSSING -> {
                    crossing = true
                    if (span.start < boundedRange.start) crossesStart = true
                }
                else -> if (span.end < boundedRange.start) earlier = true
            }
            if (inside && earlier) return AnalyticsStatus.REVISITED
        }
        if (!inside) return if (crossing) AnalyticsStatus.POSSIBLE else null
        if (!crossesStart) return AnalyticsStatus.NEW

        // Only a crossing from an independent source makes the first visit uncertain.
        val insideSources = evidence.filter { placement(it.span, boundedRange, false) == Placement.INSIDE }
            .mapTo(hashSetOf()) { it.source }
        val independent = evidence.any {
            it.span != null && it.span.start < boundedRange.start &&
                it.span.end >= boundedRange.start && it.source !in insideSources
        }
        return if (independent) AnalyticsStatus.FIRST_UNKNOWN else AnalyticsStatus.NEW
    }

    private class LifetimeSummary(
        val recordsStart: LocalDate?,
        val kinds: List<AnalyticsKindSummary>,
        val continents: AnalyticsContinents,
        val years: List<AnalyticsYear>,
    )

    private fun lifetimeSummary(facts: AnalyticsFacts): LifetimeSummary {
        var earliest: LocalDate? = null
        val years = hashSetOf<Int>()
        val continents = hashSetOf<String>()
        val countryEvents = hashMapOf<String, MutableList<AnalyticsEvidence>>()
        val present = Array(AnalyticsKind.entries.size) { hashSetOf<String>() }
        val dated = Array(AnalyticsKind.entries.size) { hashSetOf<String>() }
        for (event in facts.evidence) {
            val first = present[event.kind.ordinal].add(event.entityId)
            if (first && event.kind == AnalyticsKind.COUNTRY) {
                continents.addAll(facts.continentsOf[event.entityId].orEmpty())
            }
            val span = event.span ?: continue
            if (earliest == null || span.start < earliest) earliest = span.start
            dated[event.kind.ordinal].add(event.entityId)
            years.add(span.start.year)
            if (span.end.year != span.start.year) years.add(span.end.year)
            if (event.kind == AnalyticsKind.COUNTRY) {
                countryEvents.getOrPut(event.entityId) { mutableListOf() }.add(event)
            }
        }
        val kinds = AnalyticsKind.entries.map { kind ->
            val count = present[kind.ordinal].size
            AnalyticsKindSummary(kind, count, 0, 0, 0, 0, count - dated[kind.ordinal].size)
        }
        val flightsByYear = mutableMapOf<Int, Int>()
        for (flight in facts.flights) {
            val span = flight.departureSpan
            if (earliest == null || span.start < earliest) earliest = span.start
            val year = span.start.year
            years.add(year)
            if (year == span.end.year) flightsByYear[year] = (flightsByYear[year] ?: 0) + 1
            else years.add(span.end.year)
        }
        return LifetimeSummary(earliest, kinds, AnalyticsContinents(continents.size, 0),
            byYear(flightsByYear, years, countryEvents.values))
    }

    private fun kindSummary(
        groups: Collection<List<AnalyticsEvidence>>,
        kind: AnalyticsKind,
        period: AnalyticsPeriod,
        range: WrappedRange?,
    ): AnalyticsKindSummary {
        val statuses = groups.mapNotNull { status(it, range, period) }
        val undatedOnly = when (period) {
            is AnalyticsPeriod.Lifetime,
            is AnalyticsPeriod.Through,
            -> groups.count { values -> values.all { it.span == null } }
            else -> 0
        }
        return AnalyticsKindSummary(
            kind = kind,
            inPeriod = statuses.count { it != AnalyticsStatus.POSSIBLE },
            new = statuses.count { it == AnalyticsStatus.NEW },
            revisited = statuses.count { it == AnalyticsStatus.REVISITED },
            firstUnknown = statuses.count { it == AnalyticsStatus.FIRST_UNKNOWN },
            possible = statuses.count { it == AnalyticsStatus.POSSIBLE },
            undatedOnly = undatedOnly,
        )
    }

    private fun continentSummary(
        facts: AnalyticsFacts,
        range: WrappedRange?,
        period: AnalyticsPeriod,
    ): AnalyticsContinents {
        val byContinent = facts.evidence
            .asSequence()
            .filter { it.kind == AnalyticsKind.COUNTRY }
            .flatMap { item -> facts.continentsOf[item.entityId].orEmpty().asSequence().map { it to item } }
            .groupBy({ it.first }, { it.second })
            .values
        val inPeriod = byContinent.count { values ->
            period is AnalyticsPeriod.Lifetime || values.any { placement(it.span, range, false) == Placement.INSIDE }
        }
        val new = byContinent.count { values -> status(values, range, period) == AnalyticsStatus.NEW }
        return AnalyticsContinents(inPeriod = inPeriod, new = new)
    }

    private fun flightSummary(
        facts: AnalyticsFacts,
        range: WrappedRange?,
    ): AnalyticsFlights {
        val inside = if (range == null) facts.flights else facts.flights.filter {
            placement(it.departureSpan, range, false) == Placement.INSIDE
        }
        val possible = if (range == null) 0 else facts.flights.count {
            placement(it.departureSpan, range, false) == Placement.CROSSING
        }
        var distanceMissing = 0
        var minutesMissing = 0
        var distance = 0.0
        var minutes = 0L
        var dateOnly = 0
        var monthOnly = 0
        var yearOnly = 0
        for (flight in inside) {
            val km = flight.distanceKm
            if (km == null) distanceMissing++ else distance += km
            val air = flight.airMinutes
            if (flight.datePrecision != AnalyticsDatePrecision.EXACT_INSTANT || air == null) minutesMissing++
            else minutes += air
            when (flight.datePrecision) {
                AnalyticsDatePrecision.DATE_ONLY -> dateOnly++
                AnalyticsDatePrecision.MONTH -> monthOnly++
                AnalyticsDatePrecision.YEAR -> yearOnly++
                else -> Unit
            }
        }
        return AnalyticsFlights(
            count = inside.size,
            dateOnly = dateOnly,
            monthOnly = monthOnly,
            yearOnly = yearOnly,
            possible = possible,
            distanceKm = distance.roundToLong(),
            distanceCoverage = coverage(distanceMissing, inside.size),
            minutesInAir = minutes,
            minutesCoverage = coverage(minutesMissing, inside.size),
            possibleDuplicates = possibleDuplicateCount(inside),
        )
    }

    private fun coverage(missingCount: Int, total: Int): AnalyticsCoverage = AnalyticsCoverage(
        state = when (missingCount) {
            0 -> AnalyticsCoverageState.COMPLETE
            total -> AnalyticsCoverageState.UNAVAILABLE
            else -> AnalyticsCoverageState.PARTIAL
        },
        missingCount = missingCount,
    )

    // Store the existing flight object for a singleton day/route. Only repeated keys
    // need mutable counters (and normalized flight numbers). This retains exact pair counts
    // without allocating a counter object for every unique historical day/route.
    private class DuplicateCounts {
        private var total = 0
        private var unknown = 0
        private var known: MutableMap<String, Int>? = null

        fun add(number: String?): Int {
            val pairs = if (number == null) {
                unknown++
                total
            } else {
                val numbers = known ?: mutableMapOf<String, Int>().also { known = it }
                val same = numbers[number] ?: 0
                numbers[number] = same + 1
                unknown + same
            }
            total++
            return pairs
        }
    }

    // A duplicate needs a shared departure day. A 4 KiB bitmap can rule this
    // out without allocating route keys. Repeated days and modulo collisions
    // both fall back to the exact route, date and flight-number comparison.
    private fun distinctDepartureDays(flights: List<AnalyticsFlight>): Boolean {
        val seen = IntArray(1024)
        for (flight in flights) {
            val day = flight.departureSpan.start.toEpochDays().toInt() and 0x7fff
            val word = day ushr 5
            val bit = 1 shl (day and 31)
            if ((seen[word] and bit) != 0) return false
            seen[word] = seen[word] or bit
        }
        return true
    }

    private fun possibleDuplicateCount(flights: List<AnalyticsFlight>): Int {
        if (flights.size >= 128 && distinctDepartureDays(flights)) return 0
        val firstOrLastByKey = mutableMapOf<Triple<String, String?, LocalDate>, AnalyticsFlight>()
        val duplicates = mutableMapOf<Triple<String, String?, LocalDate>, DuplicateCounts>()
        var pairs = 0
        for (flight in flights) {
            if (!eligibleDuplicateDay(flight)) continue
            val key = Triple(flight.originAirportId, flight.destinationAirportId, flight.departureSpan.start)
            val previous = firstOrLastByKey.put(key, flight) ?: continue
            val group = duplicates.getOrPut(key) {
                DuplicateCounts().also { it.add(knownFlightNumber(previous)) }
            }
            pairs += group.add(knownFlightNumber(flight))
        }
        return pairs
    }

    private fun possibleDuplicateSegmentIds(flights: List<AnalyticsFlight>): Set<String> =
        buildSet {
            duplicateDayGroups(flights).forEach { group ->
                val known = group.mapNotNull(::knownFlightNumber).groupingBy { it }.eachCount()
                val unknown = group.size - known.values.sum()
                group.forEach { flight ->
                    if (unknown > 0 || (knownFlightNumber(flight)?.let(known::get) ?: 0) > 1) {
                        add(flight.segmentId)
                    }
                }
            }
        }

    private fun knownFlightNumber(flight: AnalyticsFlight): String? =
        flight.flightNumber?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

    private fun eligibleDuplicateDay(flight: AnalyticsFlight): Boolean =
        flight.destinationAirportId != null && flight.departureSpan.start == flight.departureSpan.end &&
            when (flight.datePrecision) {
                AnalyticsDatePrecision.EXACT_INSTANT, AnalyticsDatePrecision.EXACT_DAY, AnalyticsDatePrecision.DATE_ONLY -> true
                else -> false
            }

    private fun duplicateDayGroups(flights: List<AnalyticsFlight>): Collection<List<AnalyticsFlight>> =
        flights.filter(::eligibleDuplicateDay).groupBy { Triple(it.originAirportId, it.destinationAirportId, it.departureSpan.start) }
            .values.filter { it.size > 1 }

    private fun comparison(
        facts: AnalyticsFacts,
        period: AnalyticsPeriod,
        today: LocalDate,
        countries: Collection<List<AnalyticsEvidence>>,
        airports: Collection<List<AnalyticsEvidence>>,
    ): AnalyticsComparison? {
        val ranges = when (period) {
            is AnalyticsPeriod.Year -> {
                if (period.year == today.year) {
                    val earlierToday = today.plus(-1, DateTimeUnit.YEAR)
                    WrappedRange(LocalDate(period.year, 1, 1), today) to
                        WrappedRange(LocalDate(period.year - 1, 1, 1), earlierToday)
                } else {
                    AnalyticsPeriod.Year(period.year).range() to
                        AnalyticsPeriod.Year(period.year - 1).range()
                }
            }
            is AnalyticsPeriod.Month -> {
                AnalyticsPeriod.Month(period.year, period.month).range() to
                    AnalyticsPeriod.Month(period.year - 1, period.month).range()
            }
            else -> return null
        }
        val currentRange = ranges.first
        val earlierRange = ranges.second
        val recordsStart = recordsStart(facts)
        val hasEarlierRecords = recordsStart != null && recordsStart <= earlierRange.end
        val earlierRecordsStart = recordsStart?.takeIf { it >= earlierRange.start && it <= earlierRange.end }
        val earlierFullYear = if (period is AnalyticsPeriod.Year && period.year == today.year &&
            recordsStart != null && recordsStart.year <= earlierRange.start.year
        ) yearSummary(facts, countries, earlierRange.start.year) else null
        if (!hasEarlierRecords) {
            return AnalyticsComparison(
                from = currentRange,
                to = earlierRange,
                countries = 0,
                newCountries = 0,
                flights = 0,
                newAirports = 0,
                noEarlierRecords = true,
                earlierFullYear = earlierFullYear,
            )
        }
        return AnalyticsComparison(
            from = currentRange,
            to = earlierRange,
            countries = inPeriodCount(countries, currentRange) -
                inPeriodCount(countries, earlierRange),
            newCountries = newCount(countries, currentRange) -
                newCount(countries, earlierRange),
            flights = flightCount(facts, currentRange) - flightCount(facts, earlierRange),
            newAirports = newCount(airports, currentRange) -
                newCount(airports, earlierRange),
            noEarlierRecords = false,
            earlierRecordsStart = earlierRecordsStart,
            earlierFullYear = earlierFullYear,
        )
    }

    private fun flightCount(facts: AnalyticsFacts, range: WrappedRange): Int =
        facts.flights.count { placement(it.departureSpan, range, false) == Placement.INSIDE }

    private fun inPeriodCount(
        groups: Collection<List<AnalyticsEvidence>>,
        range: WrappedRange,
    ): Int = groups.count { values ->
        values.any { placement(it.span, range, false) == Placement.INSIDE }
    }

    private fun newCount(
        groups: Collection<List<AnalyticsEvidence>>,
        range: WrappedRange,
    ): Int = groups.count { boundedEntityStatus(it, range) == AnalyticsStatus.NEW }

    private fun byYear(
        flights: Map<Int, Int>,
        years: Set<Int>,
        countryEvents: Collection<List<AnalyticsEvidence>>,
    ): List<AnalyticsYear> {
        // A country may appear in many years, but only its earliest wholly contained
        // year can be new. Keep crossing evidence for the shared first-time classifier.
        val countries = mutableMapOf<Int, Int>()
        val newCountries = mutableMapOf<Int, Int>()
        fun MutableMap<Int, Int>.increment(year: Int) { this[year] = (this[year] ?: 0) + 1 }
        countryEvents.forEach { events ->
            val contained = mutableSetOf<Int>()
            events.forEach { event ->
                val span = event.span
                if (span != null && span.start.year == span.end.year) contained.add(span.start.year)
            }
            contained.forEach { countries.increment(it) }
            val first = contained.minOrNull() ?: return@forEach
            if (boundedEntityStatus(events, AnalyticsPeriod.Year(first).range()) == AnalyticsStatus.NEW) {
                newCountries.increment(first)
            }
        }
        return years.sorted().map { year ->
            AnalyticsYear(year, countries[year] ?: 0, newCountries[year] ?: 0, flights[year] ?: 0)
        }
    }

    private fun yearSummary(
        facts: AnalyticsFacts,
        countries: Collection<List<AnalyticsEvidence>>,
        year: Int,
    ): AnalyticsYear {
        val range = AnalyticsPeriod.Year(year).range()
        return AnalyticsYear(
            year = year,
            countries = inPeriodCount(countries, range),
            newCountries = newCount(countries, range),
            flights = flightCount(facts, range),
        )
    }

    private fun entityItem(
        entityId: String,
        kind: AnalyticsKind,
        evidence: List<AnalyticsEvidence>,
        entityStatus: AnalyticsStatus,
        range: WrappedRange?,
        period: AnalyticsPeriod,
    ): AnalyticsEntityItem {
        val inside = evidence.filter { placement(it.span, range, period is AnalyticsPeriod.Lifetime) == Placement.INSIDE }
        val crossing = evidence.filter { placement(it.span, range, period is AnalyticsPeriod.Lifetime) == Placement.CROSSING }
        val selected = when {
            period is AnalyticsPeriod.Lifetime -> evidence
            inside.isNotEmpty() -> inside
            crossing.isNotEmpty() -> crossing
            else -> evidence
        }
        val datedSelected = selected.mapNotNull { it.span }
        val exactDays = inside.filter { it.exactDays }.mapNotNull { it.span }
        val coarse = inside.filter { it.span != null && !it.exactDays }
        val movements = if (kind == AnalyticsKind.AIRPORT) inside.size else null
        // A coarse observation can describe an already known stay. Its span is not
        // proof of a separate trip, nor are repeated coarse observations independent stays.
        val uncertainStay = coarse.isNotEmpty() ||
            (period is AnalyticsPeriod.Lifetime && evidence.any { it.span == null })
        val stays = maxOf(exactDayRuns(exactDays), if (uncertainStay) 1 else 0)
        return AnalyticsEntityItem(
            entityId = entityId,
            kind = kind,
            status = entityStatus,
            stays = stays,
            staysAtLeast = uncertainStay,
            movements = movements,
            firstDay = datedSelected.minOfOrNull { it.start },
            lastDay = datedSelected.maxOfOrNull { it.end },
            unknownReason = when {
                entityStatus == AnalyticsStatus.FIRST_UNKNOWN -> AnalyticsUnknownReason.CROSSES_START
                entityStatus == AnalyticsStatus.NEW && evidence.any { it.span == null } ->
                    AnalyticsUnknownReason.UNDATED_SOURCE
                else -> null
            },
            sourceRef = selected.minWithOrNull(
                compareBy<AnalyticsEvidence> { it.span?.start ?: LocalDate(9999, 12, 31) }
                    .thenBy { it.source.kind }
                    .thenBy { it.source.id },
            )?.source,
        )
    }

    /**
     * The separate visits of one country. [AnalyticsEntityItem.stays] counts runs of recorded days, so a landing on the 1st and a
     * sight on the 5th are two; for "came back" that is not enough. A later run is another visit only when a different country is
     * on record between the two, or when more than [LONG_GAP_DAYS] days lie between them. A record known to a month is a visit of
     * its own only when no other record lies in the same or a neighbouring month. A record known only to a year says nothing
     * about order, so the country then has no list.
     */
    internal fun visits(entityId: String, inside: List<AnalyticsEvidence>, elsewhere: List<AnalyticsEvidence>): List<WrappedSpan> {
        fun month(day: LocalDate) = day.year * 12 + day.month.ordinal
        val coarse = inside.filter { !it.exactDays }.map { it.span ?: return emptyList() }
        if (coarse.any { month(it.start) != month(it.end) }) return emptyList()
        val starts = elsewhere.map { it.span!!.start }
        fun wasElsewhere(from: LocalDate, to: LocalDate): Boolean {
            // Only whole days in between: on a shared day nobody knows which country came first.
            var i = starts.binarySearch { if (it <= from) -1 else 1 }.let { -it - 1 }
            while (i < elsewhere.size && starts[i] < to) {
                if (elsewhere[i].entityId != entityId && elsewhere[i].span!!.end < to) return true
                i++
            }
            return false
        }
        val visits = ArrayList<WrappedSpan>()
        for (span in inside.filter { it.exactDays }.mapNotNull { it.span }.sortedBy { it.start }) {
            val last = visits.lastOrNull()
            val gap = if (last == null) 0 else span.start.toEpochDays() - last.end.toEpochDays()
            if (last == null || gap > LONG_GAP_DAYS || (gap > 1 && wasElsewhere(last.end, span.start))) visits += span
            else if (span.end > last.end) visits[visits.lastIndex] = WrappedSpan(last.start, span.end)
        }
        val exact = visits.toList()
        var before: WrappedSpan? = null
        for (span in coarse.distinct().sortedBy { it.start }) {
            if (exact.any { month(span.start) in month(it.start) - 1..month(it.end) + 1 }) continue
            // Neighbouring months may be one stay across the end of a month.
            if (before != null && month(span.start) - month(before.end) <= 1) {
                before = WrappedSpan(before.start, span.end)
                visits[visits.lastIndex] = before
            } else { before = span; visits += span }
        }
        return visits.sortedBy { it.start }
    }

    private const val LONG_GAP_DAYS = 31

    private fun exactDayRuns(spans: List<WrappedSpan>): Int {
        if (spans.isEmpty()) return 0
        val sorted = spans.sortedBy { it.start }
        var runs = 1
        var currentEnd = sorted.first().end.toEpochDays()
        for (i in 1 until sorted.size) {
            val span = sorted[i]
            val end = span.end.toEpochDays()
            if (span.start.toEpochDays() > currentEnd + 1L) {
                runs++
                currentEnd = end
            } else if (end > currentEnd) {
                currentEnd = end
            }
        }
        return runs
    }

    private fun recordsStart(facts: AnalyticsFacts): LocalDate? {
        var earliest: LocalDate? = null
        for (event in facts.evidence) {
            val day = event.span?.start ?: continue
            if (earliest == null || day < earliest) earliest = day
        }
        for (flight in facts.flights) {
            val day = flight.departureSpan.start
            if (earliest == null || day < earliest) earliest = day
        }
        return earliest
    }
}
