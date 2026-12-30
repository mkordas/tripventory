package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier

/** A visited country as the user counts them; unknown facts stay null (Tier E). */
data class WrappedCountry(
    val name: String,
    /** ISO date of the most recent visit. */
    val lastVisitedOn: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Catalogue estimate of tourist arrivals a year. */
    val annualVisitors: Long? = null,
    /** Catalogue estimate of the population. */
    val population: Long? = null,
    /** A dependent territory rather than a country. */
    val dependent: Boolean = false,
    /** Public catalogue identity, never inferred from a localized name. */
    val mapKey: String? = null,
    val flagAssetKey: String? = null,
    val flagEmoji: String? = null,
)

/** One recorded visit to a landmark or sight. [year] and [month] are null when the visit has no (or only a coarse) date. */
data class WrappedPlace(
    val id: String,
    val name: String,
    val year: Int? = null,
    val month: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
    /** Internal rarity; only used to choose which places are "hidden gems", never printed. */
    val tier: RarityTier? = null,
    /** The recorded interval; null when the visit has no usable date, so a range deck never counts it. */
    val span: WrappedSpan? = null
)

/** A sight of the curated top list. [rank] is its place in that list (1 = first). */
data class WrappedSight(
    val name: String,
    val country: String?,
    val rank: Int,
    val visited: Boolean,
    val elevationMeters: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val tier: RarityTier? = null
)

/** A road, rail or sea trip. [mode] is a travel mode code (CAR, TRAIN, ...). */
data class WrappedTrip(
    val title: String?,
    val mode: String,
    val year: Int? = null,
    val month: Int? = null,
    val days: Int? = null,
    val distanceKm: Double? = null,
    val countries: List<String> = emptyList(),
    /** Countries this trip reached for the first time in the whole history. */
    val firstTimeCountries: Int = 0,
    /** The recorded start..end days; null when unknown. */
    val span: WrappedSpan? = null
)

/** Explorer points split by where they came from. */
data class WrappedScore(val places: Int, val trophies: Int, val total: Int)

enum class WrappedCoverageState { COMPLETE, PARTIAL, UNAVAILABLE }

data class WrappedMetricCoverage(
    val state: WrappedCoverageState,
    val missingCount: Int = 0
)

data class WrappedAnnualComparison(
    val from: String,
    val to: String,
    val countries: Int,
    val newCountries: Int,
    val flights: Int,
    val newAirports: Int,
    val noEarlierRecords: Boolean = false,
    val earlierRecordsStart: String? = null
)

/**
 * Private allowlisted aggregate for an annual Wrapped deck (TV-1138).
 * Contains only counts, coverage flags, and ISO dates/period bounds — never names.
 */
data class WrappedAnnualInput(
    val period: Int,
    val countries: Int = 0,
    val newCountries: Int = 0,
    val revisitedCountries: Int = 0,
    val firstUnknownCountries: Int = 0,
    val airports: Int = 0,
    val flights: Int = 0,
    val dateOnlyFlights: Int = 0,
    val monthOnlyFlights: Int = 0,
    val yearOnlyFlights: Int = 0,
    val distanceKm: Long = 0,
    val distanceCoverage: WrappedMetricCoverage = WrappedMetricCoverage(WrappedCoverageState.COMPLETE),
    val minutesInAir: Long = 0,
    val minutesCoverage: WrappedMetricCoverage = WrappedMetricCoverage(WrappedCoverageState.UNAVAILABLE),
    val newAirports: Int = 0,
    val newCities: Int = 0,
    val newUnesco: Int = 0,
    val newSights: Int = 0,
    val newContinents: Int = 0,
    val comparison: WrappedAnnualComparison? = null,
    val recordsStart: String? = null
)

private fun io.tripventory.shared.api.TravelAnalyticsCoverageDto.toWrappedCoverage(): WrappedMetricCoverage =
    WrappedMetricCoverage(
        state = WrappedCoverageState.entries.firstOrNull { it.name == state } ?: WrappedCoverageState.UNAVAILABLE,
        missingCount = missingCount
    )

/** Maps the server analytics summary for [year] into an allowlisted annual Wrapped aggregate. */
fun io.tripventory.shared.api.TravelAnalyticsDto.toWrappedAnnualInput(year: Int): WrappedAnnualInput {
    val byKind = kinds.associateBy { it.kind }
    val country = byKind["COUNTRY"]
    val airport = byKind["AIRPORT"]
    val city = byKind["CITY"]
    val unesco = byKind["UNESCO"]
    val sight = byKind["SIGHT"]
    return WrappedAnnualInput(
        period = year,
        countries = country?.inPeriod ?: 0,
        newCountries = country?.new ?: 0,
        revisitedCountries = country?.revisited ?: 0,
        firstUnknownCountries = country?.firstUnknown ?: 0,
        airports = airport?.inPeriod ?: 0,
        flights = flights.count,
        dateOnlyFlights = flights.dateOnly,
        monthOnlyFlights = flights.monthOnly,
        yearOnlyFlights = flights.yearOnly,
        distanceKm = flights.distanceKm,
        distanceCoverage = flights.distanceCoverage.toWrappedCoverage(),
        minutesInAir = flights.minutesInAir,
        minutesCoverage = flights.minutesCoverage.toWrappedCoverage(),
        newAirports = airport?.new ?: 0,
        newCities = city?.new ?: 0,
        newUnesco = unesco?.new ?: 0,
        newSights = sight?.new ?: 0,
        newContinents = continents.new,
        comparison = comparison?.let {
            WrappedAnnualComparison(
                from = "${it.from.from}..${it.from.to}",
                to = "${it.to.from}..${it.to.to}",
                countries = it.countries,
                newCountries = it.newCountries,
                flights = it.flights,
                newAirports = it.newAirports,
                noEarlierRecords = it.noEarlierRecords,
                earlierRecordsStart = it.earlierRecordsStart
            )
        },
        recordsStart = recordsStart
    )
}
